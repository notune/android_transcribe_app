package dev.notune.transcribe.keyboard

import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import dev.notune.transcribe.engine.TextJoiner
import kotlin.math.abs

/** Changes the text field that the keyboard is connected to. */
internal class Editor(private val service: InputMethodService) {
    /** Where the last inserted text stands selected, or null. */
    private var ownSelection: IntRange? = null

    /** What a finger is doing on the space bar or the delete key, and where its text begins in the field. */
    private var slide: Slide? = null
    private var slideOffset = 0

    /** Whether the field has told that selection. Browsers first tell where the cursor was before it. */
    private var ownSelectionSeen = false

    fun onSelectionChanged(start: Int, end: Int) {
        val own = ownSelection ?: return
        if (own.first == start && own.last == end) {
            ownSelectionSeen = true
        } else if (ownSelectionSeen) {
            ownSelection = null  // it moved, so it is no longer the one we made
        }
    }

    fun onNewField() {
        ownSelection = null
        slide = null
    }

    /** Inserts dictated [text] with fitting spaces. Returns false when there is no field to take it. */
    fun insert(text: String, select: Boolean): Boolean {
        val connection = service.currentInputConnection ?: return false
        connection.beginBatchEdit()
        try {
            releaseSelection()
            connection.finishComposingText()
            val fitted = TextJoiner.fit(connection.getTextBeforeCursor(64, 0), text, connection.getTextAfterCursor(16, 0))
            if (!connection.commitText(fitted, 1)) return false
            if (select) {
                val field = connection.getExtractedText(ExtractedTextRequest(), 0) ?: return true
                val end = field.startOffset + field.selectionEnd
                val start = end - fitted.length
                if (start >= 0) {
                    ownSelection = IntRange(start, end)
                    ownSelectionSeen = false
                    if (!connection.setSelection(start, end)) ownSelection = null
                }
            }
            return true
        } finally {
            connection.endBatchEdit()
        }
    }

    /** Typing must not replace text that is selected only for a quick undo or by a finger that still slides. */
    private fun releaseSelection() {
        endSlide(delete = false)
        val selection = ownSelection ?: return
        ownSelection = null
        val connection = service.currentInputConnection ?: return
        // Without word from the field, make sure that the user has not put the cursor elsewhere.
        if (!ownSelectionSeen && connection.getSelectedText(0)?.length != selection.last - selection.first) return
        connection.setSelection(selection.last, selection.last)
    }

    fun space() {
        releaseSelection()
        service.currentInputConnection?.commitText(" ", 1)
    }

    /** Types a punctuation [mark]. A closing mark takes the place of the space before it. */
    fun punctuate(mark: String) {
        releaseSelection()
        val connection = service.currentInputConnection ?: return
        connection.beginBatchEdit()
        try {
            connection.finishComposingText()
            val spaces = TextJoiner.spacesBeforeMark(connection.getTextBeforeCursor(2, 0), mark)
            if (spaces > 0 && connection.getSelectedText(0).isNullOrEmpty()) connection.deleteSurroundingText(spaces, 0)
            connection.commitText(mark, 1)
        } finally {
            connection.endBatchEdit()
        }
    }

    /** Deletes the selection or one character, just like the key of a real keyboard. */
    fun backspace() {
        endSlide(delete = false)
        ownSelection = null
        service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    /** A finger begins to slide. Until it is lifted, it works on the text as it is now. */
    fun beginSlide() {
        slide = null
        val connection = service.currentInputConnection ?: return
        connection.finishComposingText()
        val before = connection.getTextBeforeCursor(SLIDE_REACH, 0)?.toString() ?: return
        val selected = connection.getSelectedText(0)?.toString().orEmpty()
        val after = connection.getTextAfterCursor(SLIDE_REACH, 0)?.toString().orEmpty()
        // What onUpdateSelection told may be about an older text. If the field does not answer
        // but all the text before the cursor is here, the position is known anyway.
        val field = connection.getExtractedText(ExtractedTextRequest(), 0)
        val start = field?.let { it.startOffset + minOf(it.selectionStart, it.selectionEnd) }?.takeIf { it >= before.length }
            ?: if (before.length < SLIDE_REACH) before.length else return
        slideOffset = start - before.length
        val end = before.length + selected.length
        // After a dictation, the cursor is at the end of the new text, even if that is selected.
        slide = Slide(before + selected + after, if (ownSelection != null) end else before.length, end)
        ownSelection = null
    }

    /** Moves the cursor [by] characters to the right. Returns whether it moved. */
    fun slideCursor(by: Int): Boolean {
        if (service.currentInputEditorInfo?.inputType == InputType.TYPE_NULL) {
            // A terminal, for example. It has no text to look at, but knows the arrow keys.
            repeat(abs(by)) { service.sendDownUpKeyEvents(if (by < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }
            return true
        }
        val slide = slide ?: return false
        return slide.moveCursor(by).also { showSlide(slide) }
    }

    /** Selects a word more for every step to the left. Returns whether the selection changed. */
    fun slideDelete(by: Int): Boolean {
        val slide = slide ?: return false
        return slide.selectWords(-by).also { showSlide(slide) }
    }

    private fun showSlide(slide: Slide) {
        service.currentInputConnection?.setSelection(slideOffset + slide.start, slideOffset + slide.end)
    }

    /** The finger is up. Deletes the selected words, or gives them back. */
    fun endSlide(delete: Boolean) {
        val slide = slide ?: return
        this.slide = null
        if (!slide.hasWords) return
        val connection = service.currentInputConnection ?: return
        if (delete) {
            connection.beginBatchEdit()
            connection.setSelection(slideOffset + slide.end, slideOffset + slide.end)
            connection.deleteSurroundingText(slide.end - slide.start, 0)
            connection.endBatchEdit()
        } else {
            slide.giveBackWords()
            showSlide(slide)
        }
    }

    /** Sends, searches or goes on where the field expects it, and starts a new line elsewhere. */
    fun enter() {
        releaseSelection()
        val connection = service.currentInputConnection ?: return
        val info = service.currentInputEditorInfo
        when (val action = enterAction(info)) {
            null -> if (info != null && info.inputType == InputType.TYPE_NULL) {
                service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            } else {
                connection.commitText("\n", 1)
            }
            else -> connection.performEditorAction(action)
        }
    }

    companion object {
        /** Characters on each side of the cursor. No finger slides farther in one go. */
        private const val SLIDE_REACH = 4000

        /** The action behind the enter key, or null for a new line. */
        fun enterAction(info: EditorInfo?): Int? {
            if (info == null) return null
            if (info.actionLabel != null && info.actionId != 0) return info.actionId
            if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return null
            return when (val action = info.imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_PREVIOUS -> action
                else -> null
            }
        }
    }
}
