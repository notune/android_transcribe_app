package dev.notune.transcribe

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/** Writes so that the content is still there if the phone loses power right afterwards. */
internal fun File.writeSafely(append: Boolean = false, write: (OutputStream) -> Unit) =
    FileOutputStream(this, append).use {
        write(it)
        it.fd.sync()
    }
