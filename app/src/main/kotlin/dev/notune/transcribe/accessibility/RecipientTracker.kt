package dev.notune.transcribe.accessibility

/**
 * Follows the last real app window seen beside the voice panel and SwiftKey.
 * A pending insertion starts with the app the user was in before the panel,
 * rather than whichever window happens to be active after the panel closes.
 */
internal class RecipientTracker(private val panelPackage: String) {
    /** The app currently targeted by a pending insertion, if one is pending. */
    var target: String? = null
        private set

    private var lastRecipient: String? = null

    /**
     * Records a window-state event. Returns true when a pending target is no
     * longer the window in front, meaning the user moved away.
     */
    fun observe(activePackage: String?): Boolean {
        if (!isRecipientWindow(activePackage, panelPackage)) return false
        lastRecipient = activePackage
        val pendingTarget = target ?: return false
        return activePackage != pendingTarget
    }

    /** Starts a delivery using the app last seen before the panel opened. */
    fun begin() {
        target = lastRecipient
    }

    /** Pins the first active app when no window was seen before the panel. */
    fun pin(activePackage: String): Boolean {
        if (target == null) {
            target = activePackage
            lastRecipient = activePackage
            return true
        }
        return activePackage == target
    }

    /** Ends the pending insertion but remembers the last recipient. */
    fun end() {
        target = null
    }
}
