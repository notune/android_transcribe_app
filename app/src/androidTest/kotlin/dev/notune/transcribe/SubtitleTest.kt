package dev.notune.transcribe

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.subtitles.SubtitleService
import dev.notune.transcribe.ui.MainActivity
import java.util.regex.Pattern
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Live subtitles for sound that the phone plays. */
class SubtitleTest {
    private var player = MediaPlayer()

    @Before fun start() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        Phone.reset()
        Phone.shell("appops set ${Phone.context.packageName} SYSTEM_ALERT_WINDOW allow")
        if (Build.VERSION.SDK_INT >= 33) Phone.shell("pm grant ${Phone.context.packageName} android.permission.POST_NOTIFICATIONS")
        Phone.context.startActivity(
            Intent(Phone.context, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, MainActivity.SCREEN_SUBTITLES)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        Phone.find(R.string.start_subtitles).click()
        // Android's own question.
        val yes = By.text(Pattern.compile("Start now|Start|Share screen|Start recording", Pattern.CASE_INSENSITIVE)).pkg("com.android.systemui")
        Phone.device.wait(Until.findObject(yes), 10_000)?.click() ?: error("no consent dialog: " + Phone.screen())
        Phone.waitUntil("subtitles run") { SubtitleService.running.value }
        Phone.find(R.string.subtitles_waiting)
        Phone.device.pressHome()
        assertTrue(Phone.isForeground("subtitles.SubtitleService"))
    }

    @After fun stop() {
        player.release()
        if (Build.VERSION.SDK_INT >= 29) {
            SubtitleService.stop(Phone.context)
            Phone.waitUntil("subtitles stopped") { !SubtitleService.running.value }
        }
    }

    private fun play(loop: Boolean, allowCapture: Boolean = true) {
        Phone.context.assets.openFd("speech.ogg").use { player.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .setAllowedCapturePolicy(if (allowCapture) AudioAttributes.ALLOW_CAPTURE_BY_ALL else AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
        player.isLooping = loop
        player.prepare()
        player.start()
    }

    private fun shown(): String? = runCatching {
        Phone.device.findObjects(By.pkg(Phone.context.packageName)).mapNotNull { runCatching { it.text }.getOrNull() }.firstOrNull { "fellow" in it.lowercase() || "country" in it.lowercase() || "And" in it }
    }.getOrNull()

    @Test fun textGrowsCalmly() {
        play(loop = false)
        val start = SystemClock.elapsedRealtime()
        var last = ""
        var first = 0L
        val seen = mutableListOf<String>()
        while (SystemClock.elapsedRealtime() - start < 17_000) {
            val now = shown() ?: continue
            if (first == 0L) first = SystemClock.elapsedRealtime() - start
            assertTrue("shown text changed from \"$last\" to \"$now\"", now.startsWith(last))
            if (now != last) seen += "${SystemClock.elapsedRealtime() - start}: $now"
            last = now
        }
        android.util.Log.i("OfflineVoiceTest", seen.joinToString("\n"))
        assertEquals(Speech.words, Speech.plain(last))
        assertTrue("first words after $first ms", first in 1..6000)
        assertTrue("the text comes in steps: $seen", seen.size >= 3)
    }

    @Test fun dictationGoesFirst() {
        play(loop = true)
        Phone.waitUntil("first words") { shown() != null }
        val dictation = Phone.onMain { Phone.app.dictations.start() }
        Thread.sleep(3000)
        dictation.stop()
        val said = runBlocking { withTimeout(15_000) { dictation.await() } } as Finished.Text
        assertEquals(Speech.words, Speech.plain(said.text))
        val before = shown()?.length ?: 0
        Phone.waitUntil("subtitles go on") { (shown()?.length ?: 0) > before + 20 }
    }

    @Test fun protectedSoundIsExplained() {
        play(loop = true)
        Phone.waitUntil("first words") { shown() != null }
        player.release()
        player = MediaPlayer()
        play(loop = true, allowCapture = false)
        Phone.waitUntil("explanation", 15) { Phone.isShown(Phone.text(R.string.subtitles_blocked)) }
        player.release()
        player = MediaPlayer()
        play(loop = true)
        Phone.waitUntil("words again", 15) { shown() != null }
    }

    @Test fun canBeMovedAndResized() {
        // While the window moves, Android may not find it for a moment.
        fun button() = Phone.device.wait(Until.findObject(By.desc(Phone.text(R.string.stop_subtitles))), 5000) ?: error("no window: " + Phone.screen())
        fun close() = button().visibleBounds
        val screen = Phone.device.displayHeight
        fun dragTo(y: Int) = close().let { Phone.device.drag(it.left - 200, it.centerY(), it.left - 200, y, 40) }

        // It starts where the user left it the last time.
        dragTo(screen / 2)
        Phone.waitUntil("in the middle") { close().centerY() in screen * 2 / 5..screen * 3 / 5 }
        val height = close().height()
        assertTrue("the button is $height high", height >= 40 * Phone.context.resources.displayMetrics.density)
        dragTo(5)
        Phone.waitUntil("at the top, below the status bar") { close().top < screen / 6 && close().height() == height }
        dragTo(screen - 5)
        Phone.waitUntil("at the bottom, still on the screen") { close().bottom > screen * 3 / 4 && close().height() == height }
        play(loop = true)
        Phone.waitUntil("first words") { shown() != null }
        fun boxHeight() = button().parent.visibleBounds.height()
        Phone.onMain { Phone.app.settings.subtitleLines.value = 1 }
        Thread.sleep(1000)
        val one = boxHeight()
        Phone.onMain { Phone.app.settings.subtitleLines.value = 4 }
        Phone.waitUntil("four lines") { boxHeight() > one * 2 && close().height() == height }
        Phone.onMain { Phone.app.settings.subtitleLines.value = 2 }
    }

    @Test fun closeButtonEndsThem() {
        Phone.find(R.string.stop_subtitles).click()
        Phone.waitUntil("stopped") { !SubtitleService.running.value }
    }
}

/** What the subtitles need before they can start. */
class SubtitlePermissionTest {
    private fun allow(yes: Boolean) = Phone.shell("appops set ${Phone.context.packageName} SYSTEM_ALERT_WINDOW ${if (yes) "allow" else "deny"}")

    @After fun allowAgain() {
        allow(true)
        Phone.device.pressHome()
    }

    @Test fun startIsOfferedRightAfterAllowing() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        Phone.reset()
        allow(false)
        Phone.context.startActivity(
            Intent(Phone.context, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, MainActivity.SCREEN_SUBTITLES)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        Phone.find(R.string.subtitles_allow_overlay).click()
        assertTrue("no settings: " + Phone.screen(), Phone.device.wait(Until.hasObject(By.pkg("com.android.settings")), 10_000))
        allow(true)
        Phone.device.pressBack()
        Phone.find(R.string.start_subtitles)
    }
}
