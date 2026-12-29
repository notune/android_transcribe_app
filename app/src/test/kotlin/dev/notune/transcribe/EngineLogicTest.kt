package dev.notune.transcribe

import dev.notune.transcribe.audio.Resampler
import dev.notune.transcribe.engine.Cpu
import dev.notune.transcribe.engine.LanguageChoice
import dev.notune.transcribe.engine.Leveler
import dev.notune.transcribe.engine.ModelInfo
import dev.notune.transcribe.engine.PriorityGate
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EngineLogicTest {
    @Test fun urgentJobsGoFirst() = runTest {
        val gate = PriorityGate()
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        launch { gate.run(3, {}) { release.await(); order += "first" } }
        runCurrent()
        launch { gate.run(3, {}) { order += "file" } }
        launch { gate.run(1, {}) { order += "subtitles" } }
        launch { gate.run(0, {}) { order += "dictation" } }
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf("first", "dictation", "subtitles", "file"), order)
    }

    @Test fun quietPassagesAreRaised() {
        fun tone(peak: Float) = FloatArray(512) { peak * sin(it / 5f) }
        fun FloatArray.peak() = maxOf { abs(it) }
        val leveler = Leveler()
        assertEquals("loud stays as it is", 0.3f, leveler.level(tone(0.3f)).peak(), 0.01f)
        assertTrue("a short pause changes little", leveler.level(tone(0.002f)).peak() < 0.003f)
        repeat(150) { leveler.level(tone(0.002f)) }
        assertEquals("a quiet voice becomes audible", 0.064f, leveler.level(tone(0.002f)).peak(), 0.01f)
        assertTrue("loud again: never too loud", leveler.level(tone(0.9f)).peak() <= 1f)
        repeat(300) { leveler.level(FloatArray(512)) }
        assertEquals("silence stays silent", 0f, leveler.level(FloatArray(512)).peak(), 0f)
    }

    @Test fun holdStopsAndDelaysOtherWork() = runTest {
        val gate = PriorityGate()
        val stopped = AtomicBoolean()
        val order = mutableListOf<String>()
        val work = CompletableDeferred<Unit>()
        launch { gate.run(3, { stopped.set(true); work.complete(Unit) }) { work.await() } }
        runCurrent()
        val hold = gate.hold(0)
        assertTrue(stopped.get())
        launch { gate.run(3, {}) { order += "file" } }
        runCurrent()
        assertTrue(order.isEmpty())
        launch { gate.run(0, {}) { order += "dictation" } }
        runCurrent()
        assertEquals(listOf("dictation"), order)
        hold.close()
        hold.close()
        runCurrent()
        assertEquals(listOf("dictation", "file"), order)
    }

    @Test fun cancelledJobsDoNotBlockTheRest() = runTest {
        val gate = PriorityGate()
        val release = CompletableDeferred<Unit>()
        val running = launch { gate.run(1, {}) { release.await() } }
        val waiting = launch { gate.run(1, {}) { error("must not run") } }
        runCurrent()
        waiting.cancelAndJoin()
        running.cancelAndJoin()
        assertEquals(5, gate.run(3, {}) { 5 })
    }

    private fun model(languages: String, detects: Boolean) =
        ModelInfo("x", "x", languages.split(',').filter { it.isNotEmpty() }, true, detects, translates = false, streams = false)

    @Test fun languageFollowsTheUserThenTheHints() {
        val canary = model("en,de,es,fr", detects = false)
        assertEquals("de", LanguageChoice.resolve(canary, listOf("de"), listOf("fr-FR")))
        assertEquals("fr", LanguageChoice.resolve(canary, emptyList(), listOf("it-IT", "fr-FR")))
        assertEquals("en", LanguageChoice.resolve(canary, emptyList(), listOf("it-IT")))
        assertEquals("en", LanguageChoice.resolve(canary, listOf("ru"), emptyList()))
        val parakeet = model("en,de", detects = true)
        assertNull(LanguageChoice.resolve(parakeet, emptyList(), listOf("de")))
        assertNull(LanguageChoice.resolve(parakeet, listOf("ja"), listOf("de")))
        assertEquals("de-DE", LanguageChoice.resolve(model("en-US,de-DE", true), listOf("de"), emptyList()))
        assertNull(LanguageChoice.resolve(model("en", false), emptyList(), listOf("de")))
        assertNull(LanguageChoice.resolve(model("", false), emptyList(), listOf("de")))
    }

    @Test fun severalLanguagesAreLimitedAndFoundInTheModel() {
        val m = model("en-US,de-DE,fr,es", detects = false)
        assertEquals(listOf("de-DE", "en-US", "fr"), LanguageChoice.candidates(m, listOf("de", "en", "de-AT", "ja", "fr", "es")))
        assertEquals(listOf("de-DE"), LanguageChoice.candidates(m, listOf("de", "de-AT")))
    }

    @Test fun severalLanguagesFallBackToLastHeardThenFirst() {
        val canary = model("en,de,es", detects = false)
        val setting = listOf("de", "en")
        assertEquals("en", LanguageChoice.resolve(canary, setting, listOf("es"), lastDetected = "en"))
        assertEquals("de", LanguageChoice.resolve(canary, setting, listOf("es"), lastDetected = "es"))
        assertEquals("de", LanguageChoice.resolve(canary, setting, listOf("es")))
        val parakeet = model("en,de,es", detects = true)
        assertEquals("de", LanguageChoice.resolve(parakeet, setting, emptyList()))
        assertEquals("en", LanguageChoice.resolve(parakeet, setting, emptyList(), lastDetected = "en"))
    }

    @Test fun storedLanguagesAreParsed() {
        assertEquals(emptyList<String>(), LanguageChoice.parse(null))
        assertEquals(emptyList<String>(), LanguageChoice.parse("auto"))
        assertEquals(listOf("de"), LanguageChoice.parse("de"))
        assertEquals(listOf("de", "en", "fr"), LanguageChoice.parse("de, en,de,fr,it"))
    }

    @Test fun usesTheFastCores() {
        assertEquals(4, Cpu.fastCores(listOf(1800, 1800, 1800, 1800, 2400, 2400, 2400, 2400)))
        assertEquals(5, Cpu.fastCores(listOf(1700, 1700, 1700, 1700, 2300, 2300, 2300, 2300, 2900)))
        assertEquals(2, Cpu.fastCores(listOf(1800, 1800, 1800, 1800, 1800, 1800, 2200, 2200)))
        assertEquals(4, Cpu.fastCores(List(8) { 2000 }))
        assertEquals(2, Cpu.fastCores(List(2) { 0 }))
        assertEquals(4, Cpu.fastCores(listOf(1800, 1800, 1800, 1800, 1800, 1800, 1800, 3000)))
    }

    private fun tone(hertz: Double, rate: Int, seconds: Double) =
        FloatArray((rate * seconds).toInt()) { (0.5 * sin(2 * PI * hertz * it / rate)).toFloat() }

    private fun resample(input: FloatArray, from: Int, to: Int, block: Int): FloatArray {
        val resampler = Resampler(from, to)
        val out = input.toList().chunked(block).flatMap { resampler.process(it.toFloatArray(), it.size).toList() }
        return (out + resampler.flush().toList()).toFloatArray()
    }

    @Test fun resamplingKeepsSpeechAndRemovesTheRest() {
        for (from in listOf(8000, 11025, 22050, 44100, 48000, 96000)) {
            val out = resample(tone(1000.0, from, 1.0), from, 16000, 777)
            assertEquals("length from $from", 16000.0, out.size.toDouble(), 3.0)
            val expected = tone(1000.0, 16000, 1.0)
            val error = (200 until 15800).maxOf { abs(out[it] - expected[it]) }
            assertTrue("error $error from $from", error < 0.01)
        }
        val high = resample(tone(12000.0, 48000, 1.0), 48000, 16000, 1000)
        assertTrue(sqrt(high.drop(200).dropLast(200).sumOf { (it * it).toDouble() } / high.size) < 0.001)
    }

    @Test fun resamplingDoesNotDependOnBlockSize() {
        val input = tone(700.0, 44100, 0.5)
        val a = resample(input, 44100, 16000, 4096)
        val b = resample(input, 44100, 16000, 101)
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals(a[i], b[i], 1e-5f)
    }
}
