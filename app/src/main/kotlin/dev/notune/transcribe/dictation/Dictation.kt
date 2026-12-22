package dev.notune.transcribe.dictation

import android.os.Process
import android.util.Log
import dev.notune.transcribe.audio.AudioInput
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.EngineException
import dev.notune.transcribe.engine.TextJoiner
import dev.notune.transcribe.engine.Vad
import java.io.Closeable
import java.io.IOException
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * One dictation, from opening the microphone to the finished text.
 *
 * Speech is turned into text piece by piece while the user still talks, so a
 * long dictation is ready soon after it ends. The panel, the keyboard and the
 * recognition service only differ in what they do with the [State].
 */
class Dictation(
    private val engine: Engine,
    private val openVad: () -> Vad,
    private val input: AudioInput,
    private val options: Options,
    private val scope: CoroutineScope,
) {
    data class Options(
        /** Stop by itself after this much silence following speech. */
        val stopAfterSilence: Float? = null,
        /** Give up when nobody says anything for this long. */
        val giveUpAfter: Float? = null,
        val languageHint: String? = null,
    )

    enum class Problem { MICROPHONE, MICROPHONE_SILENT, NO_MODEL, MODEL, RECOGNITION }

    sealed interface State {
        data object Recording : State
        data object Transcribing : State
    }

    sealed interface Finished : State {
        data class Text(val text: String) : Finished
        data object Nothing : Finished
        data object Cancelled : Finished

        /** [canRetry]: the recording is still in memory. */
        data class Failed(val problem: Problem, val canRetry: Boolean) : Finished
    }

    private val _state = MutableStateFlow<State>(State.Recording)
    val state: StateFlow<State> = _state

    private val _level = MutableStateFlow(0f)

    /** Loudness from 0 to 1, for the level display. */
    val level: StateFlow<Float> = _level

    private val _heardSpeech = MutableStateFlow(false)
    val heardSpeech: StateFlow<Boolean> = _heardSpeech

    private val _textSoFar = MutableStateFlow("")
    val textSoFar: StateFlow<String> = _textSoFar

    private val frames = Channel<ShortArray>(Channel.UNLIMITED)
    private val pieces = Channel<ShortArray>(Channel.UNLIMITED)
    private val texts = mutableListOf<String>()
    private val unfinished = ArrayDeque<ShortArray>()  // what a failed run left over
    private var hold: Closeable? = null
    private var work: Job? = null

    @Volatile private var stopping = false
    @Volatile private var cancelled = false
    @Volatile private var silent = true  // nothing but zeros so far
    @Volatile private var inputProblem: Problem? = null

    fun start() {
        hold = engine.hold(Engine.Priority.DICTATION)
        engine.warmUp()
        Thread({ record() }, "recorder").start()
        work = scope.launch(Dispatchers.Default) {
            launch { split() }
            transcribe()
        }
    }

    /** The user is done speaking. */
    fun stop() {
        stopping = true
    }

    fun cancel() {
        cancelled = true
        stopping = true
        work?.cancel()
        finish(Finished.Cancelled)
    }

    /** Try again with the recording of a failed attempt. */
    fun retry() {
        if ((state.value as? Finished.Failed)?.canRetry != true) return
        _state.value = State.Transcribing
        hold = engine.hold(Engine.Priority.DICTATION)
        work = scope.launch(Dispatchers.Default) { transcribe() }
    }

    suspend fun await(): Finished = state.first { it is Finished } as Finished

    private fun record() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            input.open().use { stream ->
                var tail = TAIL_FRAMES
                while (!cancelled) {
                    // The last word is often still on its way when the user taps stop.
                    if (stopping && tail-- <= 0) break
                    val frame = ShortArray(Vad.FRAME)
                    if (!stream.read(frame)) break
                    if (silent && frame.any { it.toInt() != 0 }) silent = false
                    _level.value = loudness(frame)
                    frames.trySend(frame)
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "recording: ${e.message}")
            inputProblem = Problem.MICROPHONE
        } finally {
            _level.value = 0f
            _state.compareAndSet(State.Recording, State.Transcribing)
            frames.close()
        }
    }

    private suspend fun split() {
        val recording = Recording()
        val segmenter = Segmenter(Vad.FRAME)
        val samples = FloatArray(Vad.FRAME)
        // Without the detector, loudness has to do: words matter more than neat cuts.
        val detector = try {
            openVad()
        } catch (e: Exception) {
            Log.e(TAG, "voice detection: ${e.message}")
            null
        }
        try {
            detector.use { vad ->
                for (frame in frames) {
                    recording.add(frame)
                    for (i in frame.indices) samples[i] = frame[i] / 32768f
                    val probability = vad?.probability(samples) ?: if (loudness(frame) > 0.2f) 1f else 0f
                    segmenter.add(probability)?.let { pieces.send(recording.copy(it.ranges)) }
                    recording.dropBefore(segmenter.neededFrom)
                    if (segmenter.heardSpeech) _heardSpeech.value = true

                    val silence = segmenter.silentFrames * Vad.FRAME / 16_000f
                    val limit = if (segmenter.heardSpeech) options.stopAfterSilence else options.giveUpAfter
                    if (limit != null && silence >= limit) stop()
                }
                segmenter.finish()?.let { pieces.send(recording.copy(it.ranges)) }
            }
        } finally {
            pieces.close()
        }
    }

    private suspend fun transcribe() {
        var problem: Problem? = null
        try {
            while (unfinished.isNotEmpty()) {
                texts += engine.transcribe(unfinished.first().toFloats(), Engine.Priority.DICTATION, options.languageHint)
                unfinished.removeFirst()
            }
            for (piece in pieces) {
                unfinished += piece  // safe until its text is there
                texts += engine.transcribe(piece.toFloats(), Engine.Priority.DICTATION, options.languageHint)
                unfinished.removeLast()
                _textSoFar.value = TextJoiner.join(texts)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "transcribing: ${e.message}")
            problem = when ((e as? EngineException)?.reason) {
                EngineException.Reason.NO_MODEL -> Problem.NO_MODEL
                EngineException.Reason.MODEL_DOES_NOT_LOAD -> Problem.MODEL
                else -> Problem.RECOGNITION
            }
            // Keep listening; the user may be in the middle of a sentence.
            for (piece in pieces) unfinished += piece
        }
        val text = TextJoiner.join(texts)
        finish(
            when {
                problem != null -> Finished.Failed(problem, canRetry = unfinished.isNotEmpty())
                text.isNotEmpty() -> Finished.Text(text)
                inputProblem != null -> Finished.Failed(inputProblem!!, canRetry = false)
                silent -> Finished.Failed(Problem.MICROPHONE_SILENT, canRetry = false)
                else -> Finished.Nothing
            },
        )
    }

    private fun finish(result: Finished) {
        synchronized(this) {
            if (state.value is Finished) return
            _state.value = result
        }
        hold?.close()
    }

    companion object {
        private const val TAG = "OfflineVoice"
        private const val TAIL_FRAMES = 8  // a quarter of a second

        /** From -60 dB (0) to -15 dB (1). */
        internal fun loudness(frame: ShortArray): Float {
            var sum = 0.0
            for (sample in frame) sum += sample.toDouble() * sample
            val decibels = 20 * log10(sqrt(sum / frame.size) / 32768 + 1e-9)
            return ((decibels + 60) / 45).toFloat().coerceIn(0f, 1f)
        }
    }
}
