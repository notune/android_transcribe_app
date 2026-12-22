package dev.notune.transcribe.files

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import dev.notune.transcribe.audio.Microphone
import dev.notune.transcribe.audio.Resampler
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class NoSoundException : IOException("The file has no audio track")

/** Reads the sound of an audio or video file as 16 kHz mono, piece by piece. */
class AudioDecoder(setSource: (MediaExtractor) -> Unit) : Closeable {
    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null
    private var format: MediaFormat
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var finished = false
    private var resampler: Resampler? = null
    private var resamplerRate = 0

    /** Zero when the file does not tell. */
    val durationMicros: Long

    var positionMicros = 0L
        private set

    init {
        try {
            setSource(extractor)
            val track = (0 until extractor.trackCount).firstOrNull { mime(extractor.getTrackFormat(it)).startsWith("audio/") }
                ?: throw NoSoundException()
            extractor.selectTrack(track)
            format = extractor.getTrackFormat(track)
            durationMicros = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0
            if (mime(format) != MediaFormat.MIMETYPE_AUDIO_RAW) {
                val codec = MediaCodec.createDecoderByType(mime(format)).also { this.codec = it }
                codec.configure(format, null, null, 0)
                codec.start()
            }
        } catch (e: Exception) {
            close()
            throw e as? IOException ?: IOException("This file cannot be decoded", e)
        }
    }

    private fun mime(format: MediaFormat) = format.getString(MediaFormat.KEY_MIME).orEmpty()

    /** The next piece, or null at the end. A piece may be empty. */
    fun read(): FloatArray? {
        if (finished) return null
        try {
            val codec = codec
            return if (codec == null) readRaw() else decode(codec)
        } catch (e: IllegalStateException) {  // also MediaCodec.CodecException
            throw IOException("Decoding failed", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Decoding failed", e)
        }
    }

    private val rawBuffer by lazy { ByteBuffer.allocateDirect(1 shl 18) }

    private fun readRaw(): FloatArray? {
        rawBuffer.clear()
        val n = extractor.readSampleData(rawBuffer, 0)
        if (n < 0) return end()
        positionMicros = extractor.sampleTime
        rawBuffer.position(0).limit(n)
        return convert(rawBuffer).also { extractor.advance() }
    }

    private fun decode(codec: MediaCodec): FloatArray? {
        var idle = 0
        while (true) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(0)
                if (index >= 0) {
                    val n = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, n, maxOf(0, extractor.sampleTime), 0)
                        extractor.advance()
                    }
                }
            }
            val index = codec.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                format = codec.outputFormat
            } else if (index >= 0) {
                val buffer = codec.getOutputBuffer(index)!!
                buffer.position(info.offset).limit(info.offset + info.size)
                positionMicros = maxOf(positionMicros, info.presentationTimeUs)
                val out = convert(buffer)
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return out + (end() ?: FloatArray(0))
                return out
            } else if (++idle > 1000) {
                throw IOException("The decoder does not answer")
            }
        }
    }

    private fun end(): FloatArray? {
        finished = true
        return resampler?.flush()
    }

    private fun convert(buffer: ByteBuffer): FloatArray {
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
        val mono = toMono(buffer, channels, encoding)
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (resampler == null || rate != resamplerRate) {
            resampler = Resampler(rate, Microphone.RATE)
            resamplerRate = rate
        }
        return resampler!!.process(mono, mono.size)
    }

    override fun close() {
        codec?.let {
            runCatching { it.stop() }
            it.release()
        }
        codec = null
        extractor.release()
    }

    companion object {
        // Constants of Android 12, spelled out for older versions.
        private const val PCM_24 = 21
        private const val PCM_32 = 22

        internal fun toMono(source: ByteBuffer, channels: Int, encoding: Int): FloatArray {
            val buffer = source.slice().order(ByteOrder.LITTLE_ENDIAN)
            val width = when (encoding) {
                AudioFormat.ENCODING_PCM_8BIT -> 1
                PCM_24 -> 3
                PCM_32, AudioFormat.ENCODING_PCM_FLOAT -> 4
                else -> 2
            }
            val frames = buffer.remaining() / (width * channels)
            return FloatArray(frames) { frame ->
                var sum = 0f
                for (channel in 0 until channels) {
                    val at = (frame * channels + channel) * width
                    sum += when (encoding) {
                        AudioFormat.ENCODING_PCM_8BIT -> ((buffer.get(at).toInt() and 0xFF) - 128) / 128f
                        PCM_24 -> ((buffer.get(at).toInt() and 0xFF) or ((buffer.get(at + 1).toInt() and 0xFF) shl 8) or (buffer.get(at + 2).toInt() shl 16)) / 8388608f
                        PCM_32 -> buffer.getInt(at) / 2147483648f
                        AudioFormat.ENCODING_PCM_FLOAT -> buffer.getFloat(at)
                        else -> buffer.getShort(at) / 32768f
                    }
                }
                sum / channels
            }
        }
    }
}
