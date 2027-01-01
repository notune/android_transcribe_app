package dev.notune.transcribe.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.notune.transcribe.engine.LanguageChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Everything the user can choose. Each value is live: a change applies everywhere at once. */
class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** One stored value. Reading never blocks and never fails. */
    inner class Value<T>(private val read: SharedPreferences.() -> T, private val write: SharedPreferences.Editor.(T) -> Unit) {
        private val state = MutableStateFlow(prefs.read())
        val flow: StateFlow<T> = state.asStateFlow()
        var value: T
            get() = state.value
            set(new) {
                state.value = new
                prefs.edit { write(new) }
            }
    }

    private fun switch(key: String, default: Boolean) =
        Value({ getBoolean(key, default) }, { putBoolean(key, it) })

    val recordOnOpen = switch("record_on_open", false)
    val stopAfterPause = switch("stop_after_pause", false)
    val pauseOtherAudio = switch("pause_other_audio", true)
    val recordWhenHidden = switch("record_when_hidden", false)
    val selectInsertedText = switch("select_inserted_text", false)
    val translate = switch("translate", false)

    /** Optional accessibility fallback for the voice panel result on Android 17. */
    val accessibilityInsertion = switch("accessibility_insertion", false)

    /** The user does not want this app to be the default for voice input. */
    val defaultSkipped = switch("default_skipped", false)

    /** A language code, or [LanguageChoice.AUTOMATIC]. */
    val language = Value({ getString("language", null) ?: LanguageChoice.AUTOMATIC }, { putString("language", it) })

    val subtitleLines = Value(
        { getInt("subtitle_lines", 2).coerceIn(SUBTITLE_LINES) },
        { putInt("subtitle_lines", it.coerceIn(SUBTITLE_LINES)) },
    )

    val theme = Value(
        { Theme.entries.firstOrNull { it.name == getString("theme", null) } ?: Theme.SYSTEM },
        { putString("theme", it.name) },
    )

    enum class Theme { SYSTEM, LIGHT, DARK }

    companion object {
        val SUBTITLE_LINES = 1..6
    }
}
