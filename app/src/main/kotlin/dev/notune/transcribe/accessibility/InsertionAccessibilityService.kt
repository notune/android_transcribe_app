package dev.notune.transcribe.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.notune.transcribe.app
import dev.notune.transcribe.panel.isSwiftKey
import java.util.ArrayDeque

/** True when [inputType] describes a password entry. */
internal fun isPasswordVariation(inputType: Int): Boolean {
    val fieldClass = inputType and InputType.TYPE_MASK_CLASS
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (fieldClass) {
        InputType.TYPE_CLASS_TEXT ->
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else -> false
    }
}

/** Android's status-bar/IME/notification-shade windows must not become targets. */
private const val ANDROID_SYSTEM_UI_PACKAGE = "com.android.systemui"

/** The panel, SwiftKey, and Android SystemUI windows must never be insertion targets. */
internal fun isRecipientWindow(activePackage: String?, panelPackage: String): Boolean =
    activePackage != null &&
        activePackage != panelPackage &&
        !isSwiftKey(activePackage) &&
        activePackage != ANDROID_SYSTEM_UI_PACKAGE

/**
 * Optional fallback that inserts a finished dictation into the app field that
 * was active when the voice panel opened.
 *
 * The voice panel is responsible for copying the text to the clipboard while
 * it still has focus. This service only issues a paste into a field it has
 * inspected for safety; it never reads, stores, or reconstructs field text.
 */
class InsertionAccessibilityService : AccessibilityService() {
    private var mainHandler: Handler? = null
    private var delivery: Delivery? = null
    private var tracker: RecipientTracker? = null

    /** The single pending request. A new transcription replaces the old one. */
    private class Delivery(val acceptedAt: Long)

    private val nextCheck = Runnable { checkDelivery() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        mainHandler = Handler(Looper.getMainLooper())
        tracker = RecipientTracker(packageName)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val activePackage = event.packageName?.toString() ?: return
        val activeTracker = tracker ?: return
        if (activeTracker.observe(activePackage) && delivery != null) {
            closeDelivery()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        closeDelivery()
        tracker = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun startDelivery() {
        val handler = mainHandler ?: return
        val activeTracker = tracker ?: return
        handler.removeCallbacks(nextCheck)
        activeTracker.begin()
        delivery = Delivery(SystemClock.uptimeMillis())
        handler.postDelayed(nextCheck, INITIAL_SCAN_DELAY_MS)
    }

    private fun closeDelivery() {
        delivery = null
        tracker?.end()
        mainHandler?.removeCallbacks(nextCheck)
    }

    private fun checkDelivery() {
        val current = delivery ?: return
        if (SystemClock.uptimeMillis() - current.acceptedAt > REQUEST_LIFETIME_MS) {
            closeDelivery()
            return
        }

        try {
            val window = rootInActiveWindow
            if (window == null) {
                awaitNextCheck()
                return
            }

            val appPackage = window.packageName?.toString()
            if (appPackage == null || !isRecipientWindow(appPackage, packageName)) {
                awaitNextCheck()
                return
            }

            // The app seen before the panel opened is authoritative. If that
            // was not available, pin the first active app we see.
            val activeTracker = tracker
            if (activeTracker == null || !activeTracker.pin(appPackage)) {
                closeDelivery()
                return
            }

            val field = locateField(window)
            if (field == null) {
                awaitNextCheck()
                return
            }

            // TextView only accepts ACTION_PASTE with input focus. A sole-field
            // fallback can find the field unfocused, so ask for focus and verify
            // it on the next pass.
            if (!field.isFocused) {
                field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                awaitNextCheck()
                return
            }

            if (!field.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                awaitNextCheck()
                return
            }
            closeDelivery()
        } catch (_: Exception) {
            closeDelivery()
        }
    }

    private fun awaitNextCheck() {
        mainHandler?.postDelayed(nextCheck, RESCAN_DELAY_MS)
    }

    private fun locateField(window: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val focused = window.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused?.isEditable == true) {
            return if (isWritableField(focused)) focused else null
        }
        return onlyWritableField(window)
    }

    /**
     * Walk the window iteratively and return its sole safe text field. A
     * window with multiple candidates is ambiguous, so it yields no target.
     */
    private fun onlyWritableField(window: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.addLast(window)
        var candidate: AccessibilityNodeInfo? = null
        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            if (isWritableField(node)) {
                if (candidate != null) return null
                candidate = node
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index)
                if (child != null) pending.addLast(child)
            }
        }
        return candidate
    }

    private fun isWritableField(node: AccessibilityNodeInfo): Boolean {
        if (!node.isEditable || !node.isVisibleToUser) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            node.isAccessibilityDataSensitive
        ) {
            return false
        }
        val fieldClass = node.className?.toString()
        if (fieldClass != null && fieldClass.contains("password", ignoreCase = true)) return false
        if (node.isPassword) return false
        return !isPasswordVariation(node.inputType)
    }

    companion object {
        private const val INITIAL_SCAN_DELAY_MS = 300L
        private const val RESCAN_DELAY_MS = 300L
        private const val REQUEST_LIFETIME_MS = 2500L

        @Volatile
        private var instance: InsertionAccessibilityService? = null

        /** Whether the optional service is enabled and connected. */
        fun isReady(): Boolean = instance?.mainHandler != null && instance?.tracker != null

        /**
         * Queues [text] for delivery after the panel closes. Returns false if
         * the service is unavailable, consent is absent, or the text is blank.
         */
        fun acceptTranscript(text: String?): Boolean {
            val service = instance ?: return false
            if (service.mainHandler == null || service.tracker == null) return false
            if (!service.app.settings.accessibilityInsertion.value) return false
            if (text.isNullOrBlank()) return false
            service.startDelivery()
            return true
        }
    }
}
