package dev.notune.transcribe.keyboard

import android.view.KeyEvent
import dev.notune.transcribe.dictation.Dictation
import kotlinx.coroutines.flow.MutableStateFlow

/** What the keyboard shows. */
class KeyboardState {
    enum class Missing { MICROPHONE, MODEL }

    enum class Key { OFFER, CANCEL, RECORD, BACKSPACE, SWITCH, SPACE, ENTER }

    val dictation = MutableStateFlow<Dictation?>(null)
    val pending = MutableStateFlow<String?>(null)
    val missing = MutableStateFlow<Missing?>(null)
    val enterAction = MutableStateFlow<Int?>(null)

    /** When the user asked for the other keyboard, while the text for this one is still on its way. */
    val leaving = MutableStateFlow<Long?>(null)

    /** The key that a remote control points at, or null without one. */
    val pointed = MutableStateFlow<Key?>(null)

    /** Set by the interface: does what the key does. */
    var press: (Key) -> Unit = {}

    /** Counts up when all held keys must stop repeating. */
    var releases = 0
        private set

    fun release() {
        releases++
        pointed.value = null
    }

    fun onRemoteKey(code: Int, down: Boolean, repeat: Int): Boolean {
        val key = pointed.value
        val isPress = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
        val column = ROWS.firstNotNullOfOrNull { row -> row.indexOf(key).takeIf { it >= 0 } } ?: 1
        val row = ROWS.indexOfFirst { key in it }
        val next = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (row >= 0) ROWS[row].getOrNull(column - 1) else Key.RECORD
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (row >= 0) ROWS[row].getOrNull(column + 1) else Key.RECORD
            KeyEvent.KEYCODE_DPAD_UP -> when (row) {
                -1 -> Key.RECORD
                1 -> if (pending.value != null || missing.value != null) Key.OFFER else null
                0 -> null
                else -> ROWS[row - 1][column]
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row >= 0) ROWS.getOrNull(row + 1)?.let { it.getOrElse(column) { _ -> it.last() } } else Key.RECORD
            else -> if (isPress) key ?: Key.RECORD else return false
        }
        if (!down) return true
        if (isPress) {
            pointed.value = next
            if (repeat == 0 || next == Key.BACKSPACE || next == Key.SPACE) next?.let(press)
        } else if (next != null) {
            pointed.value = next
        }
        return true
    }

    companion object {
        val ROWS = listOf(
            listOf(Key.OFFER),
            listOf(Key.CANCEL, Key.RECORD, Key.BACKSPACE),
            listOf(Key.SWITCH, Key.SPACE, Key.ENTER),
        )
    }
}
