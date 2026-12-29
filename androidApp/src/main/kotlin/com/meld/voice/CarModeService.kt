package com.meld.voice

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.metrolist.android.App
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_car_mode
import com.metrolist.shared.generated.resources.meld_car_mode_downloading
import com.metrolist.shared.generated.resources.meld_car_mode_failed
import com.metrolist.shared.generated.resources.meld_car_mode_listening
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.core.context.GlobalContext
import timber.log.Timber
import java.io.IOException

/**
 * Car mode: waits for "Oye Orion", pauses the music, listens to one request and carries it out. It listens only while
 * the user has it on, with a notification that turns it off.
 */
class CarModeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            showNotification()
        } catch (error: RuntimeException) {
            // Android refuses the microphone to a service that was not started from the visible app.
            Timber.w(error, "Car mode could not start")
            stopSelf()
            return START_NOT_STICKY
        }
        if (job == null) {
            runningState.value = true
            holdWakeLock()
            job = scope.launch { run() }
        }
        return START_NOT_STICKY
    }

    private suspend fun run() {
        try {
            (application as App).startup.await()
            val player = GlobalContext.get().get<PlayerConnection>()
            if (!WakePhraseModel.isReady(this)) show(Res.string.meld_car_mode_downloading)
            val directory = WakePhraseModel.prepare(this)
            val listener = withContext(Dispatchers.IO) { WakePhraseListener(directory) }
            listener.use {
                show(Res.string.meld_car_mode_listening)
                while (true) {
                    try {
                        it.await()
                    } catch (error: IOException) {
                        // A call or another app has the microphone.
                        Timber.w(error, "Car mode lost the microphone")
                        delay(MICROPHONE_RETRY_MS)
                        continue
                    }
                    attend(player)
                }
            }
        } catch (error: IOException) {
            Timber.w(error, "Car mode has no voice model")
            show(Res.string.meld_car_mode_failed)
            stopSelf()
        } catch (error: LinkageError) {
            Timber.w(error, "Car mode does not run on this device")
            show(Res.string.meld_car_mode_failed)
            stopSelf()
        }
    }

    private suspend fun attend(player: PlayerConnection) {
        val wasPlaying = player.wantsPlaybackState.value
        if (wasPlaying) player.pausePlayback()
        beep(ToneGenerator.TONE_PROP_BEEP2)
        val command = listen()?.let(::spokenCommand)
        if (command == null) beep(ToneGenerator.TONE_PROP_NACK)
        // The music goes on while a song is looked up.
        if (wasPlaying && command != SpokenCommand.Pause) player.resumePlayback()
        command?.let(player::carryOut)
    }

    private suspend fun beep(tone: Int) {
        val generator =
            try {
                ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME)
            } catch (error: RuntimeException) {
                Timber.w(error, "No tone generator")
                return
            }
        try {
            generator.startTone(tone, TONE_MS)
            delay(TONE_MS.toLong())
        } finally {
            generator.release()
        }
    }

    /** What the user says next, or null when nothing is understood. */
    private suspend fun listen(): String? {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return null
        val said = CompletableDeferred<String?>()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        try {
            recognizer.setRecognitionListener(
                object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        said.complete(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                    }

                    override fun onError(error: Int) {
                        Timber.w("Speech recognition failed: %d", error)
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
            recognizer.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1),
            )
            return withTimeoutOrNull(REQUEST_TIMEOUT_MS) { said.await() }
        } finally {
            recognizer.destroy()
        }
    }

    private suspend fun show(message: StringResource) {
        Toast.makeText(this, getString(message), Toast.LENGTH_LONG).show()
    }

    @SuppressLint("WakelockTimeout") // Released in onDestroy; the user decides how long the drive is.
    private fun holdWakeLock() {
        wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:car-mode")
                .apply { acquire() }
    }

    private fun showNotification() {
        val (title, text) = runBlocking { getString(Res.string.meld_car_mode) to getString(Res.string.meld_car_mode_listening) }
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(title)
                .build(),
        )
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val notification =
            NotificationCompat
                .Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags))
                .addAction(
                    0,
                    getString(R.string.menu_stop),
                    PendingIntent.getService(this, 1, Intent(this, CarModeService::class.java).setAction(ACTION_STOP), flags),
                ).setOngoing(true)
                .setSilent(true)
                .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
        )
    }

    override fun onDestroy() {
        runningState.value = false
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "com.meld.voice.STOP_CAR_MODE"
        private const val CHANNEL_ID = "car_mode"
        private const val NOTIFICATION_ID = 7_301
        private const val MICROPHONE_RETRY_MS = 3_000L
        private const val REQUEST_TIMEOUT_MS = 12_000L
        private const val TONE_MS = 200
        private const val TONE_VOLUME = 90

        private val runningState = MutableStateFlow(false)
        val running: StateFlow<Boolean> = runningState.asStateFlow()

        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, CarModeService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CarModeService::class.java))
        }
    }
}
