package com.meld.playback

import com.metrolist.shared.model.SongItem
import java.text.Normalizer

private val BRACKETED = Regex("""\([^)]*\)|\[[^]]*]""")
private val ACCENTS = Regex("""\p{M}+""")
private val SEPARATORS = Regex("""[^\p{L}\p{N}]+""")

/** What uploads add to a title without it being another song. */
private val UPLOAD_WORDS =
    setOf("official", "oficial", "music", "video", "videoclip", "clip", "audio", "lyric", "lyrics", "letra", "visualizer", "hd", "hq", "4k")

private class SongName(
    song: SongItem,
) {
    private val artists = song.artists.map { it.name.words() }.filter { it.isNotEmpty() }
    private val artistWords = artists.flatten().toSet()
    private val allWords = song.title.words()
    private val titleWords =
        song.title
            .replace(BRACKETED, " ")
            .words()
            .filterNot { it in UPLOAD_WORDS }
            .ifEmpty { allWords }

    fun isSameSongAs(other: SongName): Boolean {
        val names = artistWords + other.artistWords
        // A song named after its artist keeps its name.
        val mine = titleWords.filterNot { it in names }.ifEmpty { titleWords }
        val theirs = other.titleWords.filterNot { it in names }.ifEmpty { other.titleWords }
        return mine.isNotEmpty() && mine == theirs && (names(other) || other.names(this))
    }

    private fun names(other: SongName): Boolean = artists.any { it in other.artists || other.allWords.containsAll(it) }
}

private fun String.words(): List<String> =
    Normalizer
        .normalize(this, Normalizer.Form.NFD)
        .replace(ACCENTS, "")
        .lowercase()
        .split(SEPARATORS)
        .filter { it.isNotEmpty() }

/**
 * These songs without other uploads of a song in [queued] or of each other. YouTube gives the video and the audio of a
 * song different ids, so its radio can open with the song that has just played.
 */
fun List<SongItem>.withoutOtherVersionsOf(queued: List<SongItem>): List<SongItem> {
    val heard = queued.mapTo(mutableListOf(), ::SongName)
    return filter { song ->
        val name = SongName(song)
        heard.none(name::isSameSongAs).also { isNew -> if (isNew) heard += name }
    }
}
