package dev.notune.transcribe

import dev.notune.transcribe.audio.AudioInput
import dev.notune.transcribe.files.AudioDecoder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** A microphone that hears what the test wants. After the script there is faint noise, as in a quiet room. */
class Speech(private val script: ShortArray, private val speed: Float = 4f) : AudioInput {
    override fun open(): AudioInput.Stream {
        running.incrementAndGet()
        return object : AudioInput.Stream {
            private var at = 0
            private val start = System.nanoTime()
            private val random = Random(1)

            override fun read(buffer: ShortArray): Boolean {
                // Never faster than the script says; after it in real time, so the end is soon found.
                val due = start + ((at + buffer.size) / 16f / speed * 1_000_000).toLong()
                val wait = (due - System.nanoTime()) / 1_000_000
                if (wait > 0) Thread.sleep(wait)
                for (i in buffer.indices) buffer[i] = script.getOrElse(at + i) { 0 }.let { if (it.toInt() == 0) random.nextInt(-6, 7).toShort() else it }
                at += buffer.size
                return true
            }

            override fun close() {
                running.decrementAndGet()
            }
        }
    }

    companion object {
        /** How many microphones are open. */
        val running = AtomicInteger()

        /** "Ask not what your country can do for you", 11 seconds. */
        val sample: ShortArray by lazy {
            Phone.context.assets.openFd("speech.ogg").use { file ->
                AudioDecoder { it.setDataSource(file.fileDescriptor, file.startOffset, file.length) }.use { decoder ->
                    generateSequence { decoder.read() }.flatMap { part -> part.asSequence().map { (it * 32767).toInt().toShort() } }.toList().toShortArray()
                }
            }
        }

        fun silence(seconds: Float) = ShortArray((seconds * 16_000).toInt())
        fun noise(seconds: Float) = Random(7).let { random -> ShortArray((seconds * 16_000).toInt()) { random.nextInt(-300, 301).toShort() } }

        val words = "and so my fellow americans ask not what your country can do for you ask what you can do for your country"

        fun plain(text: String?) = text.orEmpty().lowercase().replace(Regex("[^\\p{L}\\p{N} \n]"), "").replace(Regex(" +"), " ").trim()
    }
}
