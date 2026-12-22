package dev.notune.transcribe

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.uiautomator.By
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Android's SpeechRecognizer, as other apps use it. */
class RecognizerTest : RecognitionListener {
    private val events = CopyOnWriteArrayList<String>()
    private var text: String? = null
    private lateinit var recognizer: SpeechRecognizer

    @Before fun open() {
        Phone.reset()
        Phone.openPage()
        recognizer = Phone.onMain {
            SpeechRecognizer.createSpeechRecognizer(Phone.context, ComponentName(Phone.context, "dev.notune.transcribe.VoiceRecognitionService"))
                .also { it.setRecognitionListener(this) }
        }
    }

    @After fun close() {
        Phone.onMain { recognizer.destroy() }
        Phone.waitUntil("microphones closed") { Speech.running.get() == 0 }
    }

    private fun listen(change: Intent.() -> Unit = {}) = Phone.onMain {
        assumeTrue(Build.VERSION.SDK_INT != 30)
        recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US").apply(change))
    }

    private fun waitForEnd() = Phone.waitUntil("results or error, got $events", 40) { events.any { it == "results" || it.startsWith("error") } }

    @Test fun noticesTheEndByItself() {
        listen()
        waitForEnd()
        assertEquals(listOf("ready", "begin", "end", "results"), events)
        assertEquals(Speech.words, Speech.plain(text))
    }

    @Test fun givesPartialResults() {
        Phone.listen(Speech((1..3).flatMap { Speech.sample.toList() + Speech.silence(0.8f).toList() }.toShortArray(), 6f))
        listen { putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true) }
        waitForEnd()
        assertTrue(events.toString(), "partial" in events)
        assertEquals(List(3) { Speech.words }.joinToString(" "), Speech.plain(text))
    }

    @Test fun stopsOnRequest() {
        Phone.listen(Speech((1..20).flatMap { Speech.sample.toList() }.toShortArray()))
        listen()
        Phone.waitUntil("speech") { "begin" in events }
        SystemClock.sleep(2500)
        Phone.onMain { recognizer.stopListening() }
        waitForEnd()
        assertEquals("results", events.last())
    }

    @Test fun silenceEndsWithATimeout() {
        Phone.listen(Speech(Speech.silence(30f), 6f))
        listen()
        waitForEnd()
        assertEquals(listOf("ready", "error ${SpeechRecognizer.ERROR_SPEECH_TIMEOUT}"), events)
    }

    @Test fun failureIsReported() {
        Phone.listen { throw java.io.IOException("test") }
        listen()
        waitForEnd()
        assertEquals("error ${SpeechRecognizer.ERROR_AUDIO}", events.last())
        events.clear()
        Phone.listen(Speech(Speech.sample))
        listen()
        waitForEnd()
        assertEquals("results", events.last())
    }

    @Test fun cancelIsSilent() {
        listen()
        Phone.waitUntil("speech") { "begin" in events }
        Phone.onMain { recognizer.cancel() }
        Phone.waitUntil("microphone closed", 3) { Speech.running.get() == 0 }
        SystemClock.sleep(500)
        assertEquals(listOf("ready", "begin"), events)
    }

    /** The other tests ask from within the app, which Android 11 does not allow. */
    @Test fun worksForAnotherApp() {
        val other = Phone.context.packageName + ".test"
        Phone.shell("pm grant $other android.permission.RECORD_AUDIO")
        Phone.shell("am start -n $other/dev.notune.transcribe.OtherApp")
        Phone.waitUntil("an answer", 40) { Phone.isShown("results") || Phone.isShown("error") }
        val shown = Phone.device.findObject(By.textContains("ready")).text
        assertTrue(shown, shown.startsWith("ready begin end results "))
        assertEquals(Speech.words, Speech.plain(shown.substringAfter("results ")))
        Phone.shell("am force-stop $other")
    }

    override fun onReadyForSpeech(params: Bundle?) { events += "ready" }
    override fun onBeginningOfSpeech() { events += "begin" }
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() { events += "end" }
    override fun onError(error: Int) { events += "error $error" }
    override fun onResults(results: Bundle) {
        text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.first()
        events += "results"
    }
    override fun onPartialResults(partialResults: Bundle?) { if ("partial" !in events) events += "partial" }
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}
