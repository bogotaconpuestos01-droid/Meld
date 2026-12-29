package com.meld.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException

/**
 * Hears "Oye Orion" and the request said right after it, in one breath. The microphone is never let go between the
 * two: what was said while the phrase was being recognized is kept and read as the start of the request.
 */
internal class SpokenRequestListener(
    directory: File,
) : AutoCloseable {
    private val model = Model(directory.path)

    /**
     * Returns the request, or null when nothing followed the phrase; [onPhrase] is called when the phrase is heard.
     * Throws [IOException] when the microphone cannot be used.
     *
     * The system speech recognizer is kept out of this: one that does not take audio from an app opens the microphone
     * itself, and Android then gives this recording silence.
     */
    @SuppressLint("MissingPermission") // CarModeService checks it before it starts.
    suspend fun listen(onPhrase: suspend () -> Unit): String? =
        withContext(Dispatchers.IO) {
            val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record =
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minimum, SAMPLE_RATE * 4),
                )
            try {
                if (record.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone is not available")
                record.startRecording()
                val start = awaitPhrase(record)
                onPhrase()
                awaitRequest(record, start)
            } finally {
                record.release()
            }
        }

    /** Waits for the phrase and returns what was recorded after it. */
    private suspend fun awaitPhrase(record: AudioRecord): ShortArray {
        val recent = ArrayDeque<ShortArray>()
        var total = 0L
        Recognizer(model, SAMPLE_RATE.toFloat(), GRAMMAR).use { recognizer ->
            recognizer.setWords(true)
            recognizer.setPartialWords(true)
            while (true) {
                val chunk = record.next()
                total += chunk.size
                recent.addLast(chunk)
                if (recent.size > RECENT_CHUNKS) recent.removeFirst()
                val end =
                    if (recognizer.acceptWaveForm(chunk, chunk.size)) {
                        phraseEnd(recognizer.result, "result")
                    } else {
                        phraseEnd(recognizer.partialResult, "partial_result")
                    }
                if (end == null) continue
                val kept = recent.sumOf { it.size }
                val after = (total - (end * SAMPLE_RATE).toLong()).coerceIn(0L, kept.toLong()).toInt()
                val audio = ShortArray(kept)
                var position = 0
                recent.forEach {
                    it.copyInto(audio, position)
                    position += it.size
                }
                return audio.copyOfRange(kept - after, kept)
            }
        }
    }

    private suspend fun awaitRequest(
        record: AudioRecord,
        start: ShortArray,
    ): String? =
        Recognizer(model, SAMPLE_RATE.toFloat()).use { recognizer ->
            // The recognizer closes a piece at every short pause; a request is all of them.
            var closed = ""
            var heard = ""
            var unchanged = 0
            var chunk = start
            repeat(MAX_REQUEST_CHUNKS) {
                if (chunk.isNotEmpty()) {
                    val piece =
                        if (recognizer.acceptWaveForm(chunk, chunk.size)) {
                            closed = "$closed ${JSONObject(recognizer.result).optString("text")}".trim()
                            ""
                        } else {
                            JSONObject(recognizer.partialResult).optString("partial")
                        }
                    val now = "$closed $piece".trim()
                    unchanged = if (now == heard) unchanged + 1 else 0
                    heard = now
                }
                // Music under the voice keeps the recognizer from noticing the silence, so the words say when it ends.
                val patience =
                    when {
                        heard.isBlank() -> SILENT_CHUNKS
                        isUnfinished(heard) -> UNFINISHED_CHUNKS
                        else -> SETTLED_CHUNKS
                    }
                if (unchanged >= patience) return@use recognizer.allText(closed)
                chunk = record.next()
            }
            recognizer.allText(closed)
        }

    private fun Recognizer.allText(closed: String): String? = "$closed ${JSONObject(finalResult).optString("text")}".trim().ifBlank { null }

    private suspend fun AudioRecord.next(): ShortArray {
        currentCoroutineContext().ensureActive()
        val samples = ShortArray(CHUNK)
        val count = read(samples, 0, samples.size)
        if (count <= 0) throw IOException("The microphone stopped: $count")
        return if (count == samples.size) samples else samples.copyOf(count)
    }

    /** Where the phrase ends, in seconds since the recording started, or null while it has not been said. */
    private fun phraseEnd(
        json: String,
        key: String,
    ): Double? {
        val words = JSONObject(json).optJSONArray(key) ?: return null
        for (index in 1 until words.length()) {
            val first = words.getJSONObject(index - 1)
            val second = words.getJSONObject(index)
            if (first.optString("word") == "oye" && second.optString("word") == "orión" &&
                minOf(first.optDouble("conf", 0.0), second.optDouble("conf", 0.0)) >= MIN_CONFIDENCE &&
                second.optDouble("start") - first.optDouble("end") < MAX_GAP_S
            ) {
                return second.optDouble("end")
            }
        }
        return null
    }

    override fun close() = model.close()

    private companion object {
        const val SAMPLE_RATE = 16_000

        /** A tenth of a second; the counts below are in these. */
        const val CHUNK = SAMPLE_RATE / 10
        const val RECENT_CHUNKS = 40
        const val MAX_REQUEST_CHUNKS = 120
        const val SILENT_CHUNKS = 50
        const val UNFINISHED_CHUNKS = 25
        const val SETTLED_CHUNKS = 11
        const val MIN_CONFIDENCE = 0.7
        const val MAX_GAP_S = 0.7
        const val GRAMMAR = "[\"oye orión\", \"[unk]\"]"
    }
}
