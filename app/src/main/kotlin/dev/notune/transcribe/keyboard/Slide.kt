package dev.notune.transcribe.keyboard

import java.text.BreakIterator
import kotlin.math.abs

/**
 * What a finger that slides over a key does to the text around the cursor.
 * [start] and [end] are the selection, or both the cursor when nothing is selected.
 */
internal class Slide(private val text: String, start: Int, end: Int) {
    var start = start
        private set
    var end = end
        private set

    private val firstStart = start
    private var words = 0

    /** In Arabic or Hebrew, the next character is on the left. */
    private val rightToLeft: Boolean by lazy {
        val line = text.substring(0, end).substringAfterLast('\n') + text.substring(end).substringBefore('\n')
        line.firstNotNullOfOrNull {
            when (Character.getDirectionality(it)) {
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> false
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
                else -> null
            }
        } ?: false
    }

    /**
     * Moves the cursor [by] characters to the right, or to the left if negative.
     * An emoji is one character, as for the reader. Returns false at the end of the text.
     */
    fun moveCursor(by: Int): Boolean {
        val forward = (by > 0) != rightToLeft
        val characters = BreakIterator.getCharacterInstance().also { it.setText(text) }
        val from = if (forward) end else start
        var at = from
        for (i in 1..abs(by)) {
            if (at == if (forward) text.length else 0) break
            at = if (forward) characters.following(at) else characters.preceding(at)
        }
        start = at
        end = at
        return at != from
    }

    /** Selects [by] more words before the cursor, or fewer if negative. Returns whether that changed anything. */
    fun selectWords(by: Int): Boolean {
        val before = start
        val boundaries = BreakIterator.getWordInstance().also { it.setText(text) }
        words = (words + by).coerceAtLeast(0)
        start = firstStart
        var missing = words
        while (missing > 0 && start > 0) {
            start = boundaries.preceding(start)
            if (!text[start].isWhitespace()) missing--
        }
        words -= missing  // so that sliding back works at once, however far the finger went
        return start != before
    }

    val hasWords get() = start != firstStart

    fun giveBackWords() {
        words = 0
        start = firstStart
    }
}
