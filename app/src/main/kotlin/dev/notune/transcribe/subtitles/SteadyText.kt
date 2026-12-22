package dev.notune.transcribe.subtitles

/**
 * Turns repeated, changing guesses about the same speech into text that only
 * ever grows. A word is shown once two guesses in a row agree on it; what is
 * shown is never changed.
 */
class SteadyText {
    /** [text] includes the space before the word; [key] is what counts when comparing. */
    private data class Word(val text: String, val key: String)

    private var shown = emptyList<Word>()
    private var last = emptyList<Word>()

    /**
     * Takes a guess about unfinished speech and returns the text to add. All but the last [unsure] words are
     * shown without a second guess, for phones on which that would take too long.
     */
    fun update(guess: String, unsure: Int = Int.MAX_VALUE): String {
        val words = split(guess)
        var agreed = 0
        while (agreed < words.size && agreed < last.size && words[agreed].key == last[agreed].key) agreed++
        last = words
        // The speaker may be in the middle of the last word.
        return show(words, maxOf(minOf(agreed, words.size - 1), words.size - unsure), final = false)
    }

    /** Takes the final guess and returns the text to add. The next speech starts from zero. */
    fun finish(guess: String): String {
        val words = split(guess)
        val added = show(words, words.size, final = true)
        shown = emptyList()
        last = emptyList()
        return added
    }

    private fun show(words: List<Word>, until: Int, final: Boolean): String {
        val from = positionAfterShown(words)
        if (until < from) return ""
        val out = StringBuilder()
        // "world" was shown before its full stop was known.
        val previous = shown.lastOrNull()
        val same = words.getOrNull(from - 1)
        if (previous != null && same != null && same.key == previous.key && (final || until > from)) {
            val old = previous.text.trim()
            val new = same.text.trim()
            if (new.length > old.length && new.startsWith(old)) out.append(new, old.length, new.length)
        }
        val added = words.subList(from, until)
        added.forEach { out.append(it.text) }
        shown = words.subList(0, from) + added
        return out.toString()
    }

    /** How many of [words] say what is already shown, even if they say it differently. */
    private fun positionAfterShown(words: List<Word>): Int {
        if (shown.isEmpty()) return 0
        if (words.size >= shown.size && shown.indices.all { shown[it].key == words[it].key }) return shown.size
        // Edit distance between the shown words and every beginning of the guess.
        var row = IntArray(words.size + 1) { it }
        for (word in shown) {
            val next = IntArray(words.size + 1)
            next[0] = row[0] + 1
            for (j in 1..words.size) {
                next[j] = minOf(row[j - 1] + if (words[j - 1].key == word.key) 0 else 1, row[j] + 1, next[j - 1] + 1)
            }
            row = next
        }
        // Rather leave out a word than show one twice.
        return row.indices.minWith(compareBy({ row[it] }, { -it }))
    }

    private fun split(text: String): List<Word> {
        val words = mutableListOf<Word>()
        val current = StringBuilder()
        fun close() {
            if (current.isBlank()) return
            val word = current.toString()
            val key = word.filter { it.isLetterOrDigit() }.lowercase()
            // Punctuation on its own belongs to the word before.
            if (key.isEmpty() && words.isNotEmpty()) words[words.lastIndex] = words.last().let { it.copy(text = it.text + word) }
            else words += Word(word, key)
            current.clear()
        }
        for (c in text.trim()) {
            if (c.isWhitespace()) {
                close()
                current.clear()
                current.append(' ')
            } else {
                // Languages without spaces go character by character.
                val single = Character.UnicodeScript.of(c.code).let {
                    it == Character.UnicodeScript.HAN || it == Character.UnicodeScript.HIRAGANA ||
                        it == Character.UnicodeScript.KATAKANA || it == Character.UnicodeScript.THAI
                }
                if (single && current.any { !it.isWhitespace() }) close()
                current.append(c)
                if (single) close()
            }
        }
        close()
        return words
    }
}
