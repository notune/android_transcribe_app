package dev.notune.transcribe

import dev.notune.transcribe.accessibility.RecipientTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Target tracking for the optional accessibility insertion. */
class RecipientTrackerTest {
    private val panel = "dev.notune.transcribe.debug"

    @Test fun anAppSeenBeforeDictationIsTheTarget() {
        val tracker = RecipientTracker(panel)
        assertFalse(tracker.observe("org.thoughtcrime.securesms"))
        tracker.begin()
        assertEquals("org.thoughtcrime.securesms", tracker.target)
        assertFalse(tracker.observe("org.thoughtcrime.securesms"))
        assertFalse(tracker.observe("com.touchtype.swiftkey"))
        assertFalse(tracker.observe(panel))
        assertTrue(tracker.observe("com.example.messages"))
    }

    @Test fun movingToAnotherAppCancelsThePendingTarget() {
        val tracker = RecipientTracker(panel)
        tracker.observe("org.thoughtcrime.securesms")
        tracker.begin()
        assertTrue(tracker.observe("com.example.messages"))
        assertEquals("org.thoughtcrime.securesms", tracker.target)
        tracker.end()
        assertNull(tracker.target)
        tracker.begin()
        assertEquals("com.example.messages", tracker.target)
    }

    @Test fun systemUiWindowsNeverReplaceOrCancelTheRecipient() {
        val tracker = RecipientTracker(panel)
        tracker.observe("org.thoughtcrime.securesms")
        assertFalse(tracker.observe("com.android.systemui"))
        tracker.begin()
        assertEquals("org.thoughtcrime.securesms", tracker.target)
        assertFalse(tracker.observe("com.android.systemui"))
        assertEquals("org.thoughtcrime.securesms", tracker.target)
    }

    @Test fun firstActiveAppCanBePinnedWhenNoAppWasSeen() {
        val tracker = RecipientTracker(panel)
        tracker.begin()
        assertNull(tracker.target)
        assertFalse(tracker.observe("com.example.app"))
        assertTrue(tracker.pin("com.example.app"))
        assertEquals("com.example.app", tracker.target)
        assertTrue(tracker.pin("com.example.app"))
        assertFalse(tracker.pin("com.example.other"))
    }

    @Test fun panelAndSwiftKeyWindowsNeverBecomeTheTarget() {
        val tracker = RecipientTracker(panel)
        assertFalse(tracker.observe(panel))
        assertFalse(tracker.observe("com.touchtype.swiftkey"))
        assertFalse(tracker.observe("com.touchtype.swiftkey.beta"))
        tracker.begin()
        assertNull(tracker.target)
        assertFalse(tracker.observe(null))
    }
}
