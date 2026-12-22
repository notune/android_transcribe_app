package dev.notune.transcribe.dictation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import android.widget.Toast
import dev.notune.transcribe.R

object Clipboard {
    /** Copies and says so. Returns false when the text is too long for the clipboard. */
    fun copy(context: Context, text: String): Boolean {
        val copied = try {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
            true
        } catch (e: RuntimeException) {
            Log.w("OfflineVoice", "clipboard: ${e.message}")
            false
        }
        // From Android 13 on, the system shows what was copied.
        if (!copied || Build.VERSION.SDK_INT < 33) {
            Toast.makeText(context.applicationContext, if (copied) R.string.copied else R.string.too_long_to_copy, Toast.LENGTH_SHORT).show()
        }
        return copied
    }
}
