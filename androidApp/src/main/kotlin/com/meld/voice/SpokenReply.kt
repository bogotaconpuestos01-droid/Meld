package com.meld.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.annotation.RawRes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.Locale

private const val SPEECH_TIMEOUT_MS = 10_000L

private val speechAttributes =
    AudioAttributes
        .Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

/** Returns when the recording [id] has been heard; false when the phone could not play it. */
internal suspend fun Context.playRecording(
    @RawRes id: Int,
): Boolean {
    val session = getSystemService(AudioManager::class.java).generateAudioSessionId()
    val player = MediaPlayer.create(this, id, speechAttributes, session) ?: return false
    try {
        val done = CompletableDeferred<Unit>()
        player.setOnCompletionListener { done.complete(Unit) }
        player.setOnErrorListener { _, what, extra ->
            Timber.w("The recording failed: %d %d", what, extra)
            done.complete(Unit)
        }
        player.start()
        withTimeoutOrNull(SPEECH_TIMEOUT_MS) { done.await() }
        return true
    } finally {
        player.release()
    }
}

/** Says short answers: recordings, or text with the phone's own voice if it has one. Use it on the main thread. */
internal class SpokenReply(
    private val context: Context,
) : AutoCloseable {
    private val ready = CompletableDeferred<Boolean>()
    private var ending: CompletableDeferred<Unit>? = null
    private val engine: TextToSpeech = TextToSpeech(context.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }
    private var prepared = false

    /** Returns when [answer] has been said; false when the phone could not say it. */
    suspend fun say(answer: CarModeAnswer): Boolean =
        when (answer) {
            is CarModeAnswer.Clip -> context.playRecording(answer.id)
            is CarModeAnswer.Text -> read(answer.text)
        }

    private suspend fun read(text: String): Boolean {
        if (withTimeoutOrNull(START_TIMEOUT_MS) { ready.await() } != true) return false
        prepare()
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
        engine.setAudioAttributes(speechAttributes)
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
    }
}
