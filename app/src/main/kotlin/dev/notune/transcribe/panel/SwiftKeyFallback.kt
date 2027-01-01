package dev.notune.transcribe.panel

/**
 * On Android 17 (API 37), SwiftKey can receive the voice panel result but never
 * commit it. A connected accessibility service can paste the copied text
 * instead, after the panel closes.
 *
 * Only SwiftKey's non-PendingIntent request is redirected. A PendingIntent
 * caller keeps the normal result contract.
 */
internal fun shouldUseAccessibilityForSwiftKey(
    sdk: Int,
    callerPackage: String?,
    waitsForResult: Boolean,
    consent: Boolean,
    connected: Boolean,
): Boolean = sdk >= 37 && !waitsForResult && consent && connected && isSwiftKey(callerPackage)

internal fun isSwiftKey(packageName: String?): Boolean =
    packageName != null &&
        (packageName == "com.touchtype.swiftkey" || packageName.startsWith("com.touchtype.swiftkey."))
