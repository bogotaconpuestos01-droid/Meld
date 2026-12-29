package com.meld.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException

/** Hears "Oye Orion" on the device; no audio is stored or leaves it. */
internal class WakePhraseListener(
    directory: File,
) : AutoCloseable {
    private val model = Model(directory.path)

    /** Returns once the phrase is heard, with the microphone released. Throws [IOException] when it cannot be used. */
    @SuppressLint("MissingPermission") // CarModeService checks it before it starts.
    suspend fun await() {
        withContext(Dispatchers.IO) {
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record =
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minimum, SAMPLE_RATE * 2),
                )
            try {
                if (record.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone is not available")
                record.startRecording()
                Recognizer(model, SAMPLE_RATE.toFloat(), GRAMMAR).use { recognizer ->
                    recognizer.setWords(true)
                    recognizer.setPartialWords(true)
                    val samples = ShortArray(SAMPLE_RATE / 10)
                    while (true) {
                        ensureActive()
                        val count = record.read(samples, 0, samples.size)
                        if (count <= 0) throw IOException("The microphone stopped: $count")
                        val heard =
                            if (recognizer.acceptWaveForm(samples, count)) {
                                holdsPhrase(recognizer.result, "result")
                            } else {
                                holdsPhrase(recognizer.partialResult, "partial_result")
                            }
                        if (heard) break
                    }
                }
            } finally {
                record.release()
            }
        }
    }

    private fun holdsPhrase(
        json: String,
        key: String,
    ): Boolean {
        val words = JSONObject(json).optJSONArray(key) ?: return false
        return (1 until words.length()).any { index ->
            val first = words.getJSONObject(index - 1)
            val second = words.getJSONObject(index)
            first.optString("word") == "oye" && second.optString("word") == "orión" &&
                minOf(first.optDouble("conf", 0.0), second.optDouble("conf", 0.0)) >= MIN_CONFIDENCE &&
                second.optDouble("start") - first.optDouble("end") < MAX_GAP_S
        }
    }

    override fun close() = model.close()

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val MIN_CONFIDENCE = 0.7
        const val MAX_GAP_S = 0.7
        const val GRAMMAR = "[\"oye orión\", \"[unk]\"]"
    }
}
