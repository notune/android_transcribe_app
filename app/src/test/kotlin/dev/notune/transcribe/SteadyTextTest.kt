package dev.notune.transcribe

import dev.notune.transcribe.subtitles.SteadyText
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class SteadyTextTest {
    @Test fun showsWordsOnceTwoGuessesAgree() {
        val text = SteadyText()
        assertEquals("", text.update("And so"))
        assertEquals("And so", text.update("And so my fellow"))
        assertEquals("", text.update("And so, my"))
        assertEquals(" my", text.update("And so my fellow Americans"))
        assertEquals(" fellow Americans,", text.update("And so my fellow Americans, ask"))
        assertEquals(" ask not.", text.finish("And so my fellow Americans, ask not."))
    }

    @Test fun addsPunctuationThatComesLater() {
        val text = SteadyText()
        text.update("hello world how")
        assertEquals("hello world", text.update("hello world how"))
        assertEquals(". How are you?", text.finish("hello world. How are you?"))
    }

    @Test fun neverRepeatsWhenAGuessChangesOldWords() {
        val text = SteadyText()
        text.update("I scream for ice cream today")
        assertEquals("I scream for ice cream", text.update("I scream for ice cream today"))
        assertEquals(" today and tomorrow.", text.finish("Ice cream for ice cream today and tomorrow."))
    }

    @Test fun shorterFinalGuessAddsNothing() {
        val text = SteadyText()
        text.update("one two three four")
        text.update("one two three four")
        assertEquals("", text.finish("one two"))
        assertEquals("next", text.finish("next"))
    }

    @Test fun chinese() {
        val text = SteadyText()
        text.update("今天天气")
        assertEquals("今天天气", text.update("今天天气很好"))
        assertEquals("很好。", text.finish("今天天气很好。"))
    }

    @Test fun growingGuessesGiveTheWholeTextOnce() {
        val words = List(400) { "w$it" }
        repeat(100) { seed ->
            val random = Random(seed)
            val steady = SteadyText()
            val out = StringBuilder()
            var end = 0
            while (end < 30) {
                end += 1 + random.nextInt(4)
                val guess = words.take(end).toMutableList()
                // The end of a guess is often wrong.
                if (random.nextInt(3) == 0) guess[guess.lastIndex] = "wrong"
                out.append(steady.update(guess.joinToString(" ")))
            }
            out.append(steady.finish(words.take(end).joinToString(" ")))
            assertEquals(words.take(end).joinToString(" "), out.toString())
        }
    }

    @Test fun slowPhonesShowAllButTheLastWordsAtOnce() {
        val steady = SteadyText()
        assertEquals("and so my", steady.update("and so my fellow americans ask", unsure = 3))
        assertEquals(" fellow americans ask", steady.update("and so my fellow americans ask not what", unsure = 3))
        assertEquals("", steady.update("and so", unsure = 3))
        assertEquals(" not what your country", steady.finish("and so my fellow americans ask not what your country"))
    }
}
