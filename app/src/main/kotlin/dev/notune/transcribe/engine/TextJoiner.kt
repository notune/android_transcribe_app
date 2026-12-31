package dev.notune.transcribe.engine

/** Puts pieces of text together with the right spaces. */
object TextJoiner {
    private val CLOSING = ".,;:!?…)]}»›%".map { it.code }.toSet()

    fun join(parts: List<String>): String {
        val out = StringBuilder()
        for (part in parts) {
            val text = part.trim()
            if (text.isEmpty()) continue
            if (needsSpace(out, text)) out.append(' ')
            out.append(text)
        }
        return out.toString()
    }

    /**
     * [text] with the spaces it needs between [before] and [after], the text
     * around the cursor (null when the app does not tell).
     */
    fun fit(before: CharSequence?, text: String, after: CharSequence?): String {
        val start = if (needsSpace(before ?: "", text)) " " else ""
        val next = after?.firstOrNull()
        val end = if (next != null && next.isLetterOrDigit() && needsSpace(text, after)) " " else ""
        return start + text + end
    }

    /**
     * How many characters before the cursor a typed [mark] replaces: the space
     * between a word and a closing mark, so that "word ." becomes "word.".
     */
    fun spacesBeforeMark(before: CharSequence?, mark: String): Int {
        if (before == null || before.length < 2 || mark.isEmpty()) return 0
        if (Character.codePointAt(mark, 0) !in CLOSING) return 0
        return if (before.last() == ' ' && !isSpace(Character.codePointBefore(before, before.length - 1))) 1 else 0
    }

    private fun needsSpace(before: CharSequence, after: CharSequence): Boolean {
        if (before.isEmpty() || after.isEmpty()) return false
        val left = Character.codePointBefore(before, before.length)
        val right = Character.codePointAt(after, 0)
        return !isSpace(left) && !isSpace(right) && !opensHere(before) && right !in CLOSING &&
            !writesWithoutSpaces(left) && !writesWithoutSpaces(right)
    }

    private fun isSpace(c: Int) = Character.isWhitespace(c) || Character.isSpaceChar(c)

    /** True after an opening bracket or quote, or a sign that sticks to the next word. */
    private fun opensHere(before: CharSequence): Boolean = when (before.last()) {
        in "([{¿¡„‚«‹/@#" -> true
        // Opens an English quote, but closes a German one.
        '“' -> '„' !in before
        '"', '\'' -> before.length == 1 || before[before.length - 2].isWhitespace()
        else -> false
    }

    /** Chinese and Japanese, with their punctuation, and Thai, Lao, Khmer and Burmese. */
    private fun writesWithoutSpaces(c: Int): Boolean = when (Character.UnicodeScript.of(c)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.THAI, Character.UnicodeScript.LAO, Character.UnicodeScript.KHMER,
        Character.UnicodeScript.MYANMAR -> true
        else -> c in 0x3000..0x303F || c in 0xFF00..0xFFEF
    }
}
