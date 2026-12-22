package dev.notune.transcribe.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Changes the sample rate of a stream with a windowed sinc filter, which keeps
 * frequencies the target cannot represent from folding back into the speech.
 */
class Resampler(private val from: Int, private val to: Int) {
    private val cutoff = min(1.0, to.toDouble() / from)
    private val reach = ceil(ZERO_CROSSINGS / cutoff).toInt()

    // Filter weights for PHASES positions between two input samples.
    private val weights: Array<FloatArray> = if (from == to) emptyArray() else Array(PHASES) { phase ->
        val row = DoubleArray(2 * reach) { i ->
            val x = i - reach + 1 - phase.toDouble() / PHASES
            val t = x * cutoff
            val sinc = if (t == 0.0) 1.0 else sin(PI * t) / (PI * t)
            val u = x / reach
            if (u <= -1 || u >= 1) 0.0 else sinc * (0.42 + 0.5 * cos(PI * u) + 0.08 * cos(2 * PI * u))
        }
        val sum = row.sum()
        FloatArray(row.size) { (row[it] / sum).toFloat() }
    }

    private var history = FloatArray(reach)  // input not used up yet, after `reach` zeros
    private var position = reach.toLong() * to  // of the next output in the history, in 1/to of an input sample

    /** Takes [count] samples and returns the output that is ready. */
    fun process(input: FloatArray, count: Int): FloatArray {
        if (from == to) return input.copyOf(count)
        val data = FloatArray(history.size + count)
        history.copyInto(data)
        input.copyInto(data, history.size, 0, count)

        val out = FloatArray((count.toLong() * to / from + 2).toInt() + reach)
        var n = 0
        while (true) {
            val whole = floor(position.toDouble() / to).toInt()
            if (whole + reach >= data.size) break
            val phase = ((position - whole.toLong() * to) * PHASES / to).toInt()
            val row = weights[phase]
            var sum = 0f
            val first = whole - reach + 1
            for (i in row.indices) sum += row[i] * data[first + i]
            out[n++] = sum
            position += from
        }
        val drop = ((position / to).toInt() - reach).coerceIn(0, data.size)
        history = data.copyOfRange(drop, data.size)
        position -= drop.toLong() * to
        return out.copyOf(n)
    }

    /** The last samples, still inside the filter when the input ends. */
    fun flush(): FloatArray = if (from == to) FloatArray(0) else process(FloatArray(reach), reach)

    private companion object {
        const val ZERO_CROSSINGS = 12
        const val PHASES = 256
    }
}
