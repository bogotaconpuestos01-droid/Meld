package com.meld.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The phone's own speech recognizer, given audio the app records. It knows more names than the model on the device, but
 * not every phone's accepts audio, so nothing depends on it. Start and close it on the main thread.
 */
internal class SystemDictation private constructor(
    private val recognizer: SpeechRecognizer,
    private val source: ParcelFileDescriptor,
) {
    private val said = CompletableDeferred<String?>()
    private val audio = Channel<ByteArray>(Channel.UNLIMITED)

    @Volatile
    var hasText = false
        private set

    fun write(samples: ShortArray) {
        val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(samples)
        audio.trySend(bytes.array())
    }

    /** Tells the recognizer that the request is over and returns what it understood, if it answers in time. */
    suspend fun finish(timeoutMs: Long): String? {
        audio.close()
        return withTimeoutOrNull(timeoutMs) { said.await() }
    }

    fun close() {
        audio.cancel()
        recognizer.destroy()
        try {
            source.close()
        } catch (error: IOException) {
            Timber.w(error, "The dictation audio did not close")
        }
    }

    private fun begin(
        scope: CoroutineScope,
        sink: ParcelFileDescriptor,
        request: Intent,
    ) {
        scope.launch(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(sink).use { output ->
                    for (bytes in audio) output.write(bytes)
                }
            } catch (error: IOException) {
                Timber.d(error, "The phone's recognizer stopped reading")
            }
        }
        recognizer.setRecognitionListener(
            object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.ifBlank { null }
                    said.complete(text)
                    hasText = text != null
                }

                override fun onError(error: Int) {
                    Timber.w("The phone's recognizer failed: %d", error)
                    said.complete(null)
                }

                override fun onReadyForSpeech(params: Bundle?) = Unit

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) = Unit

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() = Unit

                override fun onPartialResults(partialResults: Bundle?) = Unit

                override fun onEvent(
                    eventType: Int,
                    params: Bundle?,
                ) = Unit
            },
        )
        recognizer.startListening(request)
    }

    companion object {
        const val SAMPLE_RATE = 16_000

        /** Null where the phone has no recognizer or Android cannot hand it audio. */
        fun start(
            context: Context,
            scope: CoroutineScope,
        ): SystemDictation? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !SpeechRecognizer.isRecognitionAvailable(context)) return null
            val (source, sink) =
                try {
                    ParcelFileDescriptor.createPipe()
                } catch (error: IOException) {
                    Timber.w(error, "No pipe for the phone's recognizer")
                    return null
                }
            val request =
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, source)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
            return SystemDictation(SpeechRecognizer.createSpeechRecognizer(context), source).also { it.begin(scope, sink, request) }
        }
    }
}
