package dev.notune.transcribe.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A source of 16 kHz mono sound. */
fun interface AudioInput {
    /** Starts recording. Throws [IOException] when that is not possible. */
    fun open(): Stream

    interface Stream : Closeable {
        /** Fills [buffer] completely and returns true, or returns false at the end. */
        fun read(buffer: ShortArray): Boolean
    }
}

/** The microphone. [context] may carry the identity of an app that we record for. */
class Microphone(private val context: Context) : AudioInput {
    @SuppressLint("MissingPermission")  // open() reports a missing permission as an IOException
    override fun open(): AudioInput.Stream {
        val format = AudioFormat.Builder()
            .setSampleRate(RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val smallest = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            val record = try {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(smallest, 2 * RATE))  // a second of patience
                    .apply { if (Build.VERSION.SDK_INT >= 31) setContext(context) }
                    .build()
            } catch (_: Exception) {
                continue
            }
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                try {
                    record.startRecording()
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) return RecordStream(record)
                } catch (_: IllegalStateException) {
                    // Try the next source.
                }
            }
            record.release()
        }
        throw IOException("The microphone is not available")
    }

    companion object {
        const val RATE = 16_000
    }
}

internal class RecordStream(private val record: AudioRecord) : AudioInput.Stream {
    override fun read(buffer: ShortArray): Boolean {
        var done = 0
        while (done < buffer.size) {
            val n = record.read(buffer, done, buffer.size - done)
            if (n <= 0) return false
            done += n
        }
        return true
    }

    override fun close() {
        runCatching { record.stop() }
        record.release()
    }
}

/** Sound that another app hands over instead of letting us use the microphone. */
class DescriptorInput(
    private val descriptor: ParcelFileDescriptor,
    private val sampleRate: Int,
    private val channels: Int,
) : AudioInput {
    override fun open(): AudioInput.Stream = object : AudioInput.Stream {
        private val source = ParcelFileDescriptor.AutoCloseInputStream(descriptor)
        private val resampler = Resampler(sampleRate, Microphone.RATE)
        private val bytes = ByteArray(4096 * 2 * channels)
        private var kept = 0
        private val ready = SampleQueue()

        override fun read(buffer: ShortArray): Boolean {
            while (ready.size < buffer.size) {
                val n = source.read(bytes, kept, bytes.size - kept)
                if (n < 0) {
                    if (ready.size == 0) return false
                    ready.add(ShortArray(buffer.size - ready.size), buffer.size - ready.size)
                    break
                }
                val total = kept + n
                val frames = total / (2 * channels)
                val samples = ByteBuffer.wrap(bytes, 0, total).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val mono = FloatArray(frames) { frame ->
                    var sum = 0f
                    for (channel in 0 until channels) sum += samples[frame * channels + channel]
                    sum / channels / 32768f
                }
                kept = total - frames * 2 * channels
                System.arraycopy(bytes, total - kept, bytes, 0, kept)
                val out = resampler.process(mono, frames)
                ready.add(ShortArray(out.size) { (out[it] * 32767f).toInt().coerceIn(-32768, 32767).toShort() }, out.size)
            }
            ready.take(buffer)
            return true
        }

        override fun close() = source.close()
    }
}

/** A first-in, first-out buffer of samples. */
internal class SampleQueue {
    private var data = ShortArray(8192)
    private var start = 0
    var size = 0
        private set

    fun add(samples: ShortArray, count: Int) {
        if (start + size + count > data.size) {
            val target = if (size + count > data.size) ShortArray(maxOf(data.size * 2, size + count)) else data
            System.arraycopy(data, start, target, 0, size)
            data = target
            start = 0
        }
        System.arraycopy(samples, 0, data, start + size, count)
        size += count
    }

    fun take(out: ShortArray) {
        require(out.size <= size)
        System.arraycopy(data, start, out, 0, out.size)
        start += out.size
        size -= out.size
    }
}
