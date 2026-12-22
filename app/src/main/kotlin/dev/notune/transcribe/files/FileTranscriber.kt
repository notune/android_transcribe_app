package dev.notune.transcribe.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.core.content.edit
import dev.notune.transcribe.dictation.Recording
import dev.notune.transcribe.dictation.Segmenter
import dev.notune.transcribe.dictation.toFloats
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.EngineException
import dev.notune.transcribe.engine.TextJoiner
import dev.notune.transcribe.engine.Vad
import dev.notune.transcribe.writeSafely
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/** The text of a recording, finished or on its way. */
data class Transcript(
    val name: String,
    val paragraphs: List<String> = emptyList(),
    val status: Status = Status.RUNNING,
    /** From 0 to 1, or negative when the length is unknown. */
    val progress: Float = 0f,
) {
    enum class Status { PREPARING, RUNNING, DONE, CANCELLED, INTERRUPTED, NO_SOUND, UNREADABLE, NO_MODEL, FAILED }

    val running get() = status == Status.PREPARING || status == Status.RUNNING
    val text get() = paragraphs.joinToString("\n\n")
}

/**
 * Turns audio files into text, one at a time. The text is stored as it grows,
 * so not even a restart in the third hour loses the first two.
 */
class FileTranscriber(private val context: Context, private val engine: Engine, private val scope: CoroutineScope) {
    private val file = File(context.noBackupFilesDir, "transcript.txt")
    private val prefs = context.getSharedPreferences("transcript", Context.MODE_PRIVATE)
    private val _transcript = MutableStateFlow(restore())
    val transcript: StateFlow<Transcript?> = _transcript
    private var job: Job? = null

    /** The number of the current run. What an older one still wants to say no longer counts. */
    private var current = 0

    /** The app has the right to read [source] only for now, so it is opened at once. */
    fun start(source: Uri) {
        val before = job
        val name = nameOf(source)
        val opened = runCatching { context.contentResolver.openAssetFileDescriptor(source, "r") }
            .onFailure { Log.e(TAG, "opening: ${it.message}") }.getOrNull()
        val run = synchronized(this) {
            file.delete()
            publish(Transcript(name, status = Transcript.Status.PREPARING, progress = -1f))
            ++current
        }
        FileService.start(context)
        val started = scope.launch(Dispatchers.IO) {
            before?.cancelAndJoin()
            val copy = File(context.cacheDir, "shared-audio")
            val result = try {
                if (opened == null) throw IOException("The file does not open")
                opened.use {
                    val seekable = runCatching { Os.lseek(it.fileDescriptor, 0, OsConstants.SEEK_CUR) }.isSuccess
                    val decoder = if (seekable) {
                        AudioDecoder { extractor ->
                            if (it.declaredLength < 0) extractor.setDataSource(it.fileDescriptor)
                            else extractor.setDataSource(it.fileDescriptor, it.startOffset, it.declaredLength)
                        }
                    } else {
                        // Some apps hand over a stream. Decoding needs to jump around in it.
                        it.createInputStream().use { input -> copy.outputStream().use(input::copyTo) }
                        AudioDecoder { extractor -> extractor.setDataSource(copy.path) }
                    }
                    decoder.use { transcribe(run, it) }
                }
                Transcript.Status.DONE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "transcribing a file", e)
                when {
                    e is NoSoundException -> Transcript.Status.NO_SOUND
                    e is IOException -> Transcript.Status.UNREADABLE
                    (e as? EngineException)?.reason == EngineException.Reason.NO_MODEL -> Transcript.Status.NO_MODEL
                    else -> Transcript.Status.FAILED
                }
            } finally {
                copy.delete()
            }
            finish(run, result)
        }
        job = started
        // Also reached when it is cancelled before it has begun.
        started.invokeOnCompletion { cause ->
            if (cause != null) finish(run, if (cause is CancellationException) Transcript.Status.CANCELLED else Transcript.Status.FAILED)
            runCatching { opened?.close() }.onFailure { Log.w(TAG, "closing: ${it.message}") }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    /** Forget the text. The user has it, or does not want it. */
    fun dismiss() {
        job?.cancel()
        synchronized(this) {
            current++
            file.delete()
            prefs.edit(commit = true) { clear() }  // gone for good, even if the app ends right now
            _transcript.value = null
        }
    }

    private class Piece(val audio: ShortArray, val newParagraph: Boolean, val progress: Float)

    private suspend fun transcribe(run: Int, decoder: AudioDecoder) = coroutineScope {
        val pieces = Channel<Piece>(2)  // enough to keep the engine busy, little enough to stay small
        launch {
            try {
                split(run, decoder, pieces)
                pieces.close()
            } catch (e: IOException) {
                // What was decoded so far still gets its text.
                pieces.close(e)
            }
        }
        for (piece in pieces) {
            val text = engine.transcribe(piece.audio.toFloats(), Engine.Priority.FILE)
            append(run, text, piece.newParagraph, piece.progress)
        }
    }

    private suspend fun split(run: Int, decoder: AudioDecoder, pieces: Channel<Piece>) {
        val recording = Recording()
        val segmenter = Segmenter(Vad.FRAME)
        var frame = FloatArray(Vad.FRAME)
        var filled = 0
        var lastEnd = 0L

        suspend fun send(segment: Segmenter.Segment) {
            val pause = segment.ranges.first().first - lastEnd
            lastEnd = segment.ranges.last().last + 1
            val progress = if (decoder.durationMicros > 0) (lastEnd * 62.5f / decoder.durationMicros).coerceIn(0f, 1f) else -1f
            pieces.send(Piece(recording.copy(segment.ranges), pause > PARAGRAPH_PAUSE, progress))
        }

        Vad(context).use { vad ->
            suspend fun push() {
                recording.add(ShortArray(Vad.FRAME) { (frame[it] * 32767f).toInt().coerceIn(-32768, 32767).toShort() })
                segmenter.add(vad.probability(frame))?.let { send(it) }
                recording.dropBefore(segmenter.neededFrom)
                frame = FloatArray(Vad.FRAME)
                filled = 0
            }
            while (true) {
                coroutineContext.ensureActive()
                val samples = decoder.read() ?: break
                update(run) { if (it.status == Transcript.Status.PREPARING) it.copy(status = Transcript.Status.RUNNING, progress = 0f) else it }
                var at = 0
                while (at < samples.size) {
                    val n = minOf(samples.size - at, Vad.FRAME - filled)
                    samples.copyInto(frame, filled, at, at + n)
                    at += n
                    filled += n
                    if (filled == Vad.FRAME) push()
                }
            }
            if (filled > 0) push()
            segmenter.finish()?.let { send(it) }
        }
    }

    private fun append(run: Int, text: String, newParagraph: Boolean, progress: Float) = update(run) { now ->
        val last = now.paragraphs.lastOrNull()
        val paragraphs = when {
            text.isEmpty() -> now.paragraphs
            last == null || newParagraph || (last.length > PARAGRAPH_LENGTH && last.last() in ".!?。！？…") -> now.paragraphs + text
            else -> now.paragraphs.dropLast(1) + TextJoiner.join(listOf(last, text))
        }
        if (paragraphs !== now.paragraphs) {
            val joint = if (paragraphs.size > now.paragraphs.size) (if (last == null) "" else "\n\n") + text
            else paragraphs.last().substring(last!!.length)
            runCatching { file.writeSafely(append = true) { it.write(joint.toByteArray()) } }.onFailure { Log.e(TAG, "storing the text: ${it.message}") }
        }
        now.copy(paragraphs = paragraphs, progress = progress)
    }

    private fun finish(run: Int, status: Transcript.Status) = update(run) {
        if (it.running) it.copy(status = status, progress = if (status == Transcript.Status.DONE) 1f else it.progress) else it
    }

    /** Changes the transcript, unless another file has taken its place or the user has discarded it. */
    @Synchronized
    private fun update(run: Int, change: (Transcript) -> Transcript) {
        val now = _transcript.value
        if (run == current && now != null) publish(change(now))
    }

    private fun publish(transcript: Transcript) {
        if (transcript.status != _transcript.value?.status || transcript.name != _transcript.value?.name) {
            prefs.edit { putString("name", transcript.name).putString("status", transcript.status.name) }
        }
        _transcript.value = transcript
    }

    private fun restore(): Transcript? {
        val name = prefs.getString("name", null) ?: return null
        val status = Transcript.Status.entries.firstOrNull { it.name == prefs.getString("status", null) } ?: return null
        val text = runCatching { file.readText() }.getOrDefault("")
        val ended = if (status == Transcript.Status.PREPARING || status == Transcript.Status.RUNNING) Transcript.Status.INTERRUPTED else status
        return Transcript(name, text.split("\n\n").filter { it.isNotEmpty() }, ended, if (ended == Transcript.Status.DONE) 1f else -1f)
    }

    private fun nameOf(source: Uri): String = runCatching {
        context.contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: source.lastPathSegment ?: ""

    companion object {
        private const val TAG = "OfflineVoice"
        private const val PARAGRAPH_PAUSE = 2L * 16_000
        private const val PARAGRAPH_LENGTH = 600
    }
}
