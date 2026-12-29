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
    class Value<T>(
        private val prefs: SharedPreferences,
        read: SharedPreferences.() -> T,
        private val write: SharedPreferences.Editor.(T) -> Unit,
    ) {
        private val state = MutableStateFlow(prefs.read())
        val flow: StateFlow<T> = state.asStateFlow()
        var value: T
            get() = state.value
            set(new) {
                state.value = new
                prefs.edit { write(new) }
            }
    }

    private fun <T> value(read: SharedPreferences.() -> T, write: SharedPreferences.Editor.(T) -> Unit) = Value(prefs, read, write)

    private fun switch(key: String, default: Boolean) =
        value({ getBoolean(key, default) }, { putBoolean(key, it) })

    val recordOnOpen = switch("record_on_open", false)
    val stopAfterPause = switch("stop_after_pause", false)
    val pauseOtherAudio = switch("pause_other_audio", true)
    val recordWhenHidden = switch("record_when_hidden", false)
    val selectInsertedText = switch("select_inserted_text", false)
    val punctuationKey = switch("punctuation_key", false)
    val translate = switch("translate", false)

    /** The mark the punctuation key types: the one picked last, a full stop at first. */
    val punctuationMark = value(
        { getString("punctuation_mark", null)?.takeIf { it.isNotEmpty() } ?: "." },
        { putString("punctuation_mark", it) },
    )

    /** The user does not want this app to be the default for voice input. */
    val defaultSkipped = switch("default_skipped", false)

    /**
     * The languages spoken, at most [LanguageChoice.MAX]. Empty means automatic.
     * Older versions kept one code in "language".
     */
    val languages = value(
        { LanguageChoice.parse(if (contains("languages")) getString("languages", null) else getString("language", null)) },
        { putString("languages", it.take(LanguageChoice.MAX).joinToString(",")) },
    )

    val subtitleLines = value(
        { getInt("subtitle_lines", 2).coerceIn(SUBTITLE_LINES) },
        { putInt("subtitle_lines", it.coerceIn(SUBTITLE_LINES)) },
    )

    val theme = value(
        { Theme.entries.firstOrNull { it.name == getString("theme", null) } ?: Theme.SYSTEM },
        { putString("theme", it.name) },
    )

    enum class Theme { SYSTEM, LIGHT, DARK }

    companion object {
        val SUBTITLE_LINES = 1..6
    }
}
