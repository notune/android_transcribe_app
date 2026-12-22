package dev.notune.transcribe

import dev.notune.transcribe.engine.LanguageChoice
import dev.notune.transcribe.settings.Settings
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Before version 1.0 this was a different app. It kept every setting in a small file of its own
 * and unpacked its model, almost 500 MB, next to them. This takes over the imported models and the
 * settings, and removes the rest.
 */
internal class Upgrade(private val app: App, private val folder: File = app.filesDir) {
    private val present = folder.list().orEmpty().toSet()

    fun run() {
        if (SETTINGS.any { it in present } || MODELS in present) takeOver()
        val unpacked = UNPACKED.filter { it in present }
        if (unpacked.isNotEmpty()) app.scope.launch(Dispatchers.IO) { unpacked.forEach { File(folder, it).deleteRecursively() } }
    }

    private fun takeOver() {
        app.models.adopt(File(folder, MODELS), text("active_model"))
        app.settings.run {
            // Only what the user had turned on. For the rest, the defaults of today are the better choice.
            if ("auto_record" in present) recordOnOpen.value = true
            if ("auto_stop" in present) stopAfterPause.value = true
            if ("pause_audio" in present) pauseOtherAudio.value = true
            if ("select_transcription" in present) selectInsertedText.value = true
            if ("model_translate" in present) translate.value = true
            text("model_language")?.let { language.value = if (it.equals(LanguageChoice.AUTOMATIC, ignoreCase = true)) LanguageChoice.AUTOMATIC else it }
            text("subtitle_lines")?.toIntOrNull()?.let { subtitleLines.value = if (it == 0) Settings.SUBTITLE_LINES.last else it }  // 0: no limit
            when (text("theme_mode")) {
                "1" -> theme.value = Settings.Theme.LIGHT
                "2" -> theme.value = Settings.Theme.DARK
            }
        }
        // Only once: from now on the user changes the settings here.
        for (name in SETTINGS + MODELS) File(folder, name).deleteRecursively()
    }

    private fun text(name: String): String? =
        if (name in present) runCatching { File(folder, name).readText().trim() }.getOrNull()?.ifEmpty { null } else null

    private companion object {
        const val MODELS = "models"
        val SETTINGS = listOf(
            "active_model", "auto_record", "auto_stop", "model_language", "model_threads", "model_translate", "pause_audio",
            "select_transcription", "stop_on_hide", "subtitle_lines", "subtitle_overlay_y", "theme_mode",
        )
        val UNPACKED = listOf("builtin-model", ".builtin-model.tmp", ".builtin-model.lock", "parakeet-tdt-0.6b-v3-int8")
    }
}
