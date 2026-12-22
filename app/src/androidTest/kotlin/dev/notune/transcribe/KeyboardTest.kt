package dev.notune.transcribe

import android.os.Build
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** The voice keyboard in the text fields of another app. */
class KeyboardTest {
    private lateinit var page: TestPage
    private var before = ""

    @Before fun open() {
        before = Phone.shell("settings get secure default_input_method").trim()
        Phone.shell("ime enable ${Phone.keyboard}")
        // The test tool stops the app by force before each run. If the voice keyboard was in use, Android
        // keeps the dead connection to it until another keyboard has been chosen in between.
        Phone.shell("ime list -s").lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && it != Phone.keyboard }
            ?.let { Phone.shell("ime set $it") }
        Phone.shell("ime set ${Phone.keyboard}")
        Phone.reset()
        page = Phone.openPage()
    }

    @After fun close() {
        Phone.onMain { TestPage.current?.finishAndRemoveTask() }
        Phone.waitUntil("microphones closed") { Speech.running.get() == 0 }
        if (before.isNotEmpty() && before != "null") Phone.shell("ime set $before")
    }

    private fun focus(field: EditText) {
        Phone.find(label(field)).click()
        Phone.waitUntil("${field.hint} has the focus") { Phone.onMain { field.hasFocus() } }
        // Android ignores a tap while it is still connecting to the keyboard of the restarted app.
        if (!Phone.device.wait(Until.hasObject(By.desc(Phone.text(R.string.key_space))), 3000)) Phone.find(label(field)).click()
        Phone.find(R.string.key_space)
    }

    private fun label(field: EditText) = Phone.onMain { field.text.ifEmpty { field.hint }.toString() }
    private fun content(field: EditText) = Phone.onMain { field.text.toString() }
    private fun set(field: EditText, text: String, cursor: Int = text.length) = Phone.onMain {
        field.setText(text)
        field.setSelection(cursor)
    }

    private fun dictate() {
        Phone.find(R.string.record).click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Thread.sleep(3000)
        Phone.find(R.string.stop_recording).click()
    }

    private fun waitForWords(field: EditText, count: Int = 1) =
        Phone.waitUntil("text in ${field.hint}: ${content(field)}", 40) { Regex("fellow").findAll(content(field)).count() == count }

    @Test fun dictatesWithTheRightSpaces() {
        focus(page.note)
        dictate()
        waitForWords(page.note)
        assertEquals(Speech.words, Speech.plain(content(page.note)))
        assertFalse(content(page.note).startsWith(" "))
        dictate()
        waitForWords(page.note, 2)
        assertEquals(Speech.words + " " + Speech.words, Speech.plain(content(page.note)))
        assertFalse(content(page.note).contains("  "))
    }

    @Test fun insertsBetweenWords() {
        focus(page.note)
        set(page.note, "Before after", 6)
        dictate()
        waitForWords(page.note)
        assertEquals("before " + Speech.words + " after", Speech.plain(content(page.note)))
    }

    @Test fun spaceEnterAndBackspace() {
        focus(page.note)
        set(page.note, "Hi😀")
        Phone.find(R.string.key_backspace).click()
        Phone.waitUntil("emoji deleted") { content(page.note) == "Hi" }
        Phone.find(R.string.key_space).click()
        Phone.waitUntil("space") { content(page.note) == "Hi " }
        Phone.find(R.string.key_new_line).click()
        Phone.waitUntil("new line") { content(page.note) == "Hi \n" }
    }

    @Test fun heldKeysRepeat() {
        focus(page.note)
        set(page.note, "x".repeat(60))
        val key = Phone.find(R.string.key_backspace)
        key.click(1200)
        val left = content(page.note).length
        assertTrue("left: $left", left in 25..55)
        Thread.sleep(400)
        assertEquals("stops when released", left, content(page.note).length)
        Phone.find(R.string.key_space).click(1000)
        assertTrue(content(page.note).takeLast(5) == "     ")
    }

    @Test fun enterDoesWhatTheFieldExpects() {
        focus(page.search)
        Phone.find(R.string.key_search).click()
        Phone.waitUntil("search") { page.log.text.contains("search action ${EditorInfo.IME_ACTION_SEARCH}") }
        focus(page.send)
        Phone.find(R.string.key_send).click()
        Phone.waitUntil("send") { page.log.text.contains("send action ${EditorInfo.IME_ACTION_SEND}") }
    }

    @Test fun movingToAnotherFieldKeepsTheText() {
        focus(page.note)
        Phone.find(R.string.record).click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Thread.sleep(3000)
        focus(page.send)
        Phone.find(R.string.stop_recording).click()
        Phone.waitUntil("text is offered", 30) { Phone.app.pendingText.text.value != null }
        assertEquals("", content(page.note))
        assertEquals("", content(page.send))
        Phone.find(Phone.text(R.string.insert_pending).substringBefore("%")).click()
        waitForWords(page.send)
        assertEquals(null, Phone.app.pendingText.text.value)
    }

    @Test fun closingTheKeyboardKeepsTheText() {
        focus(page.note)
        Phone.find(R.string.record).click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Thread.sleep(3000)
        Phone.device.pressBack()
        Phone.waitUntil("recording ended", 3) { Speech.running.get() == 0 }
        Phone.waitUntil("text is kept", 30) { Phone.app.pendingText.text.value != null }
        assertEquals("", content(page.note))
        focus(page.note)
        Phone.find(Phone.text(R.string.insert_pending).substringBefore("%")).click()
        waitForWords(page.note)
    }

    @Test fun recordsOnWhenHiddenIfWanted() {
        Phone.onMain { Phone.app.settings.recordWhenHidden.value = true }
        focus(page.note)
        Phone.find(R.string.record).click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Phone.device.pressBack()
        Phone.waitUntil("keyboard hidden") { !Phone.isShown(Phone.text(R.string.key_space)) }
        Thread.sleep(3000)
        assertEquals(1, Speech.running.get())
        assertTrue(Phone.isForeground("dictation.DictationService"))
        focus(page.note)
        Phone.find(R.string.stop_recording).click()
        waitForWords(page.note)
        assertEquals(Speech.words, Speech.plain(content(page.note)))
    }

    @Test fun startsOnlyWhenTheKeyboardOpens() {
        // Android 8 opens the keyboard together with the page.
        if (Phone.device.wait(Until.hasObject(By.desc(Phone.text(R.string.key_space))), 1500)) {
            Phone.device.pressBack()
            Phone.waitUntil("keyboard hidden") { !Phone.isShown(Phone.text(R.string.key_space)) }
        }
        Phone.onMain { Phone.app.settings.recordOnOpen.value = true }
        focus(page.note)
        Phone.waitUntil("recording by itself", 5) { Speech.running.get() == 1 }
        Phone.find(R.string.cancel).click()
        Phone.waitUntil("cancelled", 3) { Speech.running.get() == 0 }
        set(page.note, "some words", 4)
        focus(page.send)
        focus(page.search)
        Thread.sleep(700)
        assertEquals("moving between fields starts nothing", 0, Speech.running.get())
        Phone.device.pressBack()
        Phone.waitUntil("keyboard hidden") { !Phone.isShown(Phone.text(R.string.key_space)) }
        focus(page.search)
        Phone.waitUntil("recording again", 5) { Speech.running.get() == 1 }
        Phone.find(R.string.cancel).click()
    }

    @Test fun insertedTextCanBeSelected() {
        Phone.onMain { Phone.app.settings.selectInsertedText.value = true }
        focus(page.note)
        set(page.note, "Keep this.")
        dictate()
        waitForWords(page.note)
        Phone.waitUntil("selected") { Phone.onMain { page.note.selectionStart == 10 && page.note.selectionEnd == page.note.length() } }
        dictate()  // goes on after the selected text instead of replacing it
        waitForWords(page.note, 2)
        Phone.waitUntil("selected again") { Phone.onMain { page.note.selectionStart != page.note.selectionEnd } }
        Phone.find(R.string.key_backspace).click()
        waitForWords(page.note, 1)
        assertEquals("keep this " + Speech.words, Speech.plain(content(page.note)))
    }

    @Test fun cancelThrowsAway() {
        focus(page.note)
        Phone.find(R.string.record).click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Phone.find(R.string.cancel).click()
        Phone.waitUntil("microphone closed", 3) { Speech.running.get() == 0 }
        Thread.sleep(500)
        assertEquals("", content(page.note))
        assertEquals(null, Phone.app.pendingText.text.value)
    }

    @Test fun keysStayInPlace() {
        focus(page.note)
        fun places() = listOf(R.string.key_space, R.string.key_backspace, R.string.key_switch, R.string.key_new_line, R.string.cancel).map { Phone.find(it).visibleBounds }
        val idle = places()
        Phone.find(R.string.record).click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        assertEquals(idle, places())
        Phone.find(R.string.stop_recording).click()
        assertEquals(idle, places())
        waitOrNothing()
        assertEquals(idle, places())
    }

    private fun waitOrNothing() = Phone.waitUntil("finished", 30) { Phone.isShown(Phone.text(R.string.record)) }

    @Test fun switchKeyGoesBackToTheOtherKeyboard() {
        focus(page.note)
        Phone.find(R.string.key_switch).click()
        Phone.waitUntil("another keyboard, the picker or the settings") {
            Phone.shell("settings get secure default_input_method").trim() != Phone.keyboard || !Phone.isShown(Phone.text(R.string.key_space)) ||
                !Phone.onMain { page.hasWindowFocus() }
        }
        Phone.device.pressBack()
    }

    @Test fun worksInLandscape() {
        val upright = page
        Phone.device.setOrientationLeft()
        Phone.waitUntil("the rotated page") { TestPage.current !== upright && TestPage.current?.hasWindowFocus() == true }
        page = TestPage.current!!
        focus(page.note)
        dictate()
        waitForWords(page.note)
        Phone.device.setOrientationNatural()
        Phone.device.unfreezeRotation()
    }

    @Test fun speaksTheLanguageChosenForTheApp() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        focus(page.note)
        try {
            Phone.shell("cmd locale set-app-locales ${Phone.context.packageName} --user 0 --locales de-DE")
            // The new language restarts the page; its keyboard may be open or closed after that.
            if (!Phone.device.wait(Until.hasObject(By.desc("Leerzeichen")), 3000)) Phone.find("note").click()
            Phone.find("Leerzeichen")
        } finally {
            Phone.shell("cmd locale set-app-locales ${Phone.context.packageName} --user 0 --locales en-US")
        }
    }
}
