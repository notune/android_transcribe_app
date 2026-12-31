package dev.notune.transcribe.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import dev.notune.transcribe.engine.Engine
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Brings a model file into the app: copy, check, and only then use it. A model
 * that works is never touched before its replacement has proven itself.
 */
class ModelImport(
    private val context: Context,
    private val store: ModelStore,
    private val detector: DetectorStore,
    private val engine: Engine,
    private val scope: CoroutineScope,
) {
    enum class Problem { CANNOT_READ, NO_SPACE, NOT_A_MODEL, INCOMPLETE, NO_SPEECH_MODEL, DOES_NOT_RUN }

    sealed interface State {
        data object Idle : State

        /** The app has a model of this name. Go on with [replace] or [dismiss]. */
        data class AskToReplace(val title: String, val source: Uri, val fileName: String) : State

        /** [progress] is negative when the size is unknown. */
        data class Copying(val title: String, val progress: Float) : State
        data class Checking(val title: String) : State
        data class Done(val title: String) : State

        /** [missingBytes] tells how much space to free, for [Problem.NO_SPACE]. */
        data class Failed(val problem: Problem, val missingBytes: Long = 0) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    @Volatile private var working = false

    fun start(source: Uri) = work {
        val (name, _) = describe(source)
        store.find(name)?.let { State.AskToReplace(it.title, source, name) } ?: import(source, name)
    }

    fun replace() {
        val question = _state.value as? State.AskToReplace ?: return
        work { import(question.source, question.fileName) }
    }

    fun cancel() {
        job?.cancel()
    }

    fun dismiss() {
        if (!working) _state.value = State.Idle
    }

    /** One import at a time. The result is shown only after everything is cleaned up. */
    @OptIn(DelicateCoroutinesApi::class)
    private fun work(block: suspend () -> State) {
        if (working) return
        working = true
        job = scope.launch(Dispatchers.IO, CoroutineStart.ATOMIC) {  // atomic: it always gets to the end
            val result = try {
                block()
            } catch (_: CancellationException) {
                State.Idle
            } catch (e: Exception) {
                Log.e("OfflineVoice", "model import", e)
                State.Failed(Problem.CANNOT_READ)
            }
            working = false  // first, so that the next import can start as soon as the result is there
            _state.value = result
        }
    }

    private suspend fun import(source: Uri, name: String): State {
        if (LanguageDetection.isFile(name)) return importDetector(source)
        val title = store.titleOf(ModelStore.idFor(name))
        _state.value = State.Copying(title, -1f)
        val part = store.newPartFile()
        try {
            (copy(source, part, title) ?: check(part, name, title))?.let { return it }
            val model = store.install(part, name)
            store.select(model.id)
            engine.warmUp()
            return State.Done(model.title)
        } finally {
            part.delete()  // already gone when the import worked
        }
    }

    /** The language detection model has a known size and checksum, so no test run is needed. */
    private suspend fun importDetector(source: Uri): State {
        val title = LanguageDetection.TITLE
        _state.value = State.Copying(title, -1f)
        val part = store.newPartFile()
        try {
            copy(source, part, title)?.let { return it }
            _state.value = State.Checking(title)
            if (part.length() < LanguageDetection.SIZE) return State.Failed(Problem.INCOMPLETE)
            if (!detector.isGenuine(part)) return State.Failed(Problem.NOT_A_MODEL)
            detector.install(part)
            return State.Done(title)
        } finally {
            part.delete()
        }
    }

    private suspend fun copy(source: Uri, target: File, title: String): State.Failed? {
        val descriptor = try {
            context.contentResolver.openAssetFileDescriptor(source, "r")
        } catch (e: Exception) {
            Log.e("OfflineVoice", "model import: ${e.message}")
            null
        } ?: return State.Failed(Problem.CANNOT_READ)
        descriptor.use {
            val size = it.length.takeIf { length -> length > 0 } ?: describe(source).second
            val free = target.parentFile!!.usableSpace - SPARE_BYTES
            if (size > free) return State.Failed(Problem.NO_SPACE, size - free)

            FileInputStream(it.fileDescriptor).use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 20)
                    var copied = 0L
                    var shown = -1
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (copied == 0L && !startsLikeModel(buffer, n)) return State.Failed(Problem.NOT_A_MODEL)
                        try {
                            output.write(buffer, 0, n)
                        } catch (e: IOException) {
                            Log.e("OfflineVoice", "model import: ${e.message}")
                            return State.Failed(Problem.NO_SPACE, maxOf(size - copied, SPARE_BYTES))
                        }
                        copied += n
                        val percent = if (size > 0) (copied * 100 / size).toInt() else -1
                        if (percent != shown) {
                            shown = percent
                            _state.value = State.Copying(title, if (percent < 0) -1f else percent / 100f)
                        }
                    }
                    if (copied == 0L) return State.Failed(Problem.NOT_A_MODEL)
                    if (copied < size) return State.Failed(Problem.INCOMPLETE)
                    output.fd.sync()
                }
            }
        }
        return null
    }

    private suspend fun check(file: File, name: String, title: String): State.Failed? {
        _state.value = State.Checking(title)
        val known = Catalog.byFileName(ModelStore.idFor(name))
        if (known != null && file.length() < known.size) return State.Failed(Problem.INCOMPLETE)
        engine.releaseMemory()  // two models at once are too much for many phones
        return when (ModelCheckService.check(context, file.path)) {
            ModelCheckService.Verdict.GOOD -> null
            ModelCheckService.Verdict.NO_SPEECH_MODEL -> State.Failed(Problem.NO_SPEECH_MODEL)
            // The file begins like a model but its content is cut off or not supported.
            ModelCheckService.Verdict.DOES_NOT_LOAD -> State.Failed(Problem.INCOMPLETE)
            ModelCheckService.Verdict.DOES_NOT_RUN -> State.Failed(Problem.DOES_NOT_RUN)
        }
    }

    private fun startsLikeModel(buffer: ByteArray, count: Int) =
        count >= 4 && String(buffer, 0, 4, Charsets.ISO_8859_1) == "GGUF"

    /** File name and size as the source tells them. */
    private fun describe(source: Uri): Pair<String, Long> {
        val found = runCatching {
            context.contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) to (if (it.isNull(1)) -1L else it.getLong(1)) else null
            }
        }.getOrNull()
        val name = found?.first ?: source.lastPathSegment ?: "model"
        return withoutCopyNumber(name) to (found?.second ?: -1L)
    }

    companion object {
        private const val SPARE_BYTES = 100L * 1024 * 1024

        /** Browsers save a second download as "name (1).gguf". It is still the same model. */
        internal fun withoutCopyNumber(name: String) = name.replace(Regex("""\s*\(\d+\)(?=\.gguf$)""", RegexOption.IGNORE_CASE), "")
    }
}
