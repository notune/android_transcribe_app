package dev.notune.transcribe.keyboard

import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import dev.notune.transcribe.engine.TextJoiner

/** Changes the text field that the keyboard is connected to. */
internal class Editor(private val service: InputMethodService) {
    /** Where the last inserted text stands selected, or null. */
    private var ownSelection: IntRange? = null

    /** The selection moved: it is no longer the one we made. */
    fun onSelectionChanged(start: Int, end: Int) {
        if (ownSelection?.let { it.first != start || it.last != end } == true) ownSelection = null
    }

    fun onNewField() {
        ownSelection = null
    }

    /** Inserts dictated [text] with fitting spaces. Returns false when there is no field to take it. */
    fun insert(text: String, select: Boolean): Boolean {
        val connection = service.currentInputConnection ?: return false
        connection.beginBatchEdit()
        try {
            keepOwnText()
            connection.finishComposingText()
            val fitted = TextJoiner.fit(connection.getTextBeforeCursor(64, 0), text, connection.getTextAfterCursor(16, 0))
            if (!connection.commitText(fitted, 1)) return false
            if (select) {
                val field = connection.getExtractedText(ExtractedTextRequest(), 0) ?: return true
                val end = field.startOffset + field.selectionEnd
                val start = end - fitted.length
                if (start >= 0 && connection.setSelection(start, end)) ownSelection = IntRange(start, end)
            }
            return true
        } finally {
            connection.endBatchEdit()
        }
    }

    /** Typing after a dictation must not replace the text that is selected only for a quick undo. */
    private fun keepOwnText() {
        val selection = ownSelection ?: return
        ownSelection = null
        service.currentInputConnection?.setSelection(selection.last, selection.last)
    }

    fun space() {
        keepOwnText()
        service.currentInputConnection?.commitText(" ", 1)
    }

    /** Deletes the selection or one character, just like the key of a real keyboard. */
    fun backspace() {
        ownSelection = null
        service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    /** Sends, searches or goes on where the field expects it, and starts a new line elsewhere. */
    fun enter() {
        keepOwnText()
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
