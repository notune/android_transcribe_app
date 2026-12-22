package dev.notune.transcribe.models

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dev.notune.transcribe.dictation.Dictation.Problem
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.EngineException
import dev.notune.transcribe.files.AudioDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Measures how fast the selected model is on this phone, with a short speech sample. */
class SpeedTest(private val context: Context, private val engine: Engine, private val scope: CoroutineScope) {
    sealed interface State {
        data object Idle : State
        data object Running : State
        data class Done(val audioSeconds: Float, val seconds: Float, val text: String) : State
        data class Failed(val problem: Problem) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        _state.value = State.Running
        job = scope.launch(Dispatchers.Default) {
            _state.value = try {
                measure()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("OfflineVoice", "speed test: ${e.message}")
                State.Failed(
                    when ((e as? EngineException)?.reason) {
                        EngineException.Reason.NO_MODEL -> Problem.NO_MODEL
                        EngineException.Reason.MODEL_DOES_NOT_LOAD -> Problem.MODEL
                        else -> Problem.RECOGNITION
                    },
                )
            }
        }
    }

    /** The result belongs to the model that was selected; a new one needs a new test. */
    fun reset() {
        job?.cancel()
        _state.value = State.Idle
    }

    private suspend fun measure(): State {
        val audio = context.assets.openFd("speech.ogg").use { file ->
            AudioDecoder { it.setDataSource(file.fileDescriptor, file.startOffset, file.length) }.use { decoder ->
                generateSequence { decoder.read() }.toList()
            }
        }.let { parts ->
            FloatArray(parts.sumOf { it.size }).also { all ->
                var at = 0
                for (part in parts) {
                    part.copyInto(all, at)
                    at += part.size
                }
            }
        }
        // The first run also loads the model and fills the caches.
        engine.transcribe(audio, Engine.Priority.SPEED_TEST)
        var best = Long.MAX_VALUE
        var text = ""
        repeat(2) {
            val start = SystemClock.elapsedRealtime()
            text = engine.transcribe(audio, Engine.Priority.SPEED_TEST)
            best = minOf(best, SystemClock.elapsedRealtime() - start)
        }
        return State.Done(audio.size / 16_000f, best / 1000f, text)
    }
}
