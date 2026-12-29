package com.meld.voice

import com.metrolist.android.playback.VoiceSearchFocus
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_car_mode_say_choosing
import com.metrolist.shared.generated.resources.meld_car_mode_say_favorites
import com.metrolist.shared.generated.resources.meld_car_mode_say_not_found
import com.metrolist.shared.generated.resources.meld_car_mode_say_not_understood
import com.metrolist.shared.generated.resources.meld_car_mode_say_playing
import com.metrolist.shared.generated.resources.meld_giant_heavy
import com.metrolist.shared.generated.resources.meld_giant_list
import com.metrolist.shared.generated.resources.meld_giant_next
import com.metrolist.shared.generated.resources.meld_giant_not_found
import com.metrolist.shared.generated.resources.meld_giant_not_understood
import com.metrolist.shared.generated.resources.meld_giant_party
import com.metrolist.shared.generated.resources.meld_giant_pause
import com.metrolist.shared.generated.resources.meld_giant_play
import com.metrolist.shared.generated.resources.meld_giant_recommend
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.normalizeForSearch
import org.jetbrains.compose.resources.getString

/** What car mode says: in the phone's normal voice, or as a grumpy giant when the user has that on. */
internal object CarModeAnswers {
    val giant: Boolean
        get() = Settings.shared.carModeGiantVoice

    suspend fun notUnderstood(): String =
        getString(if (giant) Res.string.meld_giant_not_understood else Res.string.meld_car_mode_say_not_understood)

    suspend fun notFound(): String = getString(if (giant) Res.string.meld_giant_not_found else Res.string.meld_car_mode_say_not_found)

    /** The answer to [command], heard as [text]; null where the control answers by itself. */
    suspend fun to(
        command: SpokenCommand,
        text: String,
    ): String? =
        when (command) {
            is SpokenCommand.Play -> if (giant) giantPlay(command, text) else play(command, text)
            SpokenCommand.Next -> if (giant) getString(Res.string.meld_giant_next) else null
            SpokenCommand.Pause -> if (giant) getString(Res.string.meld_giant_pause) else null
            SpokenCommand.Previous, SpokenCommand.Resume -> null
        }

    private suspend fun play(
        command: SpokenCommand.Play,
        text: String,
    ): String =
        when {
            command.isDescription -> getString(Res.string.meld_car_mode_say_choosing)
            command.request.likedSongs -> getString(Res.string.meld_car_mode_say_favorites)
            else -> getString(Res.string.meld_car_mode_say_playing, command.nameIn(text))
        }

    private suspend fun giantPlay(
        command: SpokenCommand.Play,
        text: String,
    ): String {
        val said = text.normalizeForSearch()
        return when {
            command.isDescription && PARTY.containsMatchIn(said) -> getString(Res.string.meld_giant_party)
            command.isDescription && HEAVY.containsMatchIn(said) -> getString(Res.string.meld_giant_heavy)
            command.isDescription -> getString(Res.string.meld_giant_recommend)
            command.request.focus == VoiceSearchFocus.PLAYLIST -> getString(Res.string.meld_giant_list)
            // With a name, the answer repeats it, so that the driver knows what was understood.
            else -> getString(Res.string.meld_giant_play, command.nameIn(text))
        }
    }

    private val PARTY = Regex("\\b(fiesta|rumba|entrenar|entrenamiento|gimnasio|ejercicio|party|workout|gym)\\b")
    private val HEAVY = Regex("\\b(rock|metal|reggaeton|electronica|champeta|bajo|bass)\\b")
}
