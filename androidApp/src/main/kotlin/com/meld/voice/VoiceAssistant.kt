package com.meld.voice

import android.content.Context
import android.widget.Toast
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.api.lyrics.LyricsTranslationClient
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_voice_assistant_choosing
import com.metrolist.shared.generated.resources.meld_voice_assistant_failed
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.mp.KoinPlatform
import kotlin.coroutines.cancellation.CancellationException

/**
 * Plays spoken requests. One that names its music goes to the ordinary search; one that describes it, or that the
 * search finds nothing for, goes to an AI that answers with songs, each of which is then looked up.
 */
internal class VoiceAssistant(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: PlayerConnection,
) {
    private var job: Job? = null

    private val available: Boolean
        get() = Settings.shared.voiceAssistantEnabled && PlaybackNetworkStateStore.current.connected

    fun play(command: SpokenCommand.Play) {
        job?.cancel()
        when {
            !available -> player.playFromSearch(command.request)

            command.isDescription -> choose(command)

            else -> player.playFromSearch(command.request.copy(quiet = true)) { choose(command) }
        }
    }

    private fun choose(command: SpokenCommand.Play) {
        job?.cancel()
        job =
            scope.launch {
                val selection = player.explicitPlaybackGeneration
                show(Res.string.meld_voice_assistant_choosing)
                val chosen = ask(command.description)
                val songs = chosen?.let { find(it.songs) }.orEmpty()
                // The user started something else while waiting.
                if (selection != player.explicitPlaybackGeneration) return@launch
                if (songs.isNotEmpty()) {
                    withContext(Dispatchers.Main) { player.playQueue(songs, queueTitle = chosen?.title) }
                } else {
                    show(Res.string.meld_voice_assistant_failed)
                    playWithoutAi(command, selection)
                }
            }
    }

    /** The current song's radio, the song with the lyrics that were said or a playlist of the kind asked for. */
    private suspend fun playWithoutAi(
        command: SpokenCommand.Play,
        selection: Long,
    ) {
        val query = command.request.query
        val current = player.currentSong.value
        if (current != null && LIKE_CURRENT.containsMatchIn(query)) {
            withContext(Dispatchers.Main) { player.startRadio(current) }
            return
        }
        val lyrics = LYRICS.matchEntire(query)?.groupValues?.last()
        val wanted = query.replace(MIX_REQUEST, "")
        val songs =
            withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                try {
                    if (lyrics != null) player.findByWords(lyrics).take(1) else player.findPlaylistSongs(wanted).shuffled()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }.orEmpty()
        if (selection != player.explicitPlaybackGeneration) return
        withContext(Dispatchers.Main) {
            if (songs.isNotEmpty()) {
                player.playQueue(songs, queueTitle = wanted.takeIf { lyrics == null })
            } else {
                player.playFromSearch(command.request)
            }
        }
    }

    /**
     * The first usable answer. A free model is often busy or slow, so another attempt starts when one fails or is
     * taking long, while the slow one can still win.
     */
    private suspend fun ask(sentence: String): Choice? {
        val current = player.currentSong.value
        val prompt =
            buildString {
                appendLine("Request: $sentence")
                if (current != null && REFERS_TO_CURRENT.containsMatchIn(sentence.lowercase())) {
                    appendLine("Playing now: ${current.title} by ${current.artists.joinToString { it.name }}")
                }
            }
        return withTimeoutOrNull(ANSWER_TIMEOUT_MS) {
            channelFlow {
                repeat(ATTEMPTS) { index ->
                    val attempt = launch { answer(prompt)?.let { send(it) } }
                    withTimeoutOrNull(NEXT_ATTEMPT_MS) { attempt.join() }
                    delay(RETRY_PAUSE_MS * (index + 1))
                }
            }.firstOrNull()
        }
    }

    private suspend fun answer(prompt: String): Choice? {
        val client = KoinPlatform.getKoin().get<LyricsTranslationClient>()
        val answer =
            try {
                client.answerJson(INSTRUCTIONS, prompt, "music_request", SCHEMA, MAX_TOKENS).getOrThrow()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                PlaybackEventLog.warn(PlaybackEventKind.OTHER, "The voice request AI did not answer.", error = error)
                return null
            }
        val songs =
            (answer["songs"] as? JsonArray).orEmpty().mapNotNull { entry ->
                val parts = (entry as? JsonPrimitive)?.contentOrNull?.split('|', limit = 2) ?: return@mapNotNull null
                val title = parts.first().trim().ifEmpty { return@mapNotNull null }
                title to parts.getOrNull(1)?.trim().orEmpty()
            }
        return Choice(answer.text("name"), songs.distinct().take(MAX_SONGS)).takeIf { it.songs.isNotEmpty() }
    }

    /** Looks the songs up side by side and keeps their order; what is not found in time or does not exist is left out. */
    private suspend fun find(songs: List<Pair<String, String>>): List<SongItem> {
        val found = arrayOfNulls<SongItem>(songs.size)
        withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
            coroutineScope {
                val searches = Semaphore(PARALLEL_SEARCHES)
                songs
                    .mapIndexed { index, (title, artist) ->
                        async {
                            searches.withPermit {
                                found[index] =
                                    try {
                                        player.findSong(title, artist)
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (_: Exception) {
                                        // One failed search costs one song, not the request.
                                        null
                                    }
                            }
                        }
                    }.awaitAll()
            }
        }
        return found.filterNotNull().distinctBy { it.id }
    }

    private suspend fun show(message: StringResource) {
        val text = getString(message)
        withContext(Dispatchers.Main) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

    private data class Choice(
        val title: String?,
        val songs: List<Pair<String, String>>,
    )

    private companion object {
        const val MAX_TOKENS = 4_000
        const val MAX_SONGS = 50
        const val PARALLEL_SEARCHES = 6
        const val ATTEMPTS = 3
        const val NEXT_ATTEMPT_MS = 12_000L
        const val RETRY_PAUSE_MS = 1_000L
        const val ANSWER_TIMEOUT_MS = 50_000L
        const val SEARCH_TIMEOUT_MS = 20_000L

        val REFERS_TO_CURRENT = Regex("\\b(est[aeo]s?|this)\\b")

        val LIKE_CURRENT = Regex("(parecid[oa]s?|similar(es)?|estilo|como|like) .*\\b(est[aeo]s?|this)\\b")
        val LYRICS = Regex("(?:(?:la|una|the) )?(?:cancion |tema |song )?que (?:diga|dice|habla de) (.+)")
        val MIX_REQUEST =
            Regex(
                "^((haz|arma|crea|recomienda|da)(me)? )?((un|una) \\S+ (variad[oa] |de reproduccion )?(de|con|para) |" +
                    "(algo|lista|playlist|mix) (de|para) )?",
            )

        val INSTRUCTIONS =
            """
            You choose music for a listener in Colombia who speaks a request to a music app. The text comes from speech
            recognition and may misspell names. Answer with JSON only: "name", a short title for the queue in the language
            of the request, and "songs", a list of texts, each written as "title | main artist".
            Choose only real, released songs that you are sure exist, with their exact official titles and main artist.
            When the request is for one particular song, answer with that song alone, also when it is described by its lyrics.
            Otherwise answer with 20 songs, or as many as asked for up to 50, at most three by one artist unless one was
            asked for. Follow everything the request excludes. In Colombia "musica popular" is the genre of Yeison Jimenez,
            Jessi Uribe, Luis Alberto Posada and Dario Gomez, not pop.
            """.trimIndent()

        val SCHEMA =
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("name") { put("type", "string") }
                    putJsonObject("songs") {
                        put("type", "array")
                        putJsonObject("items") { put("type", "string") }
                    }
                }
                putJsonArray("required") {
                    add(JsonPrimitive("name"))
                    add(JsonPrimitive("songs"))
                }
                put("additionalProperties", false)
            }
    }
}
