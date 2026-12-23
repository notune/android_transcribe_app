package dev.notune.transcribe

import dev.notune.transcribe.keyboard.Slide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideTest {
    /** The cursor is at the bar; a selection is between two of them. */
    private fun slide(text: String): Slide {
        val start = text.indexOf('|')
        val plain = text.replace("|", "")
        val end = text.lastIndexOf('|')
        return Slide(plain, start, if (end == start) start else end - 1)
    }

    private fun Slide.cursor(): Int {
        assertEquals(start, end)
        return start
    }

    @Test fun movesByCharacters() {
        val slide = slide("Hello| world")
        assertTrue(slide.moveCursor(-2))
        assertEquals(3, slide.cursor())
        assertTrue(slide.moveCursor(4))
        assertEquals(7, slide.cursor())
    }

    @Test fun anEmojiIsOneCharacter() {
        val slide = slide("Hi😀|!")
        slide.moveCursor(-1)
        assertEquals(2, slide.cursor())
        slide.moveCursor(1)
        assertEquals(4, slide.cursor())
    }

    @Test fun stopsAtTheEndsOfTheText() {
        val slide = slide("ab|c")
        assertTrue(slide.moveCursor(5))
        assertEquals(3, slide.cursor())
        assertFalse(slide.moveCursor(1))
        slide.moveCursor(-10)
        assertEquals(0, slide.cursor())
        assertFalse(slide.moveCursor(-1))
        assertTrue("sliding back works at once", slide.moveCursor(1))
        assertFalse(slide("|").moveCursor(1))
    }

    @Test fun leavesASelectionOnTheSideOfTheFinger() {
        val left = slide("one |two| three")
        left.moveCursor(-1)
        assertEquals(3, left.cursor())
        val right = slide("one |two| three")
        right.moveCursor(1)
        assertEquals(8, right.cursor())
    }

    @Test fun followsTheFingerInRightToLeftText() {
        val slide = slide("English\nשלום| עולם")
        slide.moveCursor(-1)
        assertEquals(13, slide.cursor())
        slide.moveCursor(2)
        assertEquals(11, slide.cursor())
    }

    @Test fun selectsWholeWords() {
        val slide = slide("Hello big world | and more")
        assertTrue(slide.selectWords(1))
        assertEquals(10 to 16, slide.start to slide.end)
        assertTrue(slide.selectWords(1))
        assertEquals(6 to 16, slide.start to slide.end)
        assertTrue(slide.selectWords(-1))
        assertEquals(10 to 16, slide.start to slide.end)
    }

    @Test fun punctuationIsAStepOfItsOwn() {
        val slide = slide("Well, don't.|")
        slide.selectWords(1)
        assertEquals(11, slide.start)
        slide.selectWords(1)
        assertEquals(6, slide.start)
    }

    @Test fun canGiveAllWordsBack() {
        val slide = slide("one two|")
        slide.selectWords(20)
        assertEquals(0, slide.start)
        assertFalse(slide.selectWords(1))
        assertTrue("sliding back works at once", slide.selectWords(-1))
        assertEquals(4, slide.start)
        assertTrue(slide.hasWords)
        slide.selectWords(-5)
        assertFalse(slide.hasWords)
        slide.selectWords(1)
        assertEquals(4, slide.start)
        slide.giveBackWords()
        assertEquals(7 to 7, slide.start to slide.end)
    }

    @Test fun extendsASelection() {
        val slide = slide("one two |three|")
        slide.selectWords(1)
        assertEquals(4 to 13, slide.start to slide.end)
        slide.giveBackWords()
        assertEquals(8 to 13, slide.start to slide.end)
    }

    @Test fun startsInTheMiddleOfAWord() {
        val slide = slide("one twothree|four")
        slide.selectWords(1)
        assertEquals(4, slide.start)
    }
}
