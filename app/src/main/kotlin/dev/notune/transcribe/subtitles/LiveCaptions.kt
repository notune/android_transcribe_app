package dev.notune.transcribe.subtitles

import android.os.SystemClock
import android.util.Log
import dev.notune.transcribe.BuildConfig
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.EngineException
import dev.notune.transcribe.engine.TextJoiner
import dev.notune.transcribe.engine.Vad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Turns a never-ending stream of sound into subtitles.
 *
 * Keeps up on any phone: slow ones get longer steps and shorter windows, and
 * when even that is not enough, it skips ahead instead of falling behind.
 */
class LiveCaptions(private val engine: Engine, private val vad: Vad) {
    private val frames = Channel<FloatArray>(Channel.UNLIMITED)
    private val _text = MutableStateFlow("")

    /** Grows at the end. The beginning is dropped now and then, at a word. */
    val text: StateFlow<String> = _text

    private val _failed = MutableStateFlow(false)

    /** True while no model can run. */
    val failed: StateFlow<Boolean> = _failed

    // The speech that is being worked on.
    private val window = ArrayDeque<FloatArray>()
    private val speech = ArrayDeque<Float>()  // probability for every frame of the window
    private var silent = 0  // frames without speech at the end of the window
    private var hasSpeech = false

    private val steady = SteadyText()
    private var stream: Engine.LiveStream? = null
    private var streams: Boolean? = null  // whether the model has a live mode; null when not known yet
    private var streamed = ""  // text of the stream that is already shown
    private var unfed = 0  // frames at the end of the window that the stream has not heard

    private var step = MIN_STEP_MILLIS
    private var limit = MAX_WINDOW
    private var nextGuess = 0L
    private var slow = false

    fun add(frame: FloatArray) {
        frames.trySend(frame)
    }

    /** Works until it is cancelled. */
    suspend fun run() = try {
        for (first in frames) {
            accept(first)
            while (true) accept(frames.tryReceive().getOrNull() ?: break)
            try {
                work()
                _failed.value = false
            } catch (e: EngineException) {
                Log.w("OfflineVoice", "subtitles: ${e.message}")
                _failed.value = true
                clearWindow()
            } catch (_: Engine.Lost) {
                // Another model or a dictation came in between. Start again with the next sound.
                stream = null
                streams = null
                clearWindow()
            }
        }
    } finally {
        engine.closeStream()
        vad.close()
    }

    private fun accept(frame: FloatArray) {
        val probability = vad.probability(frame)
        window += frame
        speech += probability
        unfed++
        if (probability >= (if (hasSpeech && silent == 0) 0.25f else 0.45f)) {
            silent = 0
            hasSpeech = true
        } else {
            silent++
        }
        if (!hasSpeech) trimTo(PADDING)
    }

    private suspend fun work() {
        if (!hasSpeech) return
        if (window.size > MAX_BACKLOG) skipAhead()
        if (streams == null || (streams == true && stream == null)) open()
        if (streams == true) workLive() else workInSteps()
    }

    // ---- Models that listen live ----

    private suspend fun open() {
        stream = engine.openStream()
        streams = stream != null
        streamed = ""
        unfed = window.size
    }

    private suspend fun workLive() {
        val live = stream ?: return
        val pause = silent >= LIVE_PAUSE
        if (unfed < LIVE_CHUNK && !pause) return
        val chunk = join(window.takeLast(unfed))
        unfed = 0
        show(newPart(live.feed(chunk)))
        trimTo(PADDING)
        if (pause) {
            show(newPart(live.finish()))
            addSpace()
            stream = null
            clearWindow()
        }
    }

    /** The stream repeats its whole text; returns what is new. */
    private fun newPart(all: String): String {
        if (all.length <= streamed.length) return ""
        return all.substring(streamed.length).also { streamed = all }
    }

    // ---- Models that need whole pieces of speech ----

    private suspend fun workInSteps() {
        val now = SystemClock.elapsedRealtime()
        when {
            silent >= PAUSE -> {
                show(steady.finish(recognize(window.size)))
                addSpace()
                clearWindow()
            }
            window.size >= limit -> {
                val cut = weakestPoint()
                show(steady.finish(recognize(cut)))
                repeat(cut) {
                    window.removeFirst()
                    speech.removeFirst()
                }
                addSpace()
                hasSpeech = speech.any { it >= 0.45f }
            }
            slow -> if (now >= nextGuess && window.size >= MIN_SPEECH_SLOW) show(steady.update(recognize(window.size), unsure = 3))
            now >= nextGuess && window.size >= MIN_SPEECH -> show(steady.update(recognize(window.size)))
        }
    }

    private suspend fun recognize(count: Int): String {
        val audio = join(window.take(count))
        val start = SystemClock.elapsedRealtime()
        val text = engine.transcribe(audio, Engine.Priority.SUBTITLES)
        val took = SystemClock.elapsedRealtime() - start
        if (BuildConfig.DEBUG) Log.d("OfflineVoice", "subtitles: ${count * 32} ms of sound took $took ms")
        slow = took > SLOW_MILLIS
        // Rest longer than you work: the phone also plays a video.
        step = (took * 1.3f).toLong().coerceIn(MIN_STEP_MILLIS, 6000)
        nextGuess = SystemClock.elapsedRealtime() + step
        // A window that takes long to recognize becomes shorter.
        val affordable = count * 2500 / took.coerceAtLeast(1)
        limit = affordable.toInt().coerceIn(MIN_WINDOW, MAX_WINDOW)
        return text
    }

    private fun weakestPoint(): Int {
        val end = window.size - 2
        val from = maxOf(PADDING, end * 3 / 5)
        return (from until end).minBy { speech[it - 1] + 2 * speech[it] + speech[it + 1] } + 1
    }

    /** Too far behind: better to miss a sentence than to show old ones. */
    private suspend fun skipAhead() {
        steady.finish("")
        stream?.let {
            try {
                show(newPart(it.finish()))
            } catch (_: EngineException) {
                // Its last words are among those that are skipped.
            }
            stream = null
        }
        trimTo(KEEP_AFTER_SKIP)
        unfed = window.size
        show(" …")
        addSpace()
    }

    // ---- The text ----

    private var spacePending = false

    /** The next text starts a new sentence or piece. */
    private fun addSpace() {
        spacePending = true
    }

    private fun show(added: String) {
        if (added.isBlank()) return
        val separate = spacePending
        spacePending = false
        _text.update { old -> if (separate || old.isEmpty()) TextJoiner.join(listOf(old, added)) else old + added }
    }

    /** Called by the window once lines have scrolled out of sight. */
    fun forget(characters: Int) = _text.update { it.drop(characters) }

    private fun clearWindow() {
        trimTo(PADDING)
        hasSpeech = false
        silent = 0
        unfed = window.size
    }

    private fun trimTo(count: Int) {
        while (window.size > count) {
            window.removeFirst()
            speech.removeFirst()
        }
    }

    private fun join(parts: List<FloatArray>): FloatArray {
        val out = FloatArray(parts.size * Vad.FRAME)
        parts.forEachIndexed { i, part -> part.copyInto(out, i * Vad.FRAME) }
        return out
    }

    private companion object {
        // In frames of 32 ms.
        const val PADDING = 10
        const val PAUSE = 17  // 0.55 s
        const val MIN_SPEECH = 25  // 0.8 s
        const val MIN_SPEECH_SLOW = 70  // 2.2 s
        const val MIN_WINDOW = 156  // 5 s
        const val MAX_WINDOW = 375  // 12 s
        const val MAX_BACKLOG = 562  // 18 s
        const val KEEP_AFTER_SKIP = 125  // 4 s
        const val LIVE_CHUNK = 10
        const val LIVE_PAUSE = 25
        const val MIN_STEP_MILLIS = 700L
        const val SLOW_MILLIS = 700L
    }
}
