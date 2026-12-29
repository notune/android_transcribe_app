package dev.notune.transcribe

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import dev.notune.transcribe.settings.Settings
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** What users of the versions before 1.0 keep. */
class UpgradeTest {
    private val app get() = Phone.app
    private val old = File(Phone.context.filesDir, "old")
    private val good = File("/data/local/tmp/whisper-tiny-Q8_0.gguf")

    @Before fun clean() {
        Phone.reset()
        old.mkdirs()
    }

    @After fun remove() {
        Phone.reset()
        old.deleteRecursively()
        app.settings.subtitleLines.value = 2
        app.settings.theme.value = Settings.Theme.SYSTEM
        for (model in app.models.models.value) if (model.id.startsWith("test-")) app.models.delete(model)
        app.models.included?.let { app.models.select(it.id) }
    }

    private fun put(name: String, text: String = "") = File(old, name).also { it.parentFile!!.mkdirs() }.writeText(text)
    private fun upgrade() = Phone.onMain { Upgrade(app, old).run() }

    @Test fun modelsAndSettingsAreKept() {
        assumeTrue("push whisper-tiny-Q8_0.gguf to /data/local/tmp", good.canRead())
        put("models/test-other.gguf", "GGUF")
        good.copyTo(File(old, "models/test-tiny.Q8.gguf"))
        put("models/test-half.gguf.part", "GGUF")
        put("active_model", "test-tiny.Q8.gguf")
        put("model_language", "en-US")
        for (name in listOf("auto_record", "auto_stop", "select_transcription", "stop_on_hide", "subtitle_overlay_y")) put(name)
        put("subtitle_lines", "0")
        put("theme_mode", "2")
        put("builtin-model/model.gguf", "unpacked")
        put("parakeet-tdt-0.6b-v3-int8/encoder.onnx", "unpacked")

        upgrade()

        assertEquals("test-tiny.Q8.gguf", app.models.selected()?.id)
        assertTrue(app.models.models.value.any { it.id == "test-other.gguf" })
        app.settings.run {
            assertTrue(recordOnOpen.value && stopAfterPause.value && selectInsertedText.value)
            assertFalse(translate.value)
            assertEquals(listOf("en-US"), languages.value)
            assertEquals(6, subtitleLines.value)
            assertEquals(Settings.Theme.DARK, theme.value)
        }
        Phone.waitUntil("nothing is left behind") { old.list().orEmpty().isEmpty() }
        val said = kotlinx.coroutines.runBlocking {
            app.engine.transcribe(FloatArray(Speech.sample.size) { Speech.sample[it] / 32768f }, dev.notune.transcribe.engine.Engine.Priority.DICTATION)
        }
        assertEquals(Speech.words, Speech.plain(said))

        // The next start must not undo what the user changes now.
        app.settings.recordOnOpen.value = false
        upgrade()
        assertFalse(app.settings.recordOnOpen.value)
    }

    @Test fun otherFilesAreLeftAlone() {
        put("something", "else")
        upgrade()
        assertEquals(listOf("something"), old.list().orEmpty().toList())
    }

    /** With other names, an update would turn the keyboard off and forget the default for voice input. */
    @Test fun theNamesThatAndroidRemembersExist() {
        val packages = Phone.context.packageManager
        fun name(short: String) = ComponentName(Phone.context, "dev.notune.transcribe.$short")
        for (service in listOf("RustInputMethodService", "VoiceRecognitionService")) assertTrue(packages.getServiceInfo(name(service), 0).exported)
        for (activity in listOf("MainActivity", "RecognizeActivity")) assertTrue(packages.getActivityInfo(name(activity), 0).exported)
        val launcher = packages.getLaunchIntentForPackage(Phone.context.packageName)
        assertEquals(name("MainActivity"), launcher?.component)
        val panel = packages.queryIntentActivities(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals(listOf("dev.notune.transcribe.RecognizeActivity"), panel.map { it.activityInfo }.filter { it.packageName == Phone.context.packageName }.map { it.name })
    }
}
