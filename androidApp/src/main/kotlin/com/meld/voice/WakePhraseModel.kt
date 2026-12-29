package com.meld.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** The Spanish Vosk model that hears the wake phrase. It is downloaded once, the first time car mode is used. */
internal object WakePhraseModel {
    private const val NAME = "vosk-model-small-es-0.42"
    private const val SOURCE = "https://alphacephei.com/vosk/models/$NAME.zip"
    private const val SHA_256 = "09b239888f633ef2f0b4e09736e3d9936acfd810bc65d53fad45261762c6511f"
    private const val TIMEOUT_MS = 20_000

    private fun directory(context: Context) = File(context.noBackupFilesDir, NAME)

    fun isReady(context: Context): Boolean = directory(context).isDirectory

    /** Returns the model's directory, downloading it when missing. Throws [IOException] when that fails. */
    suspend fun prepare(context: Context): File =
        withContext(Dispatchers.IO) {
            val target = directory(context)
            if (target.isDirectory) return@withContext target
            val archive = File(context.cacheDir, "$NAME.zip")
            val unpacked = File(context.noBackupFilesDir, "$NAME.tmp")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val connection = URL(SOURCE).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
                    connection.inputStream.use { input ->
                        archive.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                if (digest.digest().joinToString("") { "%02x".format(it) } != SHA_256) throw IOException("Unexpected model file")
                unpacked.deleteRecursively()
                unzip(archive, unpacked)
                if (!File(unpacked, NAME).renameTo(target)) throw IOException("The model could not be stored")
                target
            } finally {
                archive.delete()
                unpacked.deleteRecursively()
            }
        }

    private fun unzip(
        archive: File,
        into: File,
    ) {
        val root = into.canonicalPath + File.separator
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val file = File(into, entry.name)
                if (!(file.canonicalPath + File.separator).startsWith(root)) throw IOException("Unsafe path in the model file")
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    file.outputStream().use(zip::copyTo)
                }
            }
        }
    }
}
