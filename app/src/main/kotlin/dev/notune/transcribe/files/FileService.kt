package dev.notune.transcribe.files

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.notune.transcribe.Notifications
import dev.notune.transcribe.R
import dev.notune.transcribe.goToForeground
import dev.notune.transcribe.WakeLock
import dev.notune.transcribe.app
import dev.notune.transcribe.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps a file transcription going while the user does something else. */
class FileService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wakeLock by lazy { WakeLock(this, "file") }
    private var observing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            app.files.cancel()
            return START_NOT_STICKY
        }
        val type = when {
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        try {
            goToForeground(Notifications.FILE, notification(app.files.transcript.value), type)
        } catch (e: RuntimeException) {
            Log.w("OfflineVoice", "foreground: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!observing) {
            observing = true
            scope.launch { observe() }
        }
        return START_NOT_STICKY
    }

    private suspend fun observe() {
        app.files.transcript.collect { transcript ->
            val manager = getSystemService(NotificationManager::class.java)
            if (transcript?.running == true) {
                wakeLock.hold(10 * 60_000L)  // renewed with every piece of text
                manager.notify(Notifications.FILE, notification(transcript))
                delay(1000)
            } else {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                if (transcript != null && transcript.status != Transcript.Status.CANCELLED && !MainActivity.visible) {
                    manager.notify(Notifications.FILE, notification(transcript))
                }
                stopSelf()
            }
        }
    }

    private fun notification(transcript: Transcript?) = Notifications.build(
        this,
        icon = R.drawable.ic_audio_file,
        title = getString(
            when {
                transcript == null || transcript.running -> R.string.file_transcribing
                transcript.status == Transcript.Status.DONE -> R.string.file_done
                else -> R.string.file_stopped
            },
        ),
        text = transcript?.name,
        screen = MainActivity.SCREEN_FILE,
        progress = transcript?.takeIf { it.running }?.progress,
        ongoing = transcript == null || transcript.running,
        action = if (transcript?.running != false) {
            Notifications.Action(getString(R.string.cancel), Intent(this, FileService::class.java).setAction(ACTION_CANCEL))
        } else {
            null
        },
    )

    /** Android limits this kind of work to some hours a day. The rest continues when the app is open. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        wakeLock.release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_CANCEL = "dev.notune.transcribe.CANCEL_FILE"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, FileService::class.java))
            } catch (e: RuntimeException) {
                Log.w("OfflineVoice", "file service: ${e.message}")  // it works, but only while the app is open
            }
        }
    }
}
