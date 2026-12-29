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

    /** Slides from the middle of a key to the side, by a part of the width of the screen. */
    private fun slide(key: Int, by: Float, whileDown: () -> Unit = {}) {
        val from = Phone.find(key).visibleCenter
        val x = from.x.toFloat()
        val finger = Finger(x, from.y.toFloat())
        val target = x + by * Phone.device.displayWidth
        for (i in 1..20) finger.moveTo(x + (target - x) * i / 20)
        whileDown()
        finger.up()
    }

    @Test fun slidingOnSpaceMovesTheCursor() {
        focus(page.note)
        val text = "One 👩‍👩‍👧 two " + "three ".repeat(10)
        set(page.note, text)
        slide(R.string.key_space, -0.2f)
        Phone.waitUntil("cursor moved to the left") { Phone.onMain { page.note.selectionStart < text.length } }
        val moved = text.length - Phone.onMain { page.note.selectionStart }
        assertTrue("moved: $moved", moved in 4..15)
        assertEquals("no space was typed", text, content(page.note))
        slide(R.string.key_space, 0.45f)
        Phone.waitUntil("back at the end") { Phone.onMain { page.note.selectionStart == text.length } }
        Phone.find(R.string.key_space).click()
        Phone.waitUntil("a tap is still a space") { content(page.note) == "$text " }

        set(page.note, "A👩‍👩‍👧B", 1)
        slide(R.string.key_space, 0.045f)  // the first step
        Thread.sleep(500)
        assertEquals("over the whole emoji", content(page.note).length - 1, Phone.onMain { page.note.selectionStart })
    }

    @Test fun slidingFromBackspaceDeletesWords() {
        focus(page.note)
        val text = "Keep this. " + "word ".repeat(40)
        set(page.note, text)
        slide(R.string.key_backspace, -0.3f) {
            Phone.waitUntil("words are selected") { Phone.onMain { page.note.selectionStart < page.note.selectionEnd } }
            assertEquals("nothing is deleted yet", text, content(page.note))
        }
        Phone.waitUntil("words deleted") { content(page.note).length < text.length }
        val left = content(page.note)
        assertTrue("whole words: $left", left.startsWith("Keep this. ") && left.endsWith("word "))
        assertEquals(left.length, Phone.onMain { page.note.selectionEnd })
        Phone.find(R.string.key_backspace).click()
        Phone.waitUntil("a tap still deletes one letter") { content(page.note) == left.dropLast(1) }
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

    @Test fun insertedTextCanBeSelected() = selectsInsertedText()

    @Test fun insertedTextCanBeSelectedInABrowser() {
        page.note.likeBrowser = true
        selectsInsertedText()
    }

    private fun selectsInsertedText() {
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
        dictate()
        waitForWords(page.note, 2)
        Phone.onMain { page.note.selectAll() }
        dictate()  // what the user selects is replaced
        waitForWords(page.note, 1)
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

    @Test fun punctuationKeyOnlyWhenChosen() {
        focus(page.note)
        assertFalse(Phone.isShown(Phone.text(R.string.key_punctuation)))
        Phone.onMain { Phone.app.settings.punctuationKey.value = true }
        set(page.note, "Word ")
        Phone.find(R.string.key_punctuation).click()
        Phone.waitUntil("a full stop: ${content(page.note)}") { content(page.note) == "Word." }
        Phone.find(R.string.key_punctuation).longClick()
        val mark = Phone.device.wait(Until.findObject(By.text("?")), 3000)
        mark.click()
        Phone.waitUntil("a question mark: ${content(page.note)}") { content(page.note) == "Word.?" }
        assertFalse(Phone.device.hasObject(By.text(";")))  // the marks close again
        // The key now types the mark that was picked last.
        Phone.find(R.string.key_punctuation).click()
        Phone.waitUntil("the same mark again: ${content(page.note)}") { content(page.note) == "Word.??" }
        assertEquals("?", Phone.onMain { Phone.app.settings.punctuationMark.value })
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

    private fun isDefault() = Phone.shell("settings get secure default_input_method").trim() == Phone.keyboard

    @Test fun switchKeyInsertsTheTextFirst() {
        Phone.onMain { Phone.app.settings.selectInsertedText.value = true }
        focus(page.note)
        Phone.find(R.string.record).click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Thread.sleep(3000)
        Phone.find(R.string.key_switch).click()
        waitForWords(page.note)
        assertEquals(Speech.words, Speech.plain(content(page.note)))
        Phone.waitUntil("another keyboard or the picker") { !isDefault() || !Phone.onMain { page.hasWindowFocus() } }
        assertEquals("the next letter must not replace the text", Phone.onMain { page.note.selectionStart }, Phone.onMain { page.note.selectionEnd })
        assertEquals(null, Phone.app.pendingText.text.value)
        Phone.device.pressBack()
    }

    @Test fun doubleTapOnTheSwitchKeyLeavesWithoutTheText() {
        focus(page.note)
        Phone.find(R.string.record).click()
        Phone.waitUntil("recording") { Speech.running.get() == 1 }
        Thread.sleep(3000)
        val key = Phone.find(R.string.key_switch).visibleCenter
        repeat(2) {
            Finger(key.x.toFloat(), key.y.toFloat()).up()
            Thread.sleep(80)
        }
        Phone.waitUntil("another keyboard or the picker", 5) { !isDefault() || !Phone.onMain { page.hasWindowFocus() } }
        Thread.sleep(3000)
        assertEquals("", content(page.note))
        assertEquals(null, Phone.app.pendingText.text.value)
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
