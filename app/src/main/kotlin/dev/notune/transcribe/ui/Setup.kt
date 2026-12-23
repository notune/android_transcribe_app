package dev.notune.transcribe.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.inputmethod.InputMethodManager
import dev.notune.transcribe.app

/** What still stands between the user and voice input. */
enum class SetupStep { MICROPHONE, MODEL, DEFAULT }

data class Setup(
    val missing: List<SetupStep>,
    val keyboardOn: Boolean,
    /** The app that answers other apps now, when it is not us and not undecided. */
    val otherDefault: String?,
    /** Whether subtitles may appear above other apps. */
    val mayOverlay: Boolean,
) {
    companion object {
        fun check(context: Context): Setup {
            val packages = context.packageManager
            val answering = packages.resolveActivity(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            val undecided = answering == null || answering.packageName == "android" || answering.name.endsWith("ResolverActivity")
            val missing = buildList {
                if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(SetupStep.MICROPHONE)
                if (context.app.models.selected() == null) add(SetupStep.MODEL)
                if (answering?.packageName != context.packageName && !context.app.settings.defaultSkipped.value) add(SetupStep.DEFAULT)
            }
            return Setup(
                missing = missing,
                keyboardOn = context.getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == context.packageName },
                otherDefault = answering?.packageName?.takeIf { !undecided && it != context.packageName },
                mayOverlay = Settings.canDrawOverlays(context),
            )
        }

        fun panel(context: Context) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .setComponent(ComponentName(context, "dev.notune.transcribe.panel.PanelActivity"))
    }
}
