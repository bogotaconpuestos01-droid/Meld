package com.meld.voice

import android.content.Context
import android.widget.Toast
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.api.lyrics.LyricsTranslationClient
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_voice_assistant_choosing
import com.metrolist.shared.generated.resources.meld_voice_assistant_failed
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.mp.KoinPlatform
import kotlin.coroutines.cancellation.CancellationException

/** A mix asked for in writing with [request]. */
internal sealed interface AiMix {
    val request: String

    data class Choosing(
        override val request: String,
    ) : AiMix

    data class Failed(
        override val request: String,
    ) : AiMix

    data class Ready(
        override val request: String,
        val title: String?,
        val songs: List<SongItem>,
    ) : AiMix
}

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

    /** [onNothingFound] is called when neither the search nor the AI found anything to play. */
    fun play(
        command: SpokenCommand.Play,
        onNothingFound: () -> Unit,
    ) {
        job?.cancel()
        when {
            !available -> player.playFromSearch(command.request, onNothingFound)

            command.isDescription -> choose(command, onNothingFound)

            else -> player.playFromSearch(command.request.copy(quiet = true)) { choose(command, onNothingFound) }
        }
    }

    private fun choose(
        command: SpokenCommand.Play,
        onNothingFound: () -> Unit,
    ) {
        job?.cancel()
        job =
            scope.launch {
                val selection = player.explicitPlaybackGeneration
                show(Res.string.meld_voice_assistant_choosing)
                val found = songsFor(command.description)
                // The user started something else while waiting.
                if (selection != player.explicitPlaybackGeneration) return@launch
                if (found != null) {
                    withContext(Dispatchers.Main) { player.playQueue(found.songs, queueTitle = found.title) }
                } else {
                    show(Res.string.meld_voice_assistant_failed)
                    withContext(Dispatchers.Main) { player.playFromSearch(command.request, onNothingFound) }
                }
            }
    }

    private val mixState = MutableStateFlow<AiMix?>(null)

    /** The last mix asked for in writing. */
    val mix: StateFlow<AiMix?> = mixState.asStateFlow()

    /** Plays songs for what was written in [request]; [mix] tells how it goes. */
    fun createMix(request: String) {
        job?.cancel()
        val choosing = AiMix.Choosing(request)
        mixState.value = choosing
        job =
            scope.launch {
                try {
                    val selection = player.explicitPlaybackGeneration
                    val found = if (PlaybackNetworkStateStore.current.connected) songsFor(request) else null
                    mixState.compareAndSet(choosing, found?.let { AiMix.Ready(request, it.title, it.songs) } ?: AiMix.Failed(request))
                    if (found != null && selection == player.explicitPlaybackGeneration) {
                        withContext(Dispatchers.Main) { player.playQueue(found.songs, queueTitle = found.title) }
                    }
                } finally {
                    mixState.compareAndSet(choosing, null)
                }
            }
    }

    private suspend fun songsFor(description: String): Found? =
        try {
            chart(description) ?: ask(description)?.let { Found(it.title, find(it.songs)) }?.takeIf { it.songs.isNotEmpty() }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }

    /** What is most played in the country of the user comes from the chart of YouTube Music. */
    private suspend fun chart(description: String): Found? {
        val request = ChartRequest.from(description) ?: return null
        return try {
            withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                val repository = GlobalYouTubeRepository.instance
                val playlist =
                    repository
                        .getBrowsePageData(CHARTS_PAGE, loadAllPages = false)
                        .sections
                        .flatMap { it.items }
                        .filterIsInstance<PlaylistItem>()
                        .firstOrNull(request::matches) ?: return@withTimeoutOrNull null
                val songs = repository.getPlaylistPlaybackPage(playlist.id).songs.filterNot { it.isUnavailable }
                Found(playlist.title, songs.distinctBy { it.id }.take(request.count)).takeIf { it.songs.isNotEmpty() }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun ask(sentence: String): Choice? {
        val current = player.currentSong.value
        val prompt =
            buildString {
                appendLine("Request: $sentence")
                if (current != null && REFERS_TO_CURRENT.containsMatchIn(sentence.lowercase())) {
                    appendLine("Playing now: ${current.title} by ${current.artists.joinToString { it.name }}")
                }
            }
        val client = KoinPlatform.getKoin().get<LyricsTranslationClient>()
        val answer =
            withTimeoutOrNull(ANSWER_TIMEOUT_MS) {
                client.answerJson(INSTRUCTIONS, prompt, "music_request", SCHEMA, MAX_TOKENS).getOrThrow()
            } ?: return null
        val songs =
            (answer["songs"] as? JsonArray).orEmpty().mapNotNull { entry ->
                val song = entry as? JsonObject ?: return@mapNotNull null
                val title = song.text("title") ?: return@mapNotNull null
                title to song.text("artist").orEmpty()
            }
        return Choice(answer.text("name"), songs.distinct().take(MAX_SONGS))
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

    private class Found(
        val title: String?,
        val songs: List<SongItem>,
    )

    private companion object {
        const val CHARTS_PAGE = "FEmusic_charts"
        const val MAX_TOKENS = 3_000
        const val MAX_SONGS = 50
        const val PARALLEL_SEARCHES = 6
        const val ANSWER_TIMEOUT_MS = 30_000L
        const val SEARCH_TIMEOUT_MS = 20_000L

        val REFERS_TO_CURRENT = Regex("\\b(est[aeo]s?|this)\\b")

        val INSTRUCTIONS =
            """
            You choose music for a listener in Colombia who speaks or writes a request to a music app. The text may misspell
            names. Answer with JSON only: "name", a short title for the queue in the language
            of the request, and "songs", each with "title" and "artist".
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
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("title") { put("type", "string") }
                                putJsonObject("artist") { put("type", "string") }
                            }
                            put(
                                "required",
                                buildJsonArray {
                                    add(JsonPrimitive("title"))
                                    add(JsonPrimitive("artist"))
                                },
                            )
                            put("additionalProperties", false)
                        }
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

internal fun PlayerConnection.carryOut(
    command: SpokenCommand,
    onNothingFound: () -> Unit = {},
) {
    when (command) {
        SpokenCommand.Pause -> pausePlayback()
        SpokenCommand.Resume -> resumePlayback()
        SpokenCommand.Next -> skipToNextTrack()
        SpokenCommand.Previous -> skipToPreviousTrack()
        SpokenCommand.Dislike -> dislikeCurrentSong()
        is SpokenCommand.Play -> playSpoken(command, onNothingFound)
    }
}

private fun PlayerConnection.dislikeCurrentSong() {
    val song = currentSong.value
    // Marking a song skips it; one that is marked already, or cannot be, is only skipped.
    if (song != null && !SongLikeState.isDisliked(song.id)) {
        toggleDislike(song)
        if (SongLikeState.isDisliked(song.id)) return
    }
    skipToNextTrack()
}
