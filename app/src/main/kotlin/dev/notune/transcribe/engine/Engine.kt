package dev.notune.transcribe.engine

import android.content.Context
import android.util.Log
import dev.notune.transcribe.models.DetectorStore
import dev.notune.transcribe.models.InstalledModel
import dev.notune.transcribe.models.ModelStore
import dev.notune.transcribe.settings.Settings
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class EngineException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { NO_MODEL, MODEL_DOES_NOT_LOAD, FAILED }
}

/** A model that did not load, so the included one is used instead. */
data class ModelProblem(val title: String)

/**
 * The one place that runs speech models. All features share the model that is
 * loaded here, and take turns by urgency.
 */
class Engine(
    private val context: Context,
    private val models: ModelStore,
    private val detectorStore: DetectorStore,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    enum class Priority { DICTATION, SUBTITLES, SPEED_TEST, FILE }

    private class Loaded(val model: InstalledModel, val handle: Long, val info: ModelInfo)

    private object Preempted

    // Native calls all happen on this thread. Building a compute graph needs a deep stack.
    private val executor = Executors.newSingleThreadExecutor { Thread(null, it, "speech-engine", 8L shl 20) }
    private val thread = executor.asCoroutineDispatcher()
    private val gate = PriorityGate()
    private val numbers = AtomicLong()

    // Written on the engine thread. The lock keeps a cancel from reaching a closed model.
    private val loadedLock = Any()
    private var loaded: Loaded? = null
    private var unloadJob: Job? = null

    // Engine thread only. The language heard last stands in for clips too short to tell.
    private var detector: LanguageDetector? = null
    private var lastDetected: String? = null

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _problem = MutableStateFlow<ModelProblem?>(null)
    val problem: StateFlow<ModelProblem?> = _problem

    fun dismissProblem() {
        _problem.value = null
    }

    fun report(problem: ModelProblem) {
        _problem.value = problem
    }

    /** Load the model ahead of its first use. */
    fun warmUp(priority: Priority = Priority.DICTATION) {
        scope.launch {
            try {
                gate.run(priority.ordinal, {}) { onEngineThread(cancel = {}) { ensureLoaded() } }
            } catch (e: EngineException) {
                Log.w(TAG, "warm-up: ${e.message}")  // the run that follows reports it
            }
        }
    }

    /** Less urgent work pauses until this is closed. */
    fun hold(priority: Priority): Closeable = gate.hold(priority.ordinal)

    /**
     * Turn up to half a minute of 16 kHz audio into text.
     *
     * [languageHint] is the language the asking app expects, if it said so.
     */
    suspend fun transcribe(pcm: FloatArray, priority: Priority, languageHint: String? = null): String {
        val audio = if (pcm.size < SAMPLE_RATE) pcm.copyOf(SAMPLE_RATE) else pcm
        val status = IntArray(1)
        val text = turn(priority) { number ->
            val model = ensureLoaded()
            val language = chooseLanguage(model.info, pcm, listOfNotNull(languageHint) + phoneLanguages())
            val translate = settings.translate.value && model.info.translates
            // Far more time than any phone needs, so nothing waits forever.
            val watchdog = scope.launch {
                delay((20 + 10 * audio.size / SAMPLE_RATE) * 1000L)
                cancelRun(number)
            }
            try {
                Native.run(model.handle, number, audio, audio.size, language, if (translate) "en" else null, status)
                    .toString(Charsets.UTF_8).trim()
            } finally {
                watchdog.cancel()
            }
        }
        return when (status[0]) {
            Native.OK -> text
            // The model lost the thread. Shorter pieces get it back on track.
            Native.TRUNCATED, Native.REPETITION -> {
                if (audio.size < 4 * SAMPLE_RATE) return text
                val cut = quietestPoint(audio)
                val first = transcribe(audio.copyOfRange(0, cut), priority, languageHint)
                TextJoiner.join(listOf(first, transcribe(audio.copyOfRange(cut, audio.size), priority, languageHint)))
            }
            else -> throw EngineException(EngineException.Reason.FAILED, Native.statusText(status[0]))
        }
    }

    /** Wait for our turn, run [work], and start over when something more urgent interrupted it. */
    private suspend fun <T : Any> turn(priority: Priority, work: (number: Long) -> T): T {
        while (true) {
            val number = numbers.incrementAndGet()
            val stop = { cancelRun(number) }
            var preempted = false
            val result: Any = gate.run(priority.ordinal, { preempted = true; stop() }) {
                onEngineThread(stop) { if (preempted) Preempted else work(number) }
            }
            if (!preempted) {
                @Suppress("UNCHECKED_CAST")
                return result as T
            }
        }
    }

    private suspend fun <T> onEngineThread(cancel: () -> Unit, work: () -> T): T = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        executor.execute {
            if (!continuation.isActive) return@execute
            try {
                val result = work()
                scheduleUnload()
                continuation.resume(result)
            } catch (e: Throwable) {
                continuation.resumeWithException(e)
            }
        }
    }

    private fun cancelRun(number: Long) {
        synchronized(loadedLock) { loaded?.let { Native.cancel(it.handle, number) } }
    }

    // ---- Everything below runs on the engine thread. ----

    private fun ensureLoaded(): Loaded {
        val wanted = models.selected()
        loaded?.let {
            if (it.model.id == wanted?.id && it.model.version == wanted.version) return it
            unload()
        }
        if (wanted == null) throw EngineException(EngineException.Reason.NO_MODEL, "No model is installed")
        load(wanted)?.let { return it }

        val included = models.included
        if (included == null || included.id == wanted.id) {
            throw EngineException(EngineException.Reason.MODEL_DOES_NOT_LOAD, "${wanted.title} does not load")
        }
        report(ModelProblem(wanted.title))
        models.select(included.id)
        return load(included)
            ?: throw EngineException(EngineException.Reason.MODEL_DOES_NOT_LOAD, "The included model does not load")
    }

    private fun load(model: InstalledModel): Loaded? {
        _loading.value = true
        try {
            Cpu.prepare(context)
            val status = IntArray(1)
            // Should the process die in here, the next start knows which model to avoid.
            val handle = models.guardLoading(model) {
                if (model.file == null) {
                    EmbeddedFile.open(context, ModelStore.INCLUDED_ASSET).use { Native.open(it.path, Cpu.threads, status) }
                } else {
                    Native.open(model.file.path, Cpu.threads, status)
                }
            }
            if (handle == 0L) {
                Log.e(TAG, "${model.title}: ${Native.statusText(status[0])}")
                return null
            }
            val result = Loaded(model, handle, ModelInfo.parse(Native.describe(handle)))
            synchronized(loadedLock) { loaded = result }
            return result
        } finally {
            _loading.value = false
        }
    }

    private fun unload() {
        val old = synchronized(loadedLock) { loaded.also { loaded = null } } ?: return
        Native.close(old.handle)
        detector?.close()
        detector = null
        generation++
    }

    /** The language for this clip: heard when the user ticked several, else as set. */
    private fun chooseLanguage(info: ModelInfo, pcm: FloatArray, hints: List<String>): String? {
        val setting = settings.languages.value
        val candidates = LanguageChoice.candidates(info, setting)
        if (candidates.size > 1) {
            if (detector == null) detector = LanguageDetector.open(detectorStore, Cpu.threads)
            detector?.detect(pcm, candidates)?.let { lastDetected = candidates[it] }
        }
        return LanguageChoice.resolve(info, setting, hints, lastDetected)
    }

    private fun scheduleUnload() {
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(IDLE_MILLIS)
            releaseMemory()
        }
    }

    /** Drop the model when nothing uses it right now. Loading it again is quick. */
    fun releaseMemory() {
        executor.execute { if (!streaming) unload() }
    }

    // ---- Live recognition for models that can do it ----

    private var generation = 0
    private var streaming = false

    /** Recognizes speech while it is spoken. Any call may throw [Lost]; then open a new one. */
    inner class LiveStream internal constructor(private val openedIn: Int) {
        /** Feeds audio and returns everything that is final so far. */
        suspend fun feed(pcm: FloatArray): String = step { handle, number -> Native.streamFeed(handle, number, pcm, pcm.size) }

        suspend fun finish(): String = step(Native::streamFinish)

        private suspend fun step(work: (Long, Long) -> Int): String = turn(Priority.SUBTITLES) { number ->
            val model = loaded
            if (model == null || generation != openedIn || models.selected()?.id != model.model.id) throw Lost()
            if (work(model.handle, number) != Native.OK) throw Lost()
            Native.streamText(model.handle).toString(Charsets.UTF_8)
        }
    }

    class Lost : Exception()

    /** Null when the selected model has no live mode. */
    suspend fun openStream(): LiveStream? {
        val opened = turn(Priority.SUBTITLES) { number ->
            val model = ensureLoaded()
            val language = LanguageChoice.resolve(model.info, settings.languages.value, phoneLanguages(), lastDetected)
            val translate = settings.translate.value && model.info.translates
            streaming = model.info.streams && !translate && Native.streamBegin(model.handle, number, language) == Native.OK
            if (streaming) generation else -1
        }
        return if (opened >= 0) LiveStream(opened) else null
    }

    fun closeStream() {
        executor.execute {
            if (streaming) loaded?.let { Native.streamClose(it.handle) }
            streaming = false
            scheduleUnload()
        }
    }

    /** The model in use, loading it first if needed. */
    suspend fun info(): ModelInfo = turn(Priority.SPEED_TEST) { ensureLoaded().info }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val TAG = "OfflineVoice"
        private const val IDLE_MILLIS = 5 * 60_000L

        private fun phoneLanguages(): List<String> {
            val locales = android.content.res.Resources.getSystem().configuration.locales
            return (0 until locales.size()).map { locales[it].toLanguageTag() }.ifEmpty { listOf(Locale.getDefault().toLanguageTag()) }
        }

        /** Where to cut [audio] near its middle without hitting a word. */
        internal fun quietestPoint(audio: FloatArray): Int {
            val window = SAMPLE_RATE / 20
            var best = audio.size / 2
            var least = Double.MAX_VALUE
            var at = audio.size / 4
            while (at + window < audio.size * 3 / 4) {
                var sum = 0.0
                for (i in at until at + window) sum += audio[i] * audio[i]
                if (sum < least) {
                    least = sum
                    best = at + window / 2
                }
                at += window / 2
            }
            return best
        }
    }
}
