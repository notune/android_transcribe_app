package dev.notune.transcribe.subtitles

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import dev.notune.transcribe.Notifications
import dev.notune.transcribe.R
import dev.notune.transcribe.goToForeground
import dev.notune.transcribe.app
import dev.notune.transcribe.audio.Microphone
import dev.notune.transcribe.audio.RecordStream
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.Vad
import dev.notune.transcribe.ui.MainActivity
import dev.notune.transcribe.ui.ServiceView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Listens to what the phone plays and shows it as text above all apps. */
@RequiresApi(29)
class SubtitleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val host = ServiceView()
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val prefs by lazy { getSharedPreferences("subtitles", Context.MODE_PRIVATE) }
    private lateinit var layout: WindowManager.LayoutParams
    private var view: View? = null
    private var projection: MediaProjection? = null
    private var work: Job? = null
    @Volatile private var capturing = false
    private val hint = MutableStateFlow<Int?>(R.string.subtitles_waiting)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val consent = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_CONSENT, Intent::class.java) }
        if (consent == null) {  // the stop button of the notification
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            goToForeground(Notifications.SUBTITLES,
                Notifications.build(
                    this, R.drawable.ic_subtitles, getString(R.string.subtitles_running), screen = MainActivity.SCREEN_SUBTITLES, urgent = true,
                    action = Notifications.Action(getString(R.string.stop), Intent(this, SubtitleService::class.java).setAction("stop")),
                ),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
            begin(consent)
        } catch (e: Exception) {
            Log.e(TAG, "subtitles", e)
            _failed.value = true
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
    private fun begin(consent: Intent) {
        stopCapture()
        val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, consent)
            ?: throw IllegalStateException("no permission to capture")
        this.projection = projection
        projection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() = stopSelf()
            },
            Handler(Looper.getMainLooper()),
        )
        val record = openRecord(projection)
        val captions = LiveCaptions(app.engine, Vad(this))
        capturing = true
        Thread({ capture(record, captions) }, "subtitle-capture").start()
        work = scope.launch(start = CoroutineStart.ATOMIC) { captions.run() }  // atomic: it always cleans up
        app.engine.warmUp(Engine.Priority.SUBTITLES)
        showWindow(captions)
        _running.value = true
        _failed.value = false
    }

    @SuppressLint("MissingPermission")  // checked before the service starts
    private fun openRecord(projection: MediaProjection): AudioRecord {
        val sources = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val record = AudioRecord.Builder()
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(Microphone.RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(4 * Microphone.RATE)
            .setAudioPlaybackCaptureConfig(sources)
            .build()
        record.startRecording()
        check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "capture does not start" }
        return record
    }

    private fun capture(record: AudioRecord, captions: LiveCaptions) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val audio = getSystemService(AudioManager::class.java)
        var silentFrames = 0
        RecordStream(record).use { stream ->
            val frame = ShortArray(Vad.FRAME)
            while (capturing && stream.read(frame)) {
                val silent = frame.all { it.toInt() == 0 }
                silentFrames = if (silent) silentFrames + 1 else 0
                if (!silent) hint.value = null
                // Something plays, but only silence arrives: the app does not allow capturing.
                if (silentFrames == BLOCKED_AFTER) hint.value = if (audio.isMusicActive) R.string.subtitles_blocked else R.string.subtitles_waiting
                captions.add(FloatArray(Vad.FRAME) { frame[it] / 32768f })
            }
        }
    }

    // ---- The window ----

    private fun showWindow(captions: LiveCaptions) {
        removeWindow()
        layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            title = getString(R.string.subtitles)
            if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0  // y counts from the edge of the screen
        }
        place(prefs.getFloat(POSITION, 0.72f))
        host.visible = true
        val view = host.create(this) {
            SubtitleWindow(captions, hint, app.settings.subtitleLines.flow, onMove = ::move, onMoved = ::rememberPlace, onClose = ::stopSelf)
        }
        windows.addView(view, layout)
        this.view = view
        // With more lines it grows; stay on the screen.
        view.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom -> if (bottom - top != oldBottom - oldTop) view.post { move(0f) } }
    }

    private fun screen(): Point =
        if (Build.VERSION.SDK_INT >= 30) {
            windows.maximumWindowMetrics.bounds.let { Point(it.width(), it.height()) }
        } else {
            Point().also { @Suppress("DEPRECATION") windows.defaultDisplay.getRealSize(it) }
        }

    /** What the status bar and the navigation bar take at the top and the bottom. */
    private fun margins(): Pair<Int, Int> {
        val least = (24 * resources.displayMetrics.density).roundToInt()
        if (Build.VERSION.SDK_INT < 30) return least to least
        val bars = windows.maximumWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        return maxOf(bars.top, least) to maxOf(bars.bottom, least)
    }

    private fun place(position: Float) {
        val screen = screen()
        // Left to itself, Android makes such a window as narrow as a dialog.
        layout.width = minOf(screen.x, (MAX_WIDTH * resources.displayMetrics.density).roundToInt())
        layout.y = (screen.y * position.coerceIn(0f, 1f)).roundToInt()
    }

    private fun move(byPixels: Float) {
        val view = view ?: return
        val (top, bottom) = margins()
        val lowest = (screen().y - view.height - bottom).coerceAtLeast(top)
        layout.y = (layout.y + byPixels).roundToInt().coerceIn(top, lowest)
        windows.updateViewLayout(view, layout)
    }

    private fun rememberPlace() {
        prefs.edit { putFloat(POSITION, layout.y / screen().y.toFloat()) }
        if (Build.VERSION.SDK_INT <= 30) {
            // Up to Android 11, screen readers only learn where a window is when its size changes.
            val view = view ?: return
            layout.width -= 1
            windows.updateViewLayout(view, layout)
            view.post {
                layout.width += 1
                if (view.isAttachedToWindow) windows.updateViewLayout(view, layout)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val view = view ?: return
        place(prefs.getFloat(POSITION, 0.72f))
        windows.updateViewLayout(view, layout)
        view.post { move(0f) }  // stay on the screen
    }

    private fun removeWindow() {
        try {
            view?.let(windows::removeView)
        } catch (_: IllegalArgumentException) {
            // Android has already removed it.
        }
        view = null
    }

    private fun stopCapture() {
        capturing = false
        work?.cancel()
        projection?.stop()
        projection = null
    }

    override fun onDestroy() {
        _running.value = false
        stopCapture()
        removeWindow()
        host.destroy()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OfflineVoice"
        private const val EXTRA_CONSENT = "consent"
        private const val POSITION = "position"
        private const val MAX_WIDTH = 624  // dp
        private const val BLOCKED_AFTER = 6 * Microphone.RATE / Vad.FRAME

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running
        private val _failed = MutableStateFlow(false)
        val failed: StateFlow<Boolean> = _failed

        /** [consent] is the answer of Android's own question whether we may listen. */
        fun start(context: Context, consent: Intent) {
            context.startForegroundService(Intent(context, SubtitleService::class.java).putExtra(EXTRA_CONSENT, consent))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SubtitleService::class.java))
        }
    }
}
