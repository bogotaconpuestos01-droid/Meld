package com.meld.voice

import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.utils.normalizeForSearch
import java.time.Year
import java.util.Locale

/** A request for what is most played in a place. An AI without charts to read can only guess at that. */
internal class ChartRequest private constructor(
    private val place: String,
    val count: Int,
) {
    /** Whether [playlist], from YouTube Music's charts page, is the weekly chart of the place. */
    fun matches(playlist: PlaylistItem): Boolean {
        val title = playlist.title.normalizeForSearch()
        return playlist.id.removePrefix("VL").startsWith(CHART_ID_PREFIX) &&
            place in title &&
            "100" in title &&
            !LIVE.containsMatchIn(title)
    }

    companion object {
        /** The playlists of the YouTube Charts channel. */
        private const val CHART_ID_PREFIX = "PL4fGSI1pDJn"
        private const val DEFAULT_COUNT = 20
        private const val MAX_COUNT = 50

        private val CHART =
            Regex(
                "\\b(mas (sonad|escuchad|oid|pegad|reproducid|populares)[a-z]*|mas (suena|se escucha)n?|exitos|hits|top|tendencias?|" +
                    "ranking|charts?|most (played|popular|streamed))\\b",
            )
        private val LIVE = Regex("\\b(live|vivo|directo)\\b")
        private val YEAR = Regex("\\b(19|20)\\d{2}\\b")
        private val COUNT = Regex("\\b\\d{1,2}\\b")

        /** Null when [text] asks for anything else, or narrows the chart down in a way that only the AI can follow. */
        fun from(text: String): ChartRequest? {
            val asked = text.normalizeForSearch()
            if (!CHART.containsMatchIn(asked) || namesGenreOrExclusion(asked)) return null
            val place = country(asked) ?: return null
            // The chart is this week's: it stands for now or for the year just past, not for an older one.
            val year = YEAR.find(asked)?.value?.toInt()
            if (year != null && year < Year.now().value - 1) return null
            val count = COUNT.find(asked)?.value?.toInt() ?: DEFAULT_COUNT
            return ChartRequest(place, count.coerceIn(1, MAX_COUNT))
        }

        private fun country(text: String): String? =
            Locale
                .getISOCountries()
                .map { Locale.Builder().setRegion(it).build().displayCountry.normalizeForSearch() }
                .filter { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(text) }
                .maxByOrNull { it.length }
    }
}
