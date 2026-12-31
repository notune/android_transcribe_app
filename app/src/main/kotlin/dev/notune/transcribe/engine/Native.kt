package dev.notune.transcribe.engine

/** The functions of native.cpp. Only [Engine], [Vad], [LanguageDetector] and the model check use them. */
internal object Native {
    const val OK = 0
    const val ABORTED = 13
    const val TRUNCATED = 18
    const val REPETITION = 19

    init {
        System.loadLibrary("offlinevoice")
    }

    external fun initialize(modules: Array<String>, directory: String): String?
    external fun version(): String
    external fun statusText(status: Int): String
    external fun inspect(path: String, status: IntArray): Array<String>?

    external fun open(path: String, threads: Int, status: IntArray): Long
    external fun describe(handle: Long): Array<String>
    external fun close(handle: Long)
    external fun run(
        handle: Long, number: Long, pcm: FloatArray, count: Int,
        language: String?, translateTo: String?, status: IntArray,
    ): ByteArray
    external fun cancel(handle: Long, number: Long)

    external fun streamBegin(handle: Long, number: Long, language: String?): Int
    external fun streamFeed(handle: Long, number: Long, pcm: FloatArray, count: Int): Int
    external fun streamFinish(handle: Long, number: Long): Int
    external fun streamText(handle: Long): ByteArray
    external fun streamClose(handle: Long)

    external fun vadOpen(path: String): Long
    external fun vadFeed(handle: Long, pcm: FloatArray, count: Int): FloatArray?
    external fun vadReset(handle: Long)
    external fun vadClose(handle: Long)

    external fun langidOpen(path: String, threads: Int): Long
    /** The position in [allowed] of the most likely language, or -1 when the clip is too short to tell. */
    external fun langidRun(handle: Long, pcm: FloatArray, count: Int, allowed: Array<String>): Int
    external fun langidClose(handle: Long)
}
