package dev.notune.transcribe

import android.net.Uri
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.files.FileTranscriber
import dev.notune.transcribe.files.Transcript
import dev.notune.transcribe.files.Transcript.Status
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Audio and video files, from voice messages to hours of talk. */
class FileTest {
    private val files get() = Phone.app.files
    private val folder = File(Phone.context.cacheDir, "test-audio")

    @Before fun reset() {
        Phone.reset()
        Phone.openPage()  // opening the app ends the time limit that an earlier test has used up
        folder.mkdirs()
    }

    @After fun clean() {
        Phone.onMain {
            files.dismiss()
            TestPage.current?.finishAndRemoveTask()
        }
        folder.deleteRecursively()
    }

    private fun asset(name: String) = File(folder, name).also { target ->
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { target.outputStream().use(it::copyTo) }
    }

    private fun transcribe(file: File, seconds: Int = 60): Transcript {
        Phone.onMain { files.start(Uri.fromFile(file)) }
        return runBlocking { withTimeout(seconds * 1000L) { files.transcript.first { it != null && !it.running }!! } }
    }

    /** A long WAV file, written piece by piece. */
    private fun recording(rounds: Int, loudness: (Int) -> Float = { 1f }, pause: (Int) -> Float) = File(folder, "long.wav").also { file ->
        RandomAccessFile(file, "rw").use { out ->
            out.write(ByteArray(44))
            var size = 0
            for (round in 0 until rounds) {
                val volume = loudness(round)
                val speech = if (volume == 1f) Speech.sample else ShortArray(Speech.sample.size) { (Speech.sample[it] * volume).toInt().toShort() }
                val samples = speech + ShortArray((pause(round) * 16_000).toInt())
                val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asShortBuffer().put(samples)
                out.write(bytes.array())
                size += bytes.capacity()
            }
            out.seek(0)
            out.write(
                ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
                    .putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size).array(),
            )
        }
    }

    @Test fun commonFormats() {
        for (name in listOf("speech.m4a", "speech.mp3", "speech.wav", "speech.flac", "speech.amr", "voice-message.opus", "video.mp4")) {
            val result = transcribe(asset(name))
            assertEquals(name, Status.DONE, result.status)
            assertEquals(name, Speech.words, Speech.plain(result.text))
            assertEquals(name, result.name)
            assertEquals(1f, result.progress)
        }
    }

    /** An interview: one person right at the microphone, the other one far away. */
    @Test fun quietVoiceAfterALoudOne() {
        val result = transcribe(recording(6, loudness = { if (it % 2 == 0) 1f else 0.008f }) { 1.5f })
        assertEquals(Status.DONE, result.status)
        assertEquals(List(6) { Speech.words }.joinToString(" "), Speech.plain(result.text))
    }

    @Test fun unusableFiles() {
        assertEquals(Status.NO_SOUND, transcribe(asset("silent-video.mp4")).status)
        assertEquals(Status.UNREADABLE, transcribe(File(folder, "text.mp3").also { it.writeText("no sound at all") }).status)
        assertEquals(Status.UNREADABLE, transcribe(File(folder, "empty.wav").also { it.writeText("") }).status)
        assertEquals(Status.UNREADABLE, transcribe(File(folder, "missing.wav")).status)
        val silent = transcribe(File(folder, "x").let { recording(1) { 0f }.also { file -> RandomAccessFile(file, "rw").use { it.seek(44); it.write(ByteArray(file.length().toInt() - 44)) } } })
        assertEquals(Status.DONE, silent.status)
        assertEquals("", silent.text)
        // And the next one works.
        assertEquals(Status.DONE, transcribe(asset("speech.m4a")).status)
    }

    @Test fun damagedFileKeepsTheTextSoFar() {
        val whole = asset("speech.mp3")
        val cut = File(folder, "cut.mp3").also { it.writeBytes(whole.readBytes().copyOf((whole.length() * 6 / 11).toInt())) }
        assertTrue(Speech.plain(transcribe(cut).text).startsWith("and so my fellow americans"))
    }

    /** Twenty minutes, with a dictation in between that goes first. */
    @Test fun longRecordingWithADictationInBetween() {
        val rounds = 90
        val file = recording(rounds) { if (it % 5 == 4) 6f else 1.2f }
        Phone.onMain { files.start(Uri.fromFile(file)) }
        Phone.waitUntil("some text") { files.transcript.value!!.paragraphs.isNotEmpty() }
        val dictation = Phone.onMain { Phone.app.dictations.start() }
        Thread.sleep(3000)
        dictation.stop()
        val said = runBlocking { withTimeout(20_000) { dictation.await() } } as Finished.Text
        assertEquals(Speech.words, Speech.plain(said.text))
        assertTrue(files.transcript.value!!.running)
        assertTrue(Phone.isForeground("files.FileService"))
        val result = runBlocking { withTimeout(240_000) { files.transcript.first { it != null && !it.running }!! } }
        assertEquals(Status.DONE, result.status)
        assertEquals(List(rounds) { Speech.words }.joinToString(" "), Speech.plain(result.text.replace("\n", " ")))
        assertTrue("paragraphs: ${result.paragraphs.size}", result.paragraphs.size >= rounds / 5)
    }

    @Test fun cancelKeepsTheText() {
        Phone.onMain { files.start(Uri.fromFile(recording(60) { 1f })) }
        Phone.waitUntil("some text") { files.transcript.value!!.paragraphs.isNotEmpty() }
        Phone.onMain { files.cancel() }
        Phone.waitUntil("cancelled", 5) { files.transcript.value!!.status == Status.CANCELLED }
        assertTrue(files.transcript.value!!.text.isNotEmpty())
        Phone.waitUntil("service ended", 3) { !Phone.isForeground("files.FileService") }
        assertEquals(files.transcript.value!!.text, File(Phone.context.noBackupFilesDir, "transcript.txt").readText())
    }

    /** Android 15 allows such work in the background only for some hours a day. */
    @Test fun survivesTheTimeLimitOfAndroid() {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        val limit = "activity_manager media_processing_fgs_timeout_duration"
        Phone.shell("device_config put $limit 4000")
        try {
            Phone.onMain { files.start(Uri.fromFile(recording(12) { 1f })) }
            Phone.waitUntil("a protected service", 3) { Phone.isForeground("files.FileService") }
            Phone.device.pressHome()
            Phone.waitUntil("the limit is reached", 15) { !Phone.isForeground("files.FileService") }
            assertTrue(files.transcript.value!!.running)
            val first = runBlocking { withTimeout(90_000) { files.transcript.first { it != null && !it.running }!! } }
            assertEquals(List(12) { Speech.words }.joinToString(" "), Speech.plain(first.text.replace("\n", " ")))
            // Now Android refuses the next one as a foreground service. It must work all the same.
            assertEquals(Speech.words, Speech.plain(transcribe(asset("speech.m4a")).text))
            Thread.sleep(3000)
        } finally {
            Phone.shell("device_config delete $limit")
        }
    }

    @Test fun anotherFileTakesThePlaceOfTheFirst() {
        Phone.onMain { files.start(Uri.fromFile(recording(60) { 1f })) }
        Phone.waitUntil("some text") { files.transcript.value!!.paragraphs.isNotEmpty() }
        val states = java.util.concurrent.CopyOnWriteArrayList<Status>()
        val short = asset("speech.m4a")
        val watching = Phone.app.scope.launch(Dispatchers.Unconfined) { files.transcript.filterNotNull().collect { if (it.name == short.name) states += it.status } }
        val result = transcribe(short)
        assertEquals(Speech.words, Speech.plain(result.text))
        Thread.sleep(500)
        watching.cancel()
        assertEquals(listOf(Status.PREPARING, Status.RUNNING, Status.DONE), states.distinct())
        assertEquals(Speech.words, Speech.plain(File(Phone.context.noBackupFilesDir, "transcript.txt").readText()))
    }

    @Test fun discardedTextIsGone() {
        repeat(5) { round ->
            Phone.onMain { files.start(Uri.fromFile(recording(10) { 1f })) }
            Phone.waitUntil("some text") { files.transcript.value!!.paragraphs.isNotEmpty() }
            Thread.sleep(round * 130L)
            Phone.onMain { files.dismiss() }
            Thread.sleep(400)
            assertEquals(null, files.transcript.value)
            assertFalse(File(Phone.context.noBackupFilesDir, "transcript.txt").exists())
        }
        assertEquals("nothing after a restart", null, FileTranscriber(Phone.context, Phone.app.engine, Phone.app.scope).transcript.value)
    }

    @Test fun cancelAtTheVeryBeginning() {
        val file = asset("speech.m4a")
        repeat(10) {
            Phone.onMain {
                files.start(Uri.fromFile(file))
                files.cancel()
            }
            Phone.waitUntil("cancelled", 3) { files.transcript.value!!.status == Status.CANCELLED }
        }
    }
}
