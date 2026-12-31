package dev.notune.transcribe

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/** A finger on the screen. UiAutomator's own gestures cannot stop in the middle. */
class Finger(private var x: Float, private val y: Float) {
    private val start = SystemClock.uptimeMillis()

    init {
        send(MotionEvent.ACTION_DOWN)
    }

    private fun send(action: Int) {
        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        Phone.instrumentation.uiAutomation.injectInputEvent(event, true)
        event.recycle()
    }

    fun moveTo(x: Float) {
        this.x = x
        send(MotionEvent.ACTION_MOVE)
        SystemClock.sleep(10)
    }

    fun up() = send(MotionEvent.ACTION_UP)
}

/** What tests do with the phone. */
object Phone {
    internal val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val context: Context get() = instrumentation.targetContext
    val app: App get() = context.app
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val keyboard get() = "${context.packageName}/dev.notune.transcribe.RustInputMethodService"

    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().readText()

    /** Whether Android protects the service from being stopped in the background. */
    fun isForeground(service: String) = "isForeground=true" in shell("dumpsys activity services ${context.packageName}/dev.notune.transcribe.$service")

    fun text(id: Int) = context.getString(id)

    fun waitUntil(what: String, seconds: Int = 20, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!condition()) {
            if (SystemClock.elapsedRealtime() > end) fail("Waited in vain: $what\n" + screen())
            SystemClock.sleep(50)
        }
    }

    fun find(label: String, seconds: Int = 10): UiObject2 {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (SystemClock.elapsedRealtime() < end) {
            (device.findObject(By.desc(label)) ?: device.findObject(By.text(label)) ?: device.findObject(By.textContains(label)))?.let { return it }
            SystemClock.sleep(50)
        }
        fail("Not on the screen: $label\n" + screen())
        throw AssertionError()
    }

    fun find(id: Int, seconds: Int = 10) = find(text(id), seconds)

    fun isShown(label: String) = device.hasObject(By.desc(label)) || device.hasObject(By.textContains(label))

    fun waitGone(id: Int) = assertTrue("still there: ${text(id)}", device.wait(Until.gone(By.desc(text(id))), 10_000))

    /** All visible texts, for messages. */
    fun screen(): String = runCatching {
        device.findObjects(By.pkg(java.util.regex.Pattern.compile(".*"))).mapNotNull { runCatching { it.text ?: it.contentDescription }.getOrNull() }.distinct().joinToString(" | ")
    }.getOrDefault("?")

    fun openPage(): TestPage {
        if (!device.isNaturalOrientation) device.setOrientationNatural()  // left over from a test that was stopped
        TestPage.current = null
        context.startActivity(
            Intent().setClassName(context, "dev.notune.transcribe.TestPage").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        waitUntil("test page") { TestPage.current?.hasWindowFocus() == true }
        return TestPage.current!!
    }

    fun <T> onMain(work: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(work) }
        return result!!.getOrThrow()
    }

    fun reset() {
        shell("pm grant ${context.packageName} android.permission.RECORD_AUDIO")
        onMain {
            app.settings.run {
                for (setting in listOf(recordOnOpen, stopAfterPause, recordWhenHidden, selectInsertedText, punctuationKey, translate)) setting.value = false
                punctuationMark.value = "."
                pauseOtherAudio.value = true
                languages.value = emptyList()
            }
            app.pendingText.take()
        }
        listen(Speech(Speech.sample))
    }

    fun listen(speech: dev.notune.transcribe.audio.AudioInput) {
        app.dictations.microphone = { speech }
    }
}
