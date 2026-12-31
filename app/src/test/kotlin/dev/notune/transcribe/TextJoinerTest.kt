package dev.notune.transcribe

import dev.notune.transcribe.engine.TextJoiner
import org.junit.Assert.assertEquals
import org.junit.Test

class TextJoinerTest {
    @Test fun joinsPieces() {
        assertEquals("Hello there. How are you?", TextJoiner.join(listOf("Hello there.", " How are you? ", "", " ")))
        assertEquals("", TextJoiner.join(emptyList()))
        assertEquals("今日は。明日も。", TextJoiner.join(listOf("今日は。", "明日も。")))
        assertEquals("안녕하세요. 반갑습니다.", TextJoiner.join(listOf("안녕하세요.", "반갑습니다.")))
    }

    @Test fun fitsBetweenExistingText() {
        assertEquals("Hi.", TextJoiner.fit("", "Hi.", ""))
        assertEquals("Hi.", TextJoiner.fit(null, "Hi.", null))
        assertEquals(" Two.", TextJoiner.fit("One.", "Two.", ""))
        assertEquals("Two.", TextJoiner.fit("One. ", "Two.", ""))
        assertEquals("Two.", TextJoiner.fit("One.\n", "Two.", ""))
        assertEquals("Two.", TextJoiner.fit("One.\u00a0", "Two.", ""))
        assertEquals("big ", TextJoiner.fit("a ", "big", "house"))
        assertEquals(" big", TextJoiner.fit("a", "big", " house"))
        assertEquals("big", TextJoiner.fit("(", "big", ")"))
        assertEquals(" Two.", TextJoiner.fit("One 😀", "Two.", null))
    }

    @Test fun quotes() {
        assertEquals("Ja", TextJoiner.fit("„", "Ja", null))
        assertEquals(" sagte er", TextJoiner.fit("„Ja“", "sagte er", null))
        assertEquals("Yes", TextJoiner.fit("He said “", "Yes", null))
        assertEquals("Yes", TextJoiner.fit("He said \"", "Yes", null))
        assertEquals(" he said", TextJoiner.fit("\"Yes\"", "he said", null))
    }

    @Test fun marksTakeTheSpaceBeforeThem() {
        assertEquals(1, TextJoiner.spacesBeforeMark("word ", "."))
        assertEquals(1, TextJoiner.spacesBeforeMark("word ", "?"))
        assertEquals(0, TextJoiner.spacesBeforeMark("word", "."))
        assertEquals(0, TextJoiner.spacesBeforeMark("word  ", "."))
        assertEquals(0, TextJoiner.spacesBeforeMark("word\n", "."))
        assertEquals(0, TextJoiner.spacesBeforeMark(" ", "."))
        assertEquals(0, TextJoiner.spacesBeforeMark(null, "."))
        assertEquals(0, TextJoiner.spacesBeforeMark("word ", "("))
        assertEquals(0, TextJoiner.spacesBeforeMark("word ", "-"))
    }

    @Test fun languagesWithoutSpaces() {
        assertEquals("明日", TextJoiner.fit("今日", "明日", "は"))
        assertEquals("สวัสดี", TextJoiner.fit("ครับ", "สวัสดี", null))
    }
}
