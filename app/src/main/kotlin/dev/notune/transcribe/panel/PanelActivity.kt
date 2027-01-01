package dev.notune.transcribe.panel

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.app.ActivityCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.notune.transcribe.accessibility.InsertionAccessibilityService
import dev.notune.transcribe.app
import dev.notune.transcribe.dictation.Clipboard
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.dictation.Dictation.State
import dev.notune.transcribe.dictation.DictationService
import dev.notune.transcribe.ui.AppTheme
import dev.notune.transcribe.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/** The panel that slides up when an app asks for speech, and answers with text. */
class PanelActivity : ComponentActivity() {
    /** What has to be there before anyone speaks. */
    enum class Missing { MICROPHONE, MODEL }

    /** Outlives a rotation, so the recording does too. */
    class Session : ViewModel() {
        val dictation = MutableStateFlow<Dictation?>(null)
        val missing = MutableStateFlow<Missing?>(null)

        /** The text has reached the asking app, or the user does not want it. */
        var settled = false
    }

    private val session: Session by viewModels()
    private lateinit var answer: Answer

    private val askForMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else session.missing.value = Missing.MICROPHONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        answer = Answer(this)
        answer.prepare(session.dictation.value?.state?.value)

        // Keep SwiftKey's editor connection alive while the voice panel takes
        // the screen, but only when the accessibility fallback will handle the
        // result. The manifest's stateAlwaysHidden would otherwise ask the
        // system to hide the keyboard when this window gains focus, tearing down
        // the field's input connection even if this panel is not the IME target.
        // These flags can stop SwiftKey's native result path from committing, so
        // they must not apply when the fallback is unavailable.
        val useAccessibilityFallback = shouldUseAccessibilityForSwiftKey(
            sdk = Build.VERSION.SDK_INT,
            callerPackage = answer.callerPackage,
            waitsForResult = answer.waitsForResult,
            consent = app.settings.accessibilityInsertion.value,
            connected = InsertionAccessibilityService.isReady(),
        )
        if (useAccessibilityFallback) {
            window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
            )
        }

        if (savedInstanceState != null && session.dictation.value == null && session.missing.value == null && hasMicrophone()) {
            // The system ended the app in between. Never start recording out of the blue.
            finish()
            return
        }

        val prompt = intent.getStringExtra(RecognizerIntent.EXTRA_PROMPT)?.trim()?.ifEmpty { null }
        setContent {
            AppTheme {
                val dictation by session.dictation.collectAsStateWithLifecycle()
                val missing by session.missing.collectAsStateWithLifecycle()
                Panel(
                    dictation = dictation,
                    missing = missing,
                    prompt = prompt,
                    onStop = { dictation?.stop() },
                    onAgain = ::again,
                    onAllowMicrophone = ::allowMicrophone,
                    onOpenModels = ::openModels,
                    onClose = ::close,
                )
            }
        }
        watch()
        if (savedInstanceState == null) {
            if (hasMicrophone()) begin() else askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun whatIsMissing(): Missing? = when {
        !hasMicrophone() -> Missing.MICROPHONE
        app.models.selected() == null -> Missing.MODEL
        else -> null
    }

    private fun begin() {
        session.missing.value = whatIsMissing()
        if (session.missing.value == null) record()
    }

    private fun hasMicrophone() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun record() {
        session.settled = false
        session.dictation.value = app.dictations.start(intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun watch() {
        lifecycleScope.launch {
            session.dictation.filterNotNull().flatMapLatest { it.state }.collectLatest { state ->
                val busy = state !is Finished
                if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                answer.prepare(state)
                if (state is Finished) DictationService.stop()
                if (state is Finished.Text) deliver(state)
            }
        }
    }

    private fun deliver(state: Finished.Text) {
        if (insertDirectly(state)) return
        val copied = answer.copies && Clipboard.copy(this, state.text)
        if (!copied && !answer.canDeliver) app.pendingText.add(state.text)
        session.settled = true
        answer.send(state)
        finish()
    }

    /**
     * On Android 17 SwiftKey can receive the panel result but never commit it.
     * Bypass it by putting the text on the clipboard and letting the optional
     * accessibility service paste it after this panel closes. Tell SwiftKey
     * that nothing arrived, so its cancel path cannot insert a delayed copy.
     */
    private fun insertDirectly(state: Finished.Text): Boolean {
        val useFallback = shouldUseAccessibilityForSwiftKey(
            sdk = Build.VERSION.SDK_INT,
            callerPackage = answer.callerPackage,
            waitsForResult = answer.waitsForResult,
            consent = app.settings.accessibilityInsertion.value,
            connected = InsertionAccessibilityService.isReady(),
        )
        if (!useFallback) return false

        if (!Clipboard.copy(this, state.text)) return false
        if (!InsertionAccessibilityService.acceptTranscript(state.text)) return false
        session.settled = true
        setResult(RESULT_CANCELED)
        finish()
        return true
    }

    /** After an error or when nothing was recognized. */
    private fun again() {
        val dictation = session.dictation.value ?: return record()
        val state = dictation.state.value
        if (state is Finished.Failed && state.canRetry) dictation.retry() else record()
    }

    private fun allowMicrophone() {
        if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)) {
            askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            // Android no longer shows the question.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    private fun openModels() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCREEN, MainActivity.SCREEN_MODELS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** The user closes the panel: discard what is not finished. */
    private fun close() {
        val state = session.dictation.value?.state?.value
        session.settled = true
        session.dictation.value?.cancel()
        answer.prepare(state as? Finished)
        answer.send(state as? Finished)
        finish()
    }

    override fun onStart() {
        super.onStart()
        // Back from the settings or the app, where the user added what was missing.
        if (session.missing.value != null && whatIsMissing() == null) begin()
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        when (session.dictation.value?.state?.value) {
            // Never record without the user seeing it, also when the asking app closes and takes the panel along.
            State.Recording -> close()
            State.Transcribing -> if (!isFinishing) DictationService.start(this, recording = false)
            else -> Unit
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isChangingConfigurations || session.settled) return
        session.settled = true
        answer.send(null)
        // The asking app is gone. The text waits in the app and on the voice keyboard.
        val dictation = session.dictation.value ?: return
        if (dictation.state.value == State.Transcribing) {
            val app = app
            app.scope.launch(Dispatchers.Main) {
                (dictation.await() as? Finished.Text)?.let { app.pendingText.add(it.text) }
                DictationService.stop()
            }
        }
    }

}
