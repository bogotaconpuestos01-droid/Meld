package com.meld.voice

import androidx.annotation.RawRes
import com.metrolist.android.R
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_car_mode_say_choosing
import com.metrolist.shared.generated.resources.meld_car_mode_say_favorites
import com.metrolist.shared.generated.resources.meld_car_mode_say_not_found
import com.metrolist.shared.generated.resources.meld_car_mode_say_not_understood
import com.metrolist.shared.generated.resources.meld_car_mode_say_playing
import com.metrolist.shared.settings.Settings
import org.jetbrains.compose.resources.getString

internal sealed interface CarModeAnswer {
    /** Read by the phone's voice. */
    data class Text(
        val text: String,
    ) : CarModeAnswer

    /** A recording of the giant. */
    data class Clip(
        @param:RawRes val id: Int,
    ) : CarModeAnswer
}

/** What car mode answers: in the phone's voice, or with the recordings of a grumpy giant when the user has that on. */
internal object CarModeAnswers {
    private val PLAY = listOf(R.raw.giant_play_1, R.raw.giant_play_2, R.raw.giant_play_3, R.raw.giant_play_4)
    private val NEXT = listOf(R.raw.giant_next_1, R.raw.giant_next_2, R.raw.giant_next_3)

    private val giant: Boolean
        get() = Settings.shared.carModeGiantVoice

    private var last = 0

    suspend fun notUnderstood(): CarModeAnswer =
        if (giant) {
            CarModeAnswer.Clip(R.raw.giant_not_understood)
        } else {
            CarModeAnswer.Text(getString(Res.string.meld_car_mode_say_not_understood))
        }

    suspend fun notFound(): CarModeAnswer =
        if (giant) CarModeAnswer.Clip(R.raw.giant_not_found) else CarModeAnswer.Text(getString(Res.string.meld_car_mode_say_not_found))

    /** The answer to [command], heard as [text]; null where the control answers by itself. */
    suspend fun to(
        command: SpokenCommand,
        text: String,
    ): CarModeAnswer? =
        when {
            giant -> recording(command)?.let(CarModeAnswer::Clip)
            command is SpokenCommand.Play -> CarModeAnswer.Text(sentence(command, text))
            else -> null
        }

    private fun recording(command: SpokenCommand): Int? =
        when (command) {
            is SpokenCommand.Play -> if (command.isDescription) R.raw.giant_choosing else PLAY.other()
            SpokenCommand.Next -> NEXT.other()
            SpokenCommand.Pause -> R.raw.giant_pause
            SpokenCommand.Dislike -> R.raw.giant_dislike
            SpokenCommand.Previous, SpokenCommand.Resume -> null
        }

    /** One of these at random, but not the one heard last. */
    private fun List<Int>.other(): Int = filter { it != last }.random().also { last = it }

    private suspend fun sentence(
        command: SpokenCommand.Play,
        text: String,
    ): String =
        when {
            command.isDescription -> getString(Res.string.meld_car_mode_say_choosing)
            command.request.likedSongs -> getString(Res.string.meld_car_mode_say_favorites)
            else -> getString(Res.string.meld_car_mode_say_playing, command.nameIn(text))
        }
}
