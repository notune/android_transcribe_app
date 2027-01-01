package dev.notune.transcribe

import android.text.InputType
import dev.notune.transcribe.accessibility.isPasswordVariation
import dev.notune.transcribe.accessibility.isRecipientWindow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Password detection and target-window selection for direct insertion. */
class InsertionSafetyTest {
    @Test fun passwordFieldsAreUnsafe() {
        assertTrue(isPasswordVariation(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(isPasswordVariation(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(isPasswordVariation(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(isPasswordVariation(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
    }

    @Test fun aTextUriIsNotANumberPassword() {
        assertFalse(isPasswordVariation(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI))
    }

    @Test fun ordinaryFieldsAreNotPasswords() {
        assertFalse(isPasswordVariation(InputType.TYPE_CLASS_TEXT))
        assertFalse(isPasswordVariation(InputType.TYPE_CLASS_NUMBER))
        assertFalse(isPasswordVariation(0))
    }

    @Test fun onlyTheTargetAppWindowCanReceiveTheText() {
        val panel = "dev.notune.transcribe.debug"
        assertTrue(isRecipientWindow("com.example.signal", panel))
        assertFalse(isRecipientWindow(panel, panel))
        assertFalse(isRecipientWindow("com.touchtype.swiftkey", panel))
        assertFalse(isRecipientWindow("com.touchtype.swiftkey.beta", panel))
        assertFalse(isRecipientWindow("com.android.systemui", panel))
        assertFalse(isRecipientWindow(null, panel))
    }
}
