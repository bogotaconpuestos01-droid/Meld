package com.meld.voice

import android.content.Context
import com.metrolist.android.R
import com.metrolist.android.playback.AndroidPlaybackPlayer
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * Says the name of the app over the start of a song every few songs, as a radio station does. Everything here runs on
 * the main thread.
 */
internal class StationVoice(
    private val context: Context,
    private val player: AndroidPlaybackPlayer,
    private val isPlayingElsewhere: () -> Boolean,
) {
    private var normalVolume: Float? = null
    private var last = 0

    fun start(scope: CoroutineScope) {
        active = this
        scope.coroutineContext.job.invokeOnCompletion { if (active === this) active = null }
        scope.launch {
            var songs = 0
            player.currentSong.distinctUntilChangedBy { it?.id }.collectLatest { song ->
                if (song == null || song.podcastId != null) return@collectLatest
                val every = Settings.shared.stationVoiceEvery
                if (every > 0 && songs >= every) {
                    player.isPlaying.first { it }
                    delay(START_DELAY_MS)
                    CarModeService.attending.first { !it }
                    if (player.isPlaying.value && !isPlayingElsewhere()) {
                        songs = 0
                        speak()
                    }
                }
                // A song that was skipped at once does not count.
                repeat(COUNTED_SECONDS) {
                    player.isPlaying.first { it }
                    delay(1_000)
                }
                songs++
            }
        }
    }

    private suspend fun speak() {
        val recording = RECORDINGS.filter { it != last }.random().also { last = it }
        val volume = player.volume.value
        normalVolume = volume
        player.setVolume(volume * LOWERED_VOLUME)
        try {
            coroutineScope {
                val voice = launch { context.playRecording(recording) }
                val paused =
                    launch {
                        player.isPlaying.first { !it }
                        voice.cancel()
                    }
                val interrupted =
                    launch {
                        CarModeService.attending.first { it }
                        voice.cancel()
                    }
                voice.join()
                paused.cancel()
                interrupted.cancel()
            }
        } finally {
            restoreVolume()
        }
    }

    private fun restoreVolume() {
        val volume = normalVolume ?: return
        normalVolume = null
        // Moved meanwhile, the volume is the user's.
        if (player.volume.value == volume * LOWERED_VOLUME) player.setVolume(volume)
    }

    companion object {
        private val RECORDINGS =
            listOf(
                R.raw.station_1,
                R.raw.station_2,
                R.raw.station_3,
                R.raw.station_4,
                R.raw.station_5,
                R.raw.station_6,
            )
        private const val START_DELAY_MS = 800L
        private const val COUNTED_SECONDS = 30
        private const val LOWERED_VOLUME = 0.2f

        private var active: StationVoice? = null

        /** Gives the music its volume back, for car mode to lower it from there. */
        fun release() {
            active?.restoreVolume()
        }
    }
}
