package dev.notune.transcribe.models

import android.content.Context
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The language detection model, if the user has added it. It is no speech model and lives in a folder of its own. */
class DetectorStore(context: Context) {
    private val folder = File(context.noBackupFilesDir, "langid").apply { mkdirs() }

    /** Null while the model is not there. */
    val file: File? get() = target.takeIf { it.isFile }

    private val target = File(folder, "voxlingua107.gguf")

    private val _present = MutableStateFlow(target.isFile)
    val present: StateFlow<Boolean> = _present

    /** Whether [file] is exactly the model the catalog names. */
    fun isGenuine(file: File): Boolean {
        if (file.length() != LanguageDetection.SIZE) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == LanguageDetection.SHA256
    }

    /** Takes over a checked file. */
    fun install(part: File) {
        check(part.renameTo(target)) { "Cannot store the language detection model" }
        _present.value = true
    }

    fun delete() {
        target.delete()
        _present.value = false
    }
}
