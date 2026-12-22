package dev.notune.transcribe

import dev.notune.transcribe.dictation.Segmenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SegmenterTest {
    private val frame = 512
    private fun frames(seconds: Double) = (seconds * 16000 / frame).toInt()

    /** Runs a script of (seconds, probability) and returns the pieces. */
    private fun run(vararg script: Pair<Double, Float>, segmenter: Segmenter = Segmenter(frame)): List<Segmenter.Segment> {
        val out = script.flatMap { (seconds, p) -> List(frames(seconds)) { p } }.mapNotNull(segmenter::add)
        return out + listOfNotNull(segmenter.finish())
    }

    private val Segmenter.Segment.seconds get() = samples / 16000.0

    @Test fun silenceGivesNothing() {
        val segmenter = Segmenter(frame)
        assertTrue(run(60.0 to 0.02f, segmenter = segmenter).isEmpty())
        assertFalse(segmenter.heardSpeech)
    }

    @Test fun shortSpeechIsOnePieceWithPadding() {
        val pieces = run(1.0 to 0f, 2.0 to 0.9f, 1.0 to 0f)
        assertEquals(1, pieces.size)
        assertEquals(2.64, pieces[0].seconds, 0.1)
    }

    @Test fun veryShortWordIsKept() = assertEquals(1, run(0.5 to 0f, 0.13 to 0.8f, 0.5 to 0f).size)

    @Test fun quietSpeechIsKept() = assertEquals(1, run(0.5 to 0f, 3.0 to 0.4f, 0.5 to 0f).size)

    @Test fun speechFromTheFirstToTheLastFrame() {
        val pieces = run(3.0 to 0.9f)
        assertEquals(0, pieces[0].ranges.first().first)
        assertEquals(frames(3.0) * frame - 1L, pieces[0].ranges.last().last)
    }

    @Test fun longPauseIsLeftOut() {
        val pieces = run(2.0 to 0.9f, 30.0 to 0f, 2.0 to 0.9f)
        assertEquals(5.0, pieces.sumOf { it.seconds }, 0.4)
    }

    @Test fun shortPauseStaysWhole() {
        val pieces = run(2.0 to 0.9f, 0.4 to 0f, 2.0 to 0.9f)
        assertEquals(1, pieces.single().ranges.size)
    }

    @Test fun longSpeechEndsAtAPause() {
        val pieces = run(13.0 to 0.9f, 0.8 to 0f, 5.0 to 0.9f)
        assertEquals(2, pieces.size)
        assertEquals(13.32, pieces[0].seconds, 0.1)
    }

    @Test fun endlessSpeechIsCutAtTheWeakestPoint() {
        val pieces = run(22.0 to 0.9f, 0.1 to 0.25f, 20.0 to 0.9f)
        assertEquals(2, pieces.size)
        assertEquals(22.05, pieces[0].seconds, 0.1)
        assertEquals(pieces[0].ranges.last().last + 1, pieces[1].ranges.first().first)
    }

    @Test fun neverLosesOrRepeatsSpeech() {
        repeat(300) { seed ->
            val random = Random(seed)
            val probabilities = ArrayList<Float>()
            while (probabilities.size < frames(200.0)) {
                val speech = random.nextBoolean()
                val length = 1 + random.nextInt(frames(if (random.nextInt(8) == 0) 45.0 else 3.0))
                repeat(length) { probabilities += if (speech) 0.4f + 0.6f * random.nextFloat() else 0.15f * random.nextFloat() }
            }
            val segmenter = Segmenter(frame)
            val covered = IntArray(probabilities.size)
            val pieces = mutableListOf<Segmenter.Segment>()
            fun take(piece: Segmenter.Segment?) {
                pieces += piece ?: return
                assertTrue("longer than the limit", piece.seconds <= 27.1)
                for (range in piece.ranges) for (i in range.first / frame..range.last / frame) covered[i.toInt()]++
            }
            for (p in probabilities) {
                val needed = segmenter.neededFrom
                val piece = segmenter.add(p)
                if (piece != null) assertTrue("dropped too early", piece.ranges.first().first >= needed)
                take(piece)
            }
            take(segmenter.finish())
            probabilities.forEachIndexed { i, p ->
                assertTrue("frame $i is in ${covered[i]} pieces", covered[i] <= 1)
                if (p >= 0.5f) assertEquals("seed $seed: speech frame $i is lost", 1, covered[i])
            }
            val ranges = pieces.flatMap { it.ranges }
            assertEquals(ranges, ranges.sortedBy { it.first })
        }
    }

    @Test fun finishTwiceGivesNothing() {
        val segmenter = Segmenter(frame)
        run(2.0 to 0.9f, segmenter = segmenter)
        assertNull(segmenter.finish())
    }
}
