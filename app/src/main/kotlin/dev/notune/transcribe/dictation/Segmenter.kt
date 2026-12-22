package dev.notune.transcribe.dictation

/**
 * Cuts a recording into pieces that a speech model handles well.
 *
 * - Pieces end in pauses, never inside a word if there is any alternative.
 * - Long silence is left out, because models invent words for it.
 * - Every bit of speech is in exactly one piece, so nothing is lost or doubled.
 *
 * Works on frames of [frame] samples as they arrive.
 */
class Segmenter(private val frame: Int, private val limits: Limits = Limits()) {
    /** All times in seconds. */
    data class Limits(
        /** Silence kept around speech. Quiet word beginnings and endings live here. */
        val padding: Float = 0.32f,
        /** Speech at least this long may end at the next ordinary pause. */
        val comfortable: Float = 12f,
        /** Speech at least this long may end at a long pause. */
        val minimum: Float = 4f,
        val longPause: Float = 1.6f,
        /** No piece is longer than this, even without a pause. */
        val maximum: Float = 27f,
    )

    /** Ranges of samples that belong together; what lies between them is silence. */
    data class Segment(val ranges: List<LongRange>) {
        val samples: Long get() = ranges.sumOf { it.last - it.first + 1 }
    }

    private val rate = 16_000f / frame
    private val padding = frames(limits.padding)
    private val comfortable = frames(limits.comfortable)
    private val minimum = frames(limits.minimum)
    private val longPause = frames(limits.longPause)
    private val maximum = frames(limits.maximum)

    // Everything is counted in frames; an end is exclusive.
    private var now = 0L
    private val done = mutableListOf<LongArray>()  // finished ranges of the current piece
    private var start = -1L  // of the range that is being spoken, or -1
    private var free = 0L  // frames before this one are already used
    private var lastSpeech = -1L
    private var speaking = false
    private var strongFrames = 0
    private val recent = FloatArray(maximum + 1)  // probabilities, as a ring

    /** Frames since the last speech, or since the start when there was none. */
    val silentFrames: Long get() = if (lastSpeech < 0) now else now - 1 - lastSpeech

    var heardSpeech = false
        private set

    /** Samples before this one are no longer needed. */
    val neededFrom: Long
        get() = (done.firstOrNull()?.get(0) ?: if (start >= 0) start else maxOf(free, now - padding)) * frame

    /** Adds a frame and returns the piece that it completes, if any. */
    fun add(probability: Float): Segment? {
        val index = now++
        recent[(index % recent.size).toInt()] = probability
        speaking = if (speaking) probability >= STAY else probability >= ENTER
        if (speaking) {
            lastSpeech = index
            if (start < 0) start = maxOf(free, index - padding)
            if (probability >= STRONG && ++strongFrames >= 3) heardSpeech = true
        }

        if (start >= 0 && silentFrames >= 2L * padding) endRange(lastSpeech + 1 + padding)
        val length = done.sumOf { it[1] - it[0] }
        if (start < 0) {
            val pauseAllowsEnd = length >= comfortable || (length >= minimum && silentFrames >= longPause)
            return if (pauseAllowsEnd) take() else null
        }
        return if (length + (now - start) >= maximum) cut() else null
    }

    /** The recording is over: returns the rest. */
    fun finish(): Segment? {
        if (start >= 0) endRange(minOf(now, lastSpeech + 1 + padding))
        return take()
    }

    private fun endRange(end: Long) {
        done += longArrayOf(start, end)
        free = end
        start = -1
    }

    private fun take(): Segment? {
        val ranges = done.map { it[0] * frame until it[1] * frame }
        val spoken = strongFrames > 0 || done.sumOf { it[1] - it[0] } > 4L * padding
        done.clear()
        strongFrames = 0
        return if (ranges.isEmpty() || !spoken) null else Segment(ranges)
    }

    /** No pause for a long time: cut where speech is least likely. */
    private fun cut(): Segment? {
        // Look back a third of the piece at most, but never before the current range.
        val from = maxOf(start + padding, now - maximum / 3)
        var best = now - 1
        var least = Float.MAX_VALUE
        for (i in from until now - 1) {
            val value = probabilityAt(i - 1) + 2 * probabilityAt(i) + probabilityAt(i + 1)
            // Later is better when equal: it leaves less for the next piece.
            if (value <= least) {
                least = value
                best = i
            }
        }
        val rest = best
        endRange(rest)
        start = rest
        return take()
    }

    private fun probabilityAt(index: Long): Float = recent[(index.coerceIn(0, now - 1) % recent.size).toInt()]

    private fun frames(seconds: Float) = (seconds * rate).toInt().coerceAtLeast(1)

    companion object {
        // Low on purpose. Taking noise for speech costs a little time;
        // taking speech for noise loses words.
        const val ENTER = 0.35f
        const val STAY = 0.2f
        const val STRONG = 0.5f
    }
}
