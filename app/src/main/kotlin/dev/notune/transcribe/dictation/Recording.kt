package dev.notune.transcribe.dictation

/** Samples of a running recording, in memory only. Old parts can be dropped. */
internal class Recording {
    private val chunks = ArrayDeque<ShortArray>()
    private var first = 0L  // sample number at the start of the first chunk
    var end = 0L
        private set

    @Synchronized
    fun add(samples: ShortArray) {
        chunks += samples
        end += samples.size
    }

    @Synchronized
    fun dropBefore(sample: Long) {
        while (chunks.isNotEmpty() && first + chunks.first().size <= sample) first += chunks.removeFirst().size
    }

    /** The samples of all [ranges], one after the other. */
    @Synchronized
    fun copy(ranges: List<LongRange>): ShortArray {
        val out = ShortArray(ranges.sumOf { it.last - it.first + 1 }.toInt())
        var written = 0
        for (range in ranges) {
            var chunkStart = first
            for (chunk in chunks) {
                val from = maxOf(range.first, chunkStart)
                val to = minOf(range.last + 1, chunkStart + chunk.size)
                if (from < to) {
                    chunk.copyInto(out, written, (from - chunkStart).toInt(), (to - chunkStart).toInt())
                    written += (to - from).toInt()
                }
                chunkStart += chunk.size
                if (chunkStart > range.last) break
            }
        }
        return out
    }
}

/** The format of the engine: samples from -1 to 1. */
internal fun ShortArray.toFloats(): FloatArray = FloatArray(size) { this[it] / 32768f }
