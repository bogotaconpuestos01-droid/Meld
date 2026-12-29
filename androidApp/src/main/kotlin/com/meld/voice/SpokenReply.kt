package com.meld.voice

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.Locale

/** Says short answers with the phone's own voice. Without one, it says nothing. Use it on the main thread. */
internal class SpokenReply(
    context: Context,
) : AutoCloseable {
    private val ready = CompletableDeferred<Boolean>()
    private var ending: CompletableDeferred<Unit>? = null
    private val engine: TextToSpeech = TextToSpeech(context.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }
    private var prepared = false

    /** Returns when [text] has been said; false when the phone could not say it. */
    suspend fun say(text: String): Boolean {
        if (withTimeoutOrNull(START_TIMEOUT_MS) { ready.await() } != true) return false
        prepare()
        val giant = CarModeAnswers.giant
        engine.setPitch(if (giant) GIANT_PITCH else 1f)
        engine.setSpeechRate(if (giant) GIANT_RATE else 1f)
        val done = CompletableDeferred<Unit>()
        ending = done
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE) != TextToSpeech.SUCCESS) return false
        if (withTimeoutOrNull(SPEECH_TIMEOUT_MS) { done.await() } == null) engine.stop()
        return true
    }

    private fun prepare() {
        if (prepared) return
        prepared = true
        val language = Locale.getDefault()
        if (engine.isLanguageAvailable(language) >= TextToSpeech.LANG_AVAILABLE) engine.setLanguage(language)
        engine.setAudioAttributes(
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        engine.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    ending?.complete(Unit)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    Timber.w("The phone's voice failed")
                    ending?.complete(Unit)
                }

                override fun onStop(
                    utteranceId: String?,
                    interrupted: Boolean,
                ) {
                    ending?.complete(Unit)
                }
            },
        )
    }

    override fun close() = engine.shutdown()

    private companion object {
        const val UTTERANCE = "car-mode"
        const val START_TIMEOUT_MS = 1_500L
        const val SPEECH_TIMEOUT_MS = 10_000L
        const val GIANT_PITCH = 0.5f
        const val GIANT_RATE = 0.95f
    }
}
