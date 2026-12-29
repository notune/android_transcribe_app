package dev.notune.transcribe.engine

import dev.notune.transcribe.models.DetectorStore
import java.io.Closeable

/**
 * Tells which of a few languages is spoken. Like the speech model, it is only
 * used on the engine thread.
 */
internal class LanguageDetector private constructor(private var handle: Long) : Closeable {
    /** The position in [languages] of the language heard, or null when the clip does not say. */
    fun detect(pcm: FloatArray, languages: List<String>): Int? {
        // The detector knows "de", not "de-AT".
        val codes = languages.map(LanguageChoice::base).toTypedArray()
        return Native.langidRun(handle, pcm, pcm.size, codes).takeIf { it >= 0 }
    }

    override fun close() {
        if (handle != 0L) Native.langidClose(handle)
        handle = 0
    }

    companion object {
        /** Null when the model is not added or does not load. */
        fun open(store: DetectorStore, threads: Int): LanguageDetector? {
            val file = store.file ?: return null
            val handle = Native.langidOpen(file.path, threads)
            return if (handle == 0L) null else LanguageDetector(handle)
        }
    }
}
