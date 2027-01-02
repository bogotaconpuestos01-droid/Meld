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

    /** The current song is not to the user's liking: it is marked so and left. */
    data object Dislike : SpokenCommand

    /** [description] is the whole sentence; [isDescription] says it tells what the music is like, not its name. */
    data class Play(
        val request: VoiceSearchRequest,
        val description: String,
        val isDescription: Boolean,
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
private val DISLIKE = Regex("((esta |esa )?(cancion )?no me (gusta|gusto)( nada)?( (esta|esa))?( cancion)?|quita (esta|esa)( cancion)?|(i )?(don t|do not) like (this|it)( song)?)")

private val PLAY_VERB =
    Regex(
        "^((yo )?(quiero|quisiera) (oir|escuchar|que pongas)|(re)?produce(me)?|reproducir|pon(me|er|ga|game)?|" +
            "toca(me)?|coloca(me)?|escuchar|play|listen to) ",
    )
private val LIKED = Regex("^(mis |las |mi )?(canciones )?(que )?(me gustan?|favorit[ao]s)$")
private val PLAYLIST = Regex("^((mi|la|una|my|the) )?(lista( de reproduccion)?|playlist) ((de|llamada|que se llama) )?(.+)$")
private val ALBUM = Regex("^((el|un|the) )?(album|disco) ((de|llamado) )?(.+)$")
private val ARTIST = Regex("^(musica|canciones|exitos|temas|algo|music|songs) (de|del|by) (.+)$")
private val SONG = Regex("^((la|una|el|the) )?(cancion|tema|song) ((de|llamada|que se llama) )?(.+)$")

private val OWN_PLAYLIST = Regex("^(mi|my) (lista|playlist) .+")
private val KNOWN_BY_LYRICS = Regex("^(la |una |the )?(cancion |tema |song )?que (diga|dice|habla) .+")
private const val GENRES =
    "popular|rock|salsa|vallenatos?|reggaeton|rancheras?|merengue|bachata|cumbias?|baladas?|despecho|" +
        "electronica|jazz|corridos|pop|musica clasica|regional mexicano"
private val GENRE_OR_EXCLUSION = Regex("(^| )($GENRES|regueton|sin [^ ]+)( |$)")
private val DESCRIPTION =
    Regex(
        "(^| )(hazme|haz|arma(me)?|crea(me)?|recomienda(me)?|sorprendeme|parecid[oa]s?|similar(es)?|estilo|mezcla|variad[oa]s?|" +
            "pero|ambiente|animad[oa]s?|tranquil[oa]s?|suaves?|relajantes?|relajad[oa]s?|movid[oa]s?|alegres?|tristes?|" +
            "romantic[oa]s?|que diga|que dice|que habla|(algo|musica|canciones|temas|lista|playlist) (para|que|como)|" +
            "(anos|los) (sesenta|setenta|ochenta|noventa|dos mil|\\d{2,4})|make me|recommend|something|songs (for|about|like))( |$)|" +
            "[^ ] sin [^ ]|^(musica |algo de )?($GENRES)( |$)",
    )

private val UNFINISHED =
    Regex(
        "((quiero|quisiera|oir|escuchar|(re)?produce(me)?|pon(me|er|ga)?|toca(me)?|coloca(me)?|" +
            "la|el|los|las|un|una|mi|a|de|del|con|para|y|por|que|cancion|musica|lista|album|algo) ?)+|.* (de|del|con|para|y|la|el)",
    )

/** Whether [text], without accents, names a kind of music or something to leave out. */
internal fun namesGenreOrExclusion(text: String): Boolean = GENRE_OR_EXCLUSION.containsMatchIn(text)

/** Whether [text] breaks off where a name is still to come. */
internal fun isUnfinished(text: String): Boolean = UNFINISHED.matches(text.normalizeForSearch().trim())

/** What [this] asks for as it was said in [text], with the accents that the search leaves out and a voice needs. */
internal fun SpokenCommand.Play.nameIn(text: String): String {
    val words = text.trim().split(SPACES)
    val size = request.query.split(' ').size
    return words.windowed(size).lastOrNull { it.joinToString(" ").normalizeForSearch() == request.query }?.joinToString(" ") ?: request.query
}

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
        DISLIKE.matches(said) -> return SpokenCommand.Dislike
    }
    val wanted = said.replace(PLAY_VERB, "").trim()
    if (wanted.isBlank()) return SpokenCommand.Resume
    if (LIKED.matches(wanted)) return play(text, wanted, VoiceSearchFocus.PLAYLIST, likedSongs = true)
    val named = OWN_PLAYLIST.matches(wanted) || SONG.matches(wanted)
    if (KNOWN_BY_LYRICS.matches(wanted) || (!named && DESCRIPTION.containsMatchIn(wanted))) {
        return play(text, wanted, VoiceSearchFocus.ANY, isDescription = true)
    }
    PLAYLIST.matchEntire(wanted)?.let { return play(text, it.groupValues.last(), VoiceSearchFocus.PLAYLIST) }
    ALBUM.matchEntire(wanted)?.let { return play(text, it.groupValues.last(), VoiceSearchFocus.ALBUM) }
    ARTIST.matchEntire(wanted)?.let { return play(text, it.groupValues.last(), VoiceSearchFocus.ARTIST) }
    SONG.matchEntire(wanted)?.let { return play(text, it.groupValues.last(), VoiceSearchFocus.SONG) }
    return play(text, wanted, VoiceSearchFocus.ANY)
}

private fun play(
    sentence: String,
    query: String,
    focus: VoiceSearchFocus,
    likedSongs: Boolean = false,
    isDescription: Boolean = false,
) = SpokenCommand.Play(
    request = VoiceSearchRequest(query = query, focus = focus, likedSongs = likedSongs),
    description = sentence.trim(),
    isDescription = isDescription,
)
