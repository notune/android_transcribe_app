package dev.notune.transcribe

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager

/** Lets work finish while the screen is off. */
class WakeLock(context: Context, name: String) {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OfflineVoice:$name")
        .apply { setReferenceCounted(false) }

    @SuppressLint("Wakelock")
    fun hold(millis: Long) = lock.acquire(millis)

    fun release() {
        if (lock.isHeld) lock.release()
    }
}
