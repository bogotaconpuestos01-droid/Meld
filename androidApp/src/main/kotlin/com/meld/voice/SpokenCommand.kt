package com.meld.voice

import com.metrolist.android.playback.VoiceSearchFocus
import com.metrolist.android.playback.VoiceSearchRequest
import com.metrolist.shared.utils.normalizeForSearch

/** What the user asked for out loud. */
internal sealed interface SpokenCommand {
    data object Pause : SpokenCommand

    data object Resume : SpokenCommand

    data object Next : SpokenCommand

    data object Previous : SpokenCommand

    data class Play(
        val request: VoiceSearchRequest,
    ) : SpokenCommand
}

private val PUNCTUATION = Regex("[^\\p{L}\\p{N}\\s]")
private val SPACES = Regex("\\s+")
private val OPENING = Regex("^((oye|hey|hola|por favor|orion music|orion) )+")
private val CLOSING = Regex("( (por favor|en orion music|en orion|en la app))+$")

private val PAUSE = Regex("pausa|pausar|pausala|para|parar|detente|deten|(pausa|para|deten) la (musica|cancion)|pause|stop")
private val RESUME = Regex("sigue|continua|continuar|reanuda|reanudar|reproduce|reproducir|(dale|ponle) play|play|resume")
private val NEXT = Regex("(la )?siguiente( cancion)?|(cambia|pasa) (la|de) cancion|cambiala|pasala|(pon )?otra( cancion)?|(pon )?la siguiente|next( song)?")
private val PREVIOUS = Regex("(la )?(cancion )?anterior|(pon )?la anterior|devuelvela|previous( song)?")

private val PLAY_VERB =
    Regex(
        "^((yo )?(quiero|quisiera) (oir|escuchar|que pongas)|reproduce(me)?|reproducir|pon(me|er|ga|game)?|" +
            "toca(me)?|coloca(me)?|escuchar|play|listen to) ",
    )
private val LIKED = Regex("^(mis |las |mi )?(canciones )?(que )?(me gustan?|favorit[ao]s)$")
private val PLAYLIST = Regex("^((mi|la|una|my|the) )?(lista( de reproduccion)?|playlist) ((de|llamada|que se llama) )?(.+)$")
private val ALBUM = Regex("^((el|un|the) )?(album|disco) ((de|llamado) )?(.+)$")
private val ARTIST = Regex("^(musica|canciones|exitos|temas|algo|music|songs) (de|del|by) (.+)$")
private val SONG = Regex("^((la|una|el|the) )?(cancion|tema|song) ((de|llamada|que se llama) )?(.+)$")

/** Reads [text] as Spanish or English; a sentence with no known word in it is the name of what to play. */
internal fun spokenCommand(text: String): SpokenCommand? {
    val said =
        text
            .normalizeForSearch()
            .replace(PUNCTUATION, " ")
            .replace(SPACES, " ")
            .trim()
            .replace(OPENING, "")
            .replace(CLOSING, "")
    if (said.isBlank()) return null
    when {
        PAUSE.matches(said) -> return SpokenCommand.Pause
        RESUME.matches(said) -> return SpokenCommand.Resume
        NEXT.matches(said) -> return SpokenCommand.Next
        PREVIOUS.matches(said) -> return SpokenCommand.Previous
    }
    val wanted = said.replace(PLAY_VERB, "").trim()
    if (wanted.isBlank()) return SpokenCommand.Resume
    if (LIKED.matches(wanted)) return play(wanted, VoiceSearchFocus.PLAYLIST, likedSongs = true)
    PLAYLIST.matchEntire(wanted)?.let { return play(it.groupValues.last(), VoiceSearchFocus.PLAYLIST) }
    ALBUM.matchEntire(wanted)?.let { return play(it.groupValues.last(), VoiceSearchFocus.ALBUM) }
    ARTIST.matchEntire(wanted)?.let { return play(it.groupValues.last(), VoiceSearchFocus.ARTIST) }
    SONG.matchEntire(wanted)?.let { return play(it.groupValues.last(), VoiceSearchFocus.SONG) }
    return play(wanted, VoiceSearchFocus.ANY)
}

private fun play(
    query: String,
    focus: VoiceSearchFocus,
    likedSongs: Boolean = false,
) = SpokenCommand.Play(VoiceSearchRequest(query = query, focus = focus, likedSongs = likedSongs))
