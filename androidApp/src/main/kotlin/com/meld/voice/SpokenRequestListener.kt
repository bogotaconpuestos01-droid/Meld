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
     * Returns the request as the device understood it, or null when nothing followed the phrase. [onPhrase] may give a
     * second recognizer, which gets the same audio. Throws [IOException] when the microphone cannot be used.
     */
    @SuppressLint("MissingPermission") // CarModeService checks it before it starts.
    suspend fun listen(onPhrase: suspend () -> SystemDictation?): String? =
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
                val dictation = onPhrase()
                dictation?.write(start)
                awaitRequest(record, start, dictation)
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
        dictation: SystemDictation?,
    ): String? =
        Recognizer(model, SAMPLE_RATE.toFloat()).use { recognizer ->
            if (start.isNotEmpty()) recognizer.acceptWaveForm(start, start.size)
            var heard = ""
            var unchanged = 0
            for (count in 0 until MAX_REQUEST_CHUNKS) {
                if (dictation?.hasText == true) break
                val chunk = record.next()
                dictation?.write(chunk)
                if (recognizer.acceptWaveForm(chunk, chunk.size)) {
                    val text = JSONObject(recognizer.result).optString("text")
                    if (text.isNotBlank()) return@use text
                    continue
                }
                val partial = JSONObject(recognizer.partialResult).optString("partial")
                unchanged = if (partial == heard) unchanged + 1 else 0
                heard = partial
                // Music under the voice keeps the recognizer from noticing the silence, so the words say when it ends.
                val patience =
                    when {
                        heard.isBlank() -> SILENT_CHUNKS
                        isOnlyVerb(heard) -> VERB_CHUNKS
                        else -> SETTLED_CHUNKS
                    }
                if (unchanged >= patience) break
            }
            JSONObject(recognizer.finalResult).optString("text").ifBlank { heard }.ifBlank { null }
        }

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
        const val SAMPLE_RATE = SystemDictation.SAMPLE_RATE

        /** A tenth of a second; the counts below are in these. */
        const val CHUNK = SAMPLE_RATE / 10
        const val RECENT_CHUNKS = 40
        const val MAX_REQUEST_CHUNKS = 120
        const val SILENT_CHUNKS = 50
        const val VERB_CHUNKS = 25
        const val SETTLED_CHUNKS = 9
        const val MIN_CONFIDENCE = 0.7
        const val MAX_GAP_S = 0.7
        const val GRAMMAR = "[\"oye orión\", \"[unk]\"]"
    }
}
