package dev.notune.transcribe.engine

import android.content.Context
import android.content.res.AssetFileDescriptor
import dev.notune.transcribe.writeSafely
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException

/**
 * A file inside the APK that native code reads in place. The weights of the
 * included model are used straight from there and need no second copy.
 */
internal class EmbeddedFile private constructor(val path: String, private val descriptor: AssetFileDescriptor?) : Closeable {
    override fun close() {
        descriptor?.close()
    }

    companion object {
        fun open(context: Context, asset: String): EmbeddedFile {
            val descriptor = try {
                context.assets.openFd(asset)
            } catch (_: FileNotFoundException) {
                // Compressed after all: it needs a real file.
                return EmbeddedFile(extract(context, asset).path, null)
            }
            val fd = descriptor.parcelFileDescriptor.fd
            return EmbeddedFile("fd:$fd@${descriptor.startOffset}+${descriptor.length}", descriptor)
        }

        private fun extract(context: Context, asset: String): File {
            val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            val folder = File(context.noBackupFilesDir, "extracted")
            val suffix = "-" + asset.replace('/', '_')
            val target = File(folder, "$installed$suffix")
            if (!target.exists()) {
                folder.mkdirs()
                folder.listFiles { file -> file.name.endsWith(suffix) }?.forEach(File::delete)
                val part = File(folder, "part$suffix")
                context.assets.open(asset).use { source -> part.writeSafely { source.copyTo(it) } }
                check(part.renameTo(target)) { "Cannot store $asset" }
            }
            return target
        }
    }
}
