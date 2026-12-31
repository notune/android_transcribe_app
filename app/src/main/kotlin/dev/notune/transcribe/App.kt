package dev.notune.transcribe

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import dev.notune.transcribe.dictation.Dictations
import dev.notune.transcribe.dictation.PendingText
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.ModelProblem
import dev.notune.transcribe.files.FileTranscriber
import dev.notune.transcribe.models.DetectorStore
import dev.notune.transcribe.models.ModelImport
import dev.notune.transcribe.models.ModelStore
import dev.notune.transcribe.models.SpeedTest
import dev.notune.transcribe.settings.Settings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Holds the parts that all features share. */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { Settings(this) }
    val models by lazy { ModelStore(this) }
    val detector by lazy { DetectorStore(this) }
    val engine by lazy { Engine(this, models, detector, settings, scope) }
    val dictations by lazy { Dictations(this, engine, settings, scope) }
    val pendingText by lazy { PendingText(this) }
    val modelImport by lazy { ModelImport(this, models, detector, engine, scope) }
    val speedTest by lazy { SpeedTest(this, engine, scope) }
    val files by lazy { FileTranscriber(this, engine, scope) }

    override fun onCreate() {
        super.onCreate()
        // The model check runs in a process of its own and needs none of this.
        if (currentProcess() != packageName) return
        Upgrade(this).run()  // first, so that everything else finds the models in their place
        models.removeLeftovers()
        models.takeDeadlyModel()?.let { engine.report(ModelProblem(it.title)) }
    }

    private fun currentProcess(): String =
        if (Build.VERSION.SDK_INT >= 28) getProcessName() else File("/proc/self/cmdline").readText().substringBefore('\u0000')

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            engine.releaseMemory()
        }
    }
}

val Context.app: App get() = applicationContext as App
