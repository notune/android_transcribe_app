package dev.notune.transcribe.dictation

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import dev.notune.transcribe.Notifications
import dev.notune.transcribe.R
import dev.notune.transcribe.goToForeground
import dev.notune.transcribe.WakeLock

/**
 * Keeps the process alive while a dictation goes on without a window: either
 * the last words are still being turned into text, or the user chose to keep
 * recording with the voice keyboard hidden.
 */
class DictationService : Service() {
    private val wakeLock by lazy { WakeLock(this, "dictation") }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_RECORDING) {
            onStopRecording?.invoke()
            return START_NOT_STICKY
        }
        val recording = intent?.getBooleanExtra(EXTRA_RECORDING, false) == true
        val type = when {
            recording && Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            !recording && Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            else -> 0
        }
        try {
            goToForeground(Notifications.DICTATION, notification(recording), type)
        } catch (e: RuntimeException) {
            // Not allowed at this moment. The dictation goes on as long as the system lets it.
            Log.w(TAG, "foreground: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        running = this
        wakeLock.hold(if (recording) 3 * 60 * 60_000L else 10 * 60_000L)
        if (!wanted) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = null
        wakeLock.release()
        super.onDestroy()
    }

    private fun notification(recording: Boolean) = Notifications.build(
        this,
        icon = R.drawable.ic_mic,
        title = getString(if (recording) R.string.notification_recording else R.string.state_transcribing),
        urgent = recording,
        action = if (recording) {
            Notifications.Action(
                getString(R.string.stop),
                Intent(this, DictationService::class.java).setAction(ACTION_STOP_RECORDING),
            )
        } else {
            null
        },
    )

    /** The time for a short service is over. Without this the system would end the app. */
    override fun onTimeout(startId: Int) = stopSelf()

    companion object {
        private const val TAG = "OfflineVoice"
        private const val EXTRA_RECORDING = "recording"
        private const val ACTION_STOP_RECORDING = "dev.notune.transcribe.STOP_RECORDING"

        // Both are only used on the main thread.
        private var wanted = false
        private var running: DictationService? = null

        /** What the button in the notification does. */
        var onStopRecording: (() -> Unit)? = null

        /** Returns false when the system does not allow it. */
        fun start(context: Context, recording: Boolean): Boolean {
            wanted = true
            return try {
                ContextCompat.startForegroundService(
                    context, Intent(context, DictationService::class.java).putExtra(EXTRA_RECORDING, recording),
                )
                true
            } catch (e: RuntimeException) {
                Log.w(TAG, "foreground service: ${e.message}")
                wanted = false
                false
            }
        }

        /** Android ends an app that stops such a service before it has really started. Then onStartCommand does it. */
        fun stop() {
            wanted = false
            running?.stopSelf()
        }
    }
}
