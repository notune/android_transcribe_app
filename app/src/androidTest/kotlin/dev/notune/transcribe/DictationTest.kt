package dev.notune.transcribe

import dev.notune.transcribe.audio.AudioInput
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.dictation.Dictation.Options
import dev.notune.transcribe.dictation.Dictation.Problem
import dev.notune.transcribe.dictation.Dictation.State
import dev.notune.transcribe.engine.Engine
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The recording and recognition behind panel, keyboard and service. */
class DictationTest {
    @Before fun reset() = Phone.reset()

    private fun start(input: AudioInput, options: Options = Options()) = Phone.onMain { Phone.app.dictations.start(input, options) }

    private fun finish(dictation: Dictation, seconds: Int = 90): Finished = runBlocking { withTimeout(seconds * 1000L) { dictation.await() } }

    private fun speak(script: ShortArray, speed: Float = 4f): Finished {
        val dictation = start(Speech(script, speed))
        Thread.sleep((script.size / 16 / speed).toLong() + 200)
        dictation.stop()
        return finish(dictation)
    }

    @Test fun speechBecomesText() = assertEquals(Speech.words, Speech.plain((speak(Speech.sample) as Finished.Text).text))

    @Test fun lastWordSurvivesAnEarlyStop() {
        val dictation = start(Speech(Speech.sample, 1f))
        Thread.sleep(10_400)  // "country" ends here
        dictation.stop()
        assertEquals(Speech.words, Speech.plain((finish(dictation) as Finished.Text).text))
    }

    @Test fun silenceAndNoiseGiveNothing() {
        assertEquals(Finished.Nothing, speak(Speech.silence(6f)))
        assertEquals(Finished.Nothing, speak(Speech.noise(20f), 10f))
        assertEquals(Finished.Nothing, speak(Speech.silence(0f)))
    }

    @Test fun missingMicrophoneIsReported() {
        assertEquals(Finished.Failed(Problem.MICROPHONE, false), finish(start({ throw IOException("test") })))
        speechBecomesText()
    }

    @Test fun mutedMicrophoneIsReported() {
        val muted = AudioInput {
            object : AudioInput.Stream {
                override fun read(buffer: ShortArray): Boolean { Thread.sleep(8); return true }
                override fun close() = Unit
            }
        }
        val dictation = start(muted)
        Thread.sleep(500)
        dictation.stop()
        assertEquals(Finished.Failed(Problem.MICROPHONE_SILENT, false), finish(dictation))
    }

    @Test fun microphoneThatBreaksOffKeepsWhatWasSaid() {
        val whole = Speech(Speech.sample, 8f)
        val breaking = AudioInput {
            val stream = whole.open()
            object : AudioInput.Stream by stream {
                var frames = 0
                override fun read(buffer: ShortArray) = ++frames < 180 && stream.read(buffer)  // 5.8 seconds
            }
        }
        assertTrue(Speech.plain((finish(start(breaking)) as Finished.Text).text).startsWith("and so my fellow americans"))
    }

    @Test fun cancelEndsAtOnceAndTheNextWorks() {
        val recording = start(Speech(Speech.sample))
        Thread.sleep(500)
        recording.cancel()
        assertEquals(Finished.Cancelled, finish(recording, 1))

        val transcribing = start(Speech(Speech.sample, 40f))
        Thread.sleep(400)
        transcribing.stop()
        Phone.waitUntil("transcribing") { transcribing.state.value != State.Recording }
        transcribing.cancel()
        assertEquals(Finished.Cancelled, finish(transcribing, 1))
        speechBecomesText()
        Phone.waitUntil("microphones closed") { Speech.running.get() == 0 }
    }

    @Test fun stopsByItselfAfterAPause() {
        val dictation = start(Speech(Speech.sample), Options(stopAfterSilence = 2f, giveUpAfter = 8f))
        assertEquals(Speech.words, Speech.plain((finish(dictation) as Finished.Text).text))
    }

    @Test fun givesUpWhenNobodySpeaks() = assertEquals(Finished.Nothing, finish(start(Speech(Speech.silence(60f), 8f), Options(stopAfterSilence = 2f, giveUpAfter = 8f))))

    @Test fun aNewDictationEndsTheOldOneWithItsText() {
        val first = start(Speech(Speech.sample, 20f))
        Thread.sleep(700)
        val second = start(Speech(Speech.sample, 20f))
        Thread.sleep(700)
        second.stop()
        assertEquals(Speech.words, Speech.plain((finish(first) as Finished.Text).text))
        assertEquals(Speech.words, Speech.plain((finish(second) as Finished.Text).text))
    }

    /** Ten minutes with long pauses: nothing invented, repeated or lost. */
    @Test fun longRecordingWithPauses() {
        val rounds = 24
        val script = (1..rounds).flatMap { i -> Speech.sample.toList() + (if (i % 3 == 0) Speech.noise(25f) else Speech.silence(i % 4 + 0.5f)).toList() }.toShortArray()
        val dictation = start(Speech(script, 60f))
        Thread.sleep((script.size / 16 / 60).toLong() + 300)
        dictation.stop()
        val text = Speech.plain((finish(dictation, 170) as Finished.Text).text)
        assertEquals(List(rounds) { Speech.words }.joinToString(" "), text)
    }

    @Test fun dictationGoesFirst() = runBlocking {
        val engine = Phone.app.engine
        val pcm = FloatArray(Speech.sample.size) { Speech.sample[it] / 32768f }
        val file = async(kotlinx.coroutines.Dispatchers.Default) { List(6) { engine.transcribe(pcm, Engine.Priority.FILE) } }
        delay(300)
        val dictation = start(Speech(Speech.sample, 20f))
        delay(700)
        dictation.stop()
        assertEquals(Speech.words, Speech.plain((dictation.await() as Finished.Text).text))
        assertTrue("the file waited", !file.isCompleted)
        for (text in file.await()) assertEquals(Speech.words, Speech.plain(text))
    }

    @Test fun levelMoves() = runBlocking {
        val dictation = start(Speech(Speech.sample))
        withTimeout(5000) { dictation.level.first { it > 0.5f } }
        withTimeout(5000) { dictation.heardSpeech.first { it } }
        dictation.cancel()
    }
}
