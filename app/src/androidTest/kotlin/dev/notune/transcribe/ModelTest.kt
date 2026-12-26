package dev.notune.transcribe

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.models.ModelImport.Problem
import dev.notune.transcribe.models.ModelImport.State
import dev.notune.transcribe.models.ModelStore
import dev.notune.transcribe.models.SpeedTest
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Importing, choosing and losing models. Needs whisper-tiny-Q8_0.gguf in /data/local/tmp, and the recommended Nemotron for live text. */
class ModelTest {
    private val app get() = Phone.app
    private val folder = File(Phone.context.cacheDir, "models-to-import")
    private val good = File("/data/local/tmp/whisper-tiny-Q8_0.gguf")
    private val live = File("/data/local/tmp/nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf")

    @Before fun clean() {
        Phone.reset()
        folder.mkdirs()
        remove()
    }

    @After fun remove() {
        app.modelImport.dismiss()
        app.engine.dismissProblem()
        for (model in app.models.models.value) if (model.id.startsWith("test-")) app.models.delete(model)
        app.models.included?.let { app.models.select(it.id) }
        folder.listFiles()?.forEach(File::delete)
    }

    private fun file(name: String, write: (File) -> Unit) = File(folder, name).also(write)

    private fun import(file: File): State {
        app.modelImport.dismiss()
        app.modelImport.start(Uri.fromFile(file))
        return runBlocking { withTimeout(60_000) { app.modelImport.state.first { it is State.Done || it is State.Failed || it is State.AskToReplace } } }
    }

    private fun transcribe() = runBlocking {
        app.engine.transcribe(FloatArray(Speech.sample.size) { Speech.sample[it] / 32768f }, Engine.Priority.DICTATION)
    }

    @Test fun unsuitableFilesAreRejected() {
        val before = app.models.models.value
        val head = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 3, 0, 0, 0)
        assertEquals(State.Failed(Problem.NOT_A_MODEL), import(file("test-text.gguf") { it.writeText("no model") }))
        assertEquals(State.Failed(Problem.NOT_A_MODEL), import(file("test-empty.gguf") { it.writeText("") }))
        assertEquals(State.Failed(Problem.CANNOT_READ), import(File(folder, "test-missing.gguf")))
        assertEquals(State.Failed(Problem.INCOMPLETE), import(file("test-broken.gguf") { it.writeBytes(head + ByteArray(5000) { i -> (i * 7).toByte() }) }))
        assertEquals(
            State.Failed(Problem.NO_SPEECH_MODEL),
            import(file("test-vad.gguf") { target -> Phone.context.assets.open("vad.gguf").use { target.outputStream().use(it::copyTo) } }),
        )
        assertEquals(before, app.models.models.value)
        assertNoLeftovers()
    }

    private fun assertNoLeftovers() =
        assertEquals(emptyList<String>(), File(Phone.context.noBackupFilesDir, "models").list().orEmpty().filter { it.endsWith(".part") })

    @Test fun goodModelIsUsedAndABrokenOneNeverReplacesIt() {
        assumeTrue("push whisper-tiny-Q8_0.gguf to /data/local/tmp", good.canRead())
        assertTrue(import(file("test-tiny.gguf") { good.copyTo(it) }) is State.Done)
        assertEquals("test-tiny.gguf", app.models.selected()?.id)
        assertEquals(Speech.words, Speech.plain(transcribe()))

        // The same name again: the app asks, and a cut-off file changes nothing.
        val cut = file("test-tiny (1).gguf") { target -> target.writeBytes(good.inputStream().use { it.readNBytesCompat(20_000_000) }) }
        assertTrue(import(cut) is State.AskToReplace)
        app.modelImport.replace()
        val result = runBlocking { withTimeout(60_000) { app.modelImport.state.first { it is State.Done || it is State.Failed } } }
        assertEquals(State.Failed(Problem.INCOMPLETE), result)
        assertEquals(good.length(), app.models.selected()?.file?.length())
        assertEquals(Speech.words, Speech.plain(transcribe()))
        assertNoLeftovers()
        assertNull(app.engine.problem.value)
    }

    /** As a file manager or a browser does it. */
    @Test fun fileOpenedWithTheAppIsImported() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        assumeTrue("push whisper-tiny-Q8_0.gguf to /data/local/tmp", good.canRead())
        val downloads = Phone.context.contentResolver
        fun download(name: String, write: (OutputStream) -> Unit): Uri {
            val about = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            }
            return downloads.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, about)!!.also { downloads.openOutputStream(it)!!.use(write) }
        }
        fun open(file: Uri) = Phone.context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(file, "application/octet-stream").setPackage(Phone.context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
        val model = download("test-opened.gguf") { out -> good.inputStream().use { it.copyTo(out) } }
        val other = download("test-photo.bin") { it.write(ByteArray(100)) }
        try {
            open(model)
            Phone.find(Phone.text(R.string.import_done).substringAfter("%1\$s "), 60)
            assertEquals("test-opened.gguf", app.models.selected()?.id)
            open(other)
            Phone.find(R.string.import_not_a_model)
            assertEquals("test-opened.gguf", app.models.selected()?.id)
        } finally {
            downloads.delete(model, null, null)
            downloads.delete(other, null, null)
            Phone.device.pressHome()
        }
    }

    /** An import ends long after its file was picked, while the app is open all the time. */
    @Test fun startPageNoticesTheFirstModelAndTheLoss() {
        assumeTrue("the F-Droid edition without any model", app.models.models.value.isEmpty())
        assumeTrue("push whisper-tiny-Q8_0.gguf to /data/local/tmp", good.canRead())
        Phone.context.startActivity(
            Intent().setClassName(Phone.context, "dev.notune.transcribe.ui.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        Phone.find(R.string.step_model)
        Phone.find(R.string.add_model).click()
        Phone.find(R.string.first_model_title)
        assertTrue(import(file("test-tiny.gguf") { good.copyTo(it) }) is State.Done)
        Phone.device.pressBack()
        Phone.waitUntil("the start page without a request for a model") { Phone.isShown(Phone.text(R.string.app_name)) && !Phone.isShown(Phone.text(R.string.step_model)) }
        Phone.onMain { app.models.delete(app.models.selected()!!) }
        Phone.find(R.string.step_model)
        Phone.device.pressHome()
    }

    @Test fun modelThatNoLongerLoadsIsReplacedByTheIncludedOne() {
        assumeTrue(app.models.included != null)
        val broken = File(File(Phone.context.noBackupFilesDir, "models"), "test-damaged.gguf").also { it.writeText("GGUF damaged") }
        val store = ModelStore(Phone.context)
        assertTrue(store.models.value.any { it.id == broken.name })
        // The app learns about it as it would after a restart.
        app.models.javaClass.getDeclaredMethod("refresh").apply { isAccessible = true }.invoke(app.models)
        app.models.select(broken.name)
        assertEquals(Speech.words, Speech.plain(transcribe()))
        assertNotNull(app.engine.problem.value)
        assertEquals(ModelStore.INCLUDED_ID, app.models.selected()?.id)
    }

    @Test fun modelThatEndsTheAppTwiceIsAvoided() {
        assumeTrue(app.models.included != null)
        assumeTrue("push whisper-tiny-Q8_0.gguf to /data/local/tmp", good.canRead())
        assertTrue(import(file("test-deadly.gguf") { good.copyTo(it) }) is State.Done)
        val notes = Phone.context.getSharedPreferences("models", 0)
        // What is on disk when the app dies in the middle of loading.
        fun dieWhileLoading() = notes.edit().putString("loading", "test-deadly.gguf").commit()
        dieWhileLoading()
        assertNull("once can be bad luck", ModelStore(Phone.context).takeDeadlyModel())
        dieWhileLoading()
        val next = ModelStore(Phone.context)
        assertEquals("test-deadly.gguf", next.takeDeadlyModel()?.id)
        assertEquals(ModelStore.INCLUDED_ID, next.selected()?.id)
        assertNull(ModelStore(Phone.context).takeDeadlyModel())
    }

    /** People in videos do not pause after every sentence. */
    @Test fun liveTextGoesOnAfterTheEndOfASentence() {
        assumeTrue("push ${live.name} to /data/local/tmp", live.canRead())
        val model = live.copyTo(File(File(Phone.context.noBackupFilesDir, "models"), "test-live.gguf"), overwrite = true)
        app.models.javaClass.getDeclaredMethod("refresh").apply { isAccessible = true }.invoke(app.models)
        app.models.select(model.name)
        // Repeated often enough that the model ends sentences in the middle.
        val sound = FloatArray(6 * Speech.sample.size) { Speech.sample[it % Speech.sample.size] / 32768f }
        val chunk = 5120
        runBlocking {
            val stream = app.engine.openStream()!!
            var shown = ""
            for (at in 0..sound.size - chunk step chunk) {
                val now = stream.feed(sound.copyOfRange(at, at + chunk))
                assertTrue("\"$shown\" became \"$now\"", now.startsWith(shown))
                shown = now
            }
            val all = stream.finish()
            app.engine.closeStream()
            assertTrue("no sentence ends within: $all", ". " in all)
            // Only the last second may still be missing.
            assertTrue("\"$shown\" is behind \"$all\"", all.startsWith(shown) && all.length - shown.length < 40)
        }
    }

    @Test fun modelInfoIsKnown() = runBlocking {
        assumeTrue(app.models.included != null)
        val info = app.models.info(app.models.included!!)!!
        assertEquals(25, info.languages.size)
        assertTrue(info.recognizesSpeech && info.detectsLanguage && !info.translates)
    }

    @Test fun speedTest() {
        app.speedTest.start()
        val result = runBlocking { withTimeout(60_000) { app.speedTest.state.first { it !is SpeedTest.State.Running } } } as SpeedTest.State.Done
        assertEquals(11f, result.audioSeconds, 0.1f)
        assertEquals(Speech.words, Speech.plain(result.text))
        println("speed: ${result.seconds}")
        app.speedTest.reset()
    }

    private fun java.io.InputStream.readNBytesCompat(count: Int): ByteArray {
        val out = ByteArray(count)
        var at = 0
        while (at < count) at += read(out, at, count - at).also { check(it > 0) }
        return out
    }

}
