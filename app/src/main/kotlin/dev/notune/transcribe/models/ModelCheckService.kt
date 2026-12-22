package dev.notune.transcribe.models

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.util.Log
import dev.notune.transcribe.engine.Cpu
import dev.notune.transcribe.engine.ModelInfo
import dev.notune.transcribe.engine.Native
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tries a model in a process of its own. Whatever a broken file does there,
 * the app and the model in use are safe.
 */
class ModelCheckService : Service() {
    enum class Verdict { GOOD, NO_SPEECH_MODEL, DOES_NOT_LOAD, DOES_NOT_RUN }

    private val thread = HandlerThread("model-check").apply { start() }

    override fun onBind(intent: Intent): IBinder = Messenger(
        Handler(thread.looper) { message ->
            val verdict = try {
                check(message.data.getString(PATH)!!)
            } catch (e: Throwable) {
                Log.e(TAG, "model check", e)
                Verdict.DOES_NOT_RUN
            }
            message.replyTo.send(Message.obtain().apply { data = Bundle().apply { putString(VERDICT, verdict.name) } })
            true
        },
    ).binder

    private fun check(path: String): Verdict {
        Cpu.prepare(this)
        val status = IntArray(1)
        val fields = Native.inspect(path, status) ?: return Verdict.DOES_NOT_LOAD
        if (!ModelInfo.parse(fields).recognizesSpeech) return Verdict.NO_SPEECH_MODEL
        val handle = Native.open(path, Cpu.threads, status)
        if (handle == 0L) return Verdict.DOES_NOT_LOAD
        val language = ModelInfo.parse(Native.describe(handle)).run { if (detectsLanguage) null else languages.firstOrNull() }
        Native.run(handle, 1, FloatArray(2 * 16_000), 2 * 16_000, language, null, status)
        return if (status[0] == Native.OK) Verdict.GOOD else Verdict.DOES_NOT_RUN
    }

    /** Nobody needs this process any more. Its memory is worth more elsewhere. */
    override fun onDestroy() = Process.killProcess(Process.myPid())

    companion object {
        private const val TAG = "OfflineVoice"
        private const val PATH = "path"
        private const val VERDICT = "verdict"
        private const val TIMEOUT_MILLIS = 180_000L

        suspend fun check(context: Context, path: String): Verdict {
            val answer = CompletableDeferred<Verdict>()
            val inbox = Messenger(
                Handler(Looper.getMainLooper()) { message ->
                    answer.complete(Verdict.valueOf(message.data.getString(VERDICT)!!))
                    true
                },
            )
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    val question = Message.obtain().apply {
                        replyTo = inbox
                        data = Bundle().apply { putString(PATH, path) }
                    }
                    runCatching { Messenger(binder).send(question) }.onFailure { answer.complete(Verdict.DOES_NOT_RUN) }
                }

                /** The process died: the model crashed it or needs more memory than there is. */
                override fun onServiceDisconnected(name: ComponentName) {
                    answer.complete(Verdict.DOES_NOT_RUN)
                }
            }
            val bound = context.bindService(
                Intent(context, ModelCheckService::class.java), connection, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
            )
            try {
                if (!bound) return Verdict.DOES_NOT_RUN
                return withTimeoutOrNull(TIMEOUT_MILLIS) { answer.await() } ?: Verdict.DOES_NOT_RUN
            } finally {
                context.unbindService(connection)
            }
        }
    }
}
