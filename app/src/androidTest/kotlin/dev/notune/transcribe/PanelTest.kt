package dev.notune.transcribe

import android.app.Activity
import android.content.ClipboardManager
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.RecognizerIntent
import androidx.test.uiautomator.By
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The panel, asked by another app. */
class PanelTest {
    private lateinit var page: TestPage

    @Before fun open() {
        Phone.reset()
        page = Phone.openPage()
    }

    @After fun close() {
        Phone.onMain { TestPage.current?.finishAndRemoveTask() }
        Phone.waitUntil("microphones closed") { Speech.running.get() == 0 }
    }

    private fun log() = Phone.onMain { TestPage.current!!.log.text.toString() }  // rotating makes a new page

    private fun clipboard() = Phone.onMain {
        Speech.plain(page.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString())
    }

    private fun waitForAnswer(): String {
        Phone.waitUntil("an answer", 90) { log().isNotEmpty() }
        return log().trim()
    }

    private fun speak(button: String) {
        Phone.find(button).click()
        Phone.find(R.string.stop_recording)
        Phone.waitUntil("the sample is over") { Speech.running.get() == 1 }
        Thread.sleep(3000)
        Phone.find(R.string.stop_recording).click()
    }

    @Test fun answersWithText() {
        speak("ask for result")
        val answer = waitForAnswer()
        assertTrue(answer, answer.startsWith("result ${Activity.RESULT_OK} "))
        assertEquals(Speech.words, Speech.plain(answer.substringAfter("result -1 ")))
    }

    @Test fun showsThePromptOfTheApp() {
        Phone.find("ask for result").click()
        Phone.find("Say something")
        Phone.device.pressBack()
        assertEquals("result ${Activity.RESULT_CANCELED} null", waitForAnswer())
    }

    @Test fun answersThroughAPendingIntent() {
        speak("ask with pending intent")
        assertEquals("pending 1 " + Speech.words, Speech.plain(waitForAnswer()))
    }

    @Test fun withoutAnAskerTheTextIsCopied() {
        speak("ask without result")
        Phone.waitUntil("panel closed") { page.hasWindowFocus() }
        Phone.waitUntil("copied") { clipboard() == Speech.words }
    }

    /** Android's preview of copied text covers the button until the next touch, which is the one that opens the panel. */
    @Test fun buttonsAreFreeRightAfterCopying() {
        speak("ask without result")
        speak("ask without result")
        Phone.waitUntil("panel closed") { Speech.running.get() == 0 && page.hasWindowFocus() }
    }

    /** The text field may have lost its focus by the time the keyboard gets the text. */
    @Test fun forAKeyboardTheTextIsAlsoCopied() {
        val other = Phone.context.packageName + ".test"
        Phone.shell("am force-stop $other")
        Phone.find("ask for result").longClick()  // any touch removes the preview of an earlier copy
        Phone.find(R.string.cancel).click()
        Phone.shell("am start -n $other/dev.notune.transcribe.OtherApp --es panel yes")
        Phone.find(R.string.stop_recording)
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Thread.sleep(3000)
        Phone.find(R.string.stop_recording).click()
        Phone.waitUntil("an answer", 40) { Phone.isShown("answer") }
        val answer = Phone.device.findObject(By.textContains("answer")).text
        assertEquals(Speech.words, Speech.plain(answer.substringAfter("answer -1 ")))
        Phone.shell("am force-stop $other")
        Phone.waitUntil("back on the page") { page.hasWindowFocus() }  // only then the clipboard may be read
        assertEquals(Speech.words, clipboard())
    }

    @Test fun otherAudioPausesWhileRecording() {
        val manager = page.getSystemService(AudioManager::class.java)
        val changes = CopyOnWriteArrayList<Int>()
        val music = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener { changes += it }.build()
        for (pause in listOf(true, false)) {
            Phone.onMain { Phone.app.settings.pauseOtherAudio.value = pause }
            changes.clear()
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(music))
            Phone.find("ask for result").click()
            Phone.find(R.string.stop_recording)
            Phone.waitUntil("recording") { Speech.running.get() == 1 }
            if (pause) Phone.waitUntil("music pauses") { changes.toList() == listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) } else Thread.sleep(500)
            Phone.find(R.string.cancel).click()
            Phone.waitUntil("page is back") { page.hasWindowFocus() }
            if (pause) Phone.waitUntil("music goes on") { changes.lastOrNull() == AudioManager.AUDIOFOCUS_GAIN } else Thread.sleep(500)
            if (!pause) assertEquals(emptyList<Int>(), changes.toList())
            manager.abandonAudioFocusRequest(music)
        }
    }

    @Test fun cancelButton() {
        Phone.find("ask for result").click()
        Phone.find(R.string.cancel).click()
        assertEquals("result ${Activity.RESULT_CANCELED} null", waitForAnswer())
    }

    @Test fun nothingRecognizedOffersAnotherTry() {
        Phone.listen(Speech(Speech.silence(1f)))
        Phone.find("ask for result").click()
        Phone.find(R.string.stop_recording).click()
        Phone.find(R.string.nothing_recognized)
        Phone.listen(Speech(Speech.sample))
        Phone.find(R.string.try_again).click()
        Phone.find(R.string.stop_recording)
        Phone.device.pressBack()
        assertEquals("result ${Activity.RESULT_CANCELED} null", waitForAnswer())
    }

    @Test fun closingAfterNothingSaysSo() {
        Phone.listen(Speech(Speech.silence(1f)))
        Phone.find("ask for result").click()
        Phone.find(R.string.stop_recording).click()
        Phone.find(R.string.nothing_recognized)
        Phone.find(R.string.close).click()
        assertEquals("result ${RecognizerIntent.RESULT_NO_MATCH} null", waitForAnswer())
    }

    @Test fun neverRecordsUnseen() {
        Phone.find("ask for result").click()
        Phone.find(R.string.stop_recording)
        Phone.device.pressHome()
        Phone.waitUntil("recording ended", 3) { Speech.running.get() == 0 }
        Phone.device.executeShellCommand("am start -n ${Phone.context.packageName}/dev.notune.transcribe.TestPage --activity-single-top")
        assertEquals("result ${Activity.RESULT_CANCELED} null", waitForAnswer())
    }

    @Test fun recordingEndsWithTheAppThatAsked() {
        Phone.find("ask for result").click()
        Phone.find(R.string.stop_recording)
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Phone.onMain { page.finishAndRemoveTask() }
        Phone.waitUntil("recording ended", 3) { Speech.running.get() == 0 }
    }

    @Test fun leavingWhileTranscribingStillAnswers() {
        val script = (1..6).flatMap { Speech.sample.toList() }.toShortArray()
        Phone.listen(Speech(script, 60f))
        Phone.find("ask for result").click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Thread.sleep(1300)
        Phone.find(R.string.stop_recording).click()
        Phone.device.pressHome()
        Thread.sleep(500)
        Phone.device.executeShellCommand("am start -n ${Phone.context.packageName}/dev.notune.transcribe.TestPage --activity-single-top")
        val answer = waitForAnswer()
        assertEquals(List(6) { Speech.words }.joinToString(" "), Speech.plain(answer.substringAfter("result -1 ")))
    }

    @Test fun rotationKeepsRecording() {
        Phone.find("ask for result").click()
        Phone.find(R.string.stop_recording)
        Phone.device.setOrientationLeft()
        Phone.find(R.string.stop_recording)
        assertEquals(1, Speech.running.get())
        Phone.device.setOrientationNatural()
        Thread.sleep(2500)
        Phone.find(R.string.stop_recording).click()
        assertEquals(Speech.words, Speech.plain(waitForAnswer().substringAfter("result -1 ")))
        Phone.device.unfreezeRotation()
    }
}
