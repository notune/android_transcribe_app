package dev.notune.transcribe.panel

import android.app.Activity
import android.app.PendingIntent
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.core.content.IntentCompat
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.dictation.Dictation.Problem

/** Gives the asking app its answer, in the form it asked for. */
internal class Answer(private val activity: Activity) {
    private val pendingIntent: PendingIntent? =
        IntentCompat.getParcelableExtra(activity.intent, RecognizerIntent.EXTRA_RESULTS_PENDINGINTENT, PendingIntent::class.java)
    private val asker: String? =
        activity.callingPackage ?: pendingIntent?.creatorPackage ?: activity.referrer?.takeIf { it.scheme == "android-app" }?.host

    /** False when nobody waits for a result, for example after a plain startActivity(). */
    val canDeliver = activity.callingActivity != null || pendingIntent != null

    /**
     * The package that asked for speech, from a source the caller cannot choose.
     * The referrer is deliberately excluded: a caller can set it to any package.
     */
    val callerPackage: String? get() = activity.callingPackage ?: pendingIntent?.creatorPackage

    /** True when the caller asked for the result through a PendingIntent instead. */
    val waitsForResult: Boolean get() = pendingIntent != null

    /**
     * Keyboards ask on behalf of a text field that may have lost its focus by
     * now, so their text goes to the clipboard as well.
     */
    val copies: Boolean = !canDeliver || isKeyboard(activity, asker)

    private var sent = false

    /** Sets the result that the asking app gets when the panel closes. */
    fun prepare(state: Dictation.State?) = activity.setResult(codeFor(state), if (state is Finished.Text) resultFor(state.text) else null)

    /** For apps that wait for a PendingIntent. Call when the panel closes. */
    fun send(state: Dictation.State?) {
        if (sent) return
        sent = true
        val target = pendingIntent ?: return
        val data = if (state is Finished.Text) resultFor(state.text) else Intent()
        IntentCompat.getParcelableExtra(activity.intent, RecognizerIntent.EXTRA_RESULTS_PENDINGINTENT_BUNDLE, Bundle::class.java)
            ?.let(data::putExtras)
        if (state is Finished.Text) data.putExtra(SearchManager.QUERY, state.text)
        try {
            target.send(activity, codeFor(state), data)
        } catch (e: PendingIntent.CanceledException) {
            Log.w("OfflineVoice", "nobody waits for the result: ${e.message}")
        }
    }

    private fun resultFor(text: String) = Intent()
        .putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(text))
        .putExtra(RecognizerIntent.EXTRA_CONFIDENCE_SCORES, floatArrayOf(1f))

    companion object {
        fun codeFor(state: Dictation.State?): Int = when (state) {
            is Finished.Text -> Activity.RESULT_OK
            Finished.Nothing -> RecognizerIntent.RESULT_NO_MATCH
            is Finished.Failed -> when (state.problem) {
                Problem.MICROPHONE, Problem.MICROPHONE_SILENT -> RecognizerIntent.RESULT_AUDIO_ERROR
                else -> RecognizerIntent.RESULT_CLIENT_ERROR
            }
            else -> Activity.RESULT_CANCELED
        }

        fun isKeyboard(context: Context, packageName: String?): Boolean =
            packageName != null && packageName != context.packageName &&
                context.getSystemService(InputMethodManager::class.java).inputMethodList.any { it.packageName == packageName }
    }
}
