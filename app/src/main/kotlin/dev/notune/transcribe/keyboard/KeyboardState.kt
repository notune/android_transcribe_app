package dev.notune.transcribe.keyboard

import android.view.KeyEvent
import dev.notune.transcribe.dictation.Dictation
import kotlinx.coroutines.flow.MutableStateFlow

/** What the keyboard shows. */
class KeyboardState {
    enum class Missing { MICROPHONE, MODEL }

    enum class Key { OFFER, CANCEL, RECORD, BACKSPACE, SWITCH, SPACE, PUNCTUATION, ENTER }

    val dictation = MutableStateFlow<Dictation?>(null)
    val pending = MutableStateFlow<String?>(null)
    val missing = MutableStateFlow<Missing?>(null)
    val enterAction = MutableStateFlow<Int?>(null)

    /** Whether the punctuation key is there, as chosen in the settings. */
    val punctuation = MutableStateFlow(false)

    /** The mark the punctuation key shows and types. */
    val mark = MutableStateFlow(".")

    /** Whether the punctuation marks are open above the key. */
    val marksOpen = MutableStateFlow(false)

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
        marksOpen.value = false
    }

    fun onRemoteKey(code: Int, down: Boolean, repeat: Int): Boolean {
        val key = pointed.value
        val isPress = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
        val rows = rows()
        val column = rows.firstNotNullOfOrNull { row -> row.indexOf(key).takeIf { it >= 0 } } ?: 1
        val row = rows.indexOfFirst { key in it }
        val next = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (row >= 0) rows[row].getOrNull(column - 1) else Key.RECORD
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (row >= 0) rows[row].getOrNull(column + 1) else Key.RECORD
            KeyEvent.KEYCODE_DPAD_UP -> when (row) {
                -1 -> Key.RECORD
                1 -> if (pending.value != null || missing.value != null) Key.OFFER else null
                0 -> null
                else -> rows[row - 1].across(rows[row], column)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row >= 0) rows.getOrNull(row + 1)?.across(rows[row], column) else Key.RECORD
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

    /** The key in this row that lies above or below [column] of row [from]. The last keys stay together. */
    private fun List<Key>.across(from: List<Key>, column: Int): Key = if (from.size > 1 && column == from.lastIndex) last() else getOrElse(column) { last() }

    /** The keys as a remote control walks over them. */
    fun rows(): List<List<Key>> = listOf(
        listOf(Key.OFFER),
        listOf(Key.CANCEL, Key.RECORD, Key.BACKSPACE),
        if (punctuation.value) listOf(Key.SWITCH, Key.SPACE, Key.PUNCTUATION, Key.ENTER) else listOf(Key.SWITCH, Key.SPACE, Key.ENTER),
    )
}
