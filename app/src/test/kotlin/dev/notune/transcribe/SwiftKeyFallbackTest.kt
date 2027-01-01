package dev.notune.transcribe

import dev.notune.transcribe.panel.shouldUseAccessibilityForSwiftKey
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the voice panel hands its result to the optional accessibility service. */
class SwiftKeyFallbackTest {
    private fun fallback(
        sdk: Int = 37,
        caller: String? = "com.touchtype.swiftkey",
        waitsForResult: Boolean = false,
        consent: Boolean = true,
        connected: Boolean = true,
    ) = shouldUseAccessibilityForSwiftKey(sdk, caller, waitsForResult, consent, connected)

    @Test fun swiftKeyOnAndroid17UsesTheService() {
        assertTrue(fallback())
        assertTrue(fallback(caller = "com.touchtype.swiftkey.beta"))
    }

    @Test fun olderAndroidKeepsTheNormalResultPath() {
        assertFalse(fallback(sdk = 36))
    }

    @Test fun anotherCallerKeepsTheNormalResultPath() {
        assertFalse(fallback(caller = "com.touchtype.swiftkeyboard"))
        assertFalse(fallback(caller = "com.example.keyboard"))
        assertFalse(fallback(caller = null))
    }

    @Test fun aPendingIntentResultKeepsTheNormalResultPath() {
        assertFalse(fallback(waitsForResult = true))
    }

    @Test fun missingConsentOrServiceKeepsTheNormalResultPath() {
        assertFalse(fallback(consent = false))
        assertFalse(fallback(connected = false))
    }
}
