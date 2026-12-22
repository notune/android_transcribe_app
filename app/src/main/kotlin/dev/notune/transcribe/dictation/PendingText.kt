package dev.notune.transcribe.dictation

import android.content.Context
import android.util.Log
import dev.notune.transcribe.writeSafely
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Text that could not go where the user wanted it. It stays, also across a
 * restart, until the user inserts, copies or dismisses it.
 */
class PendingText(context: Context) {
    private val file = File(context.noBackupFilesDir, "pending.txt")
    private val _text = MutableStateFlow(runCatching { file.readText() }.getOrNull()?.ifEmpty { null })
    val text: StateFlow<String?> = _text

    @Synchronized
    fun add(text: String) {
        set(listOfNotNull(_text.value, text).joinToString("\n"))
    }

    @Synchronized
    fun take(): String? = _text.value.also { set(null) }

    private fun set(text: String?) {
        _text.value = text
        runCatching {
            if (text == null) {
                file.delete()
            } else {
                val part = File(file.path + ".part")
                part.writeSafely { it.write(text.toByteArray()) }
                check(part.renameTo(file))
            }
        }.onFailure { Log.e("OfflineVoice", "keeping the text: ${it.message}") }
    }
}
