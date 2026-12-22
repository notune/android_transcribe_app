package dev.notune.transcribe.recognizer

import android.Manifest
import android.content.Context
import android.content.ContextParams
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.IntentCompat
import dev.notune.transcribe.app
import dev.notune.transcribe.audio.AudioInput
import dev.notune.transcribe.audio.DescriptorInput
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.dictation.Dictation.Problem
import dev.notune.transcribe.dictation.Dictation.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Android's own speech recognition interface, for apps that bring their own microphone button. */
open class RecognizerService : RecognitionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var dictation: Dictation? = null
    private var reporting: Job? = null

    override fun onStartListening(intent: Intent, callback: Callback) {
        reporting?.cancel()
        dictation?.cancel()
        dictation = null

        val external = externalAudio(intent)
        val error = when {
            external == null && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
            app.models.selected() == null -> noModelError()
            else -> null
        }
        if (error != null) {
            tell { callback.error(error) }
            return
        }
        val options = Dictation.Options(
            stopAfterSilence = silence(intent),
            giveUpAfter = GIVE_UP_SECONDS,
            languageHint = intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE),
        )
        val started = app.dictations.start(external ?: app.dictations.microphone(contextFor(callback)), options)
        dictation = started
        reporting = scope.launch { report(started, callback, intent.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)) }
    }

    private suspend fun report(dictation: Dictation, callback: Callback, partial: Boolean) {
        tell { callback.readyForSpeech(Bundle()) }
        val details = scope.launch {
            launch {
                while (dictation.state.value == State.Recording) {
                    // Android's scale goes from about -2 to 10.
                    tell { callback.rmsChanged(dictation.level.value * 12f - 2f) }
                    delay(100)
                }
            }
            if (partial) {
                launch { dictation.textSoFar.collect { if (it.isNotEmpty()) tell { callback.partialResults(results(it)) } } }
            }
            dictation.heardSpeech.first { it }
            tell { callback.beginningOfSpeech() }
        }
        try {
            dictation.state.first { it != State.Recording }
            if (dictation.heardSpeech.value) tell { callback.endOfSpeech() }
            val result = dictation.await()
            details.cancel()
            when (result) {
                is Finished.Text -> tell { callback.results(results(result.text)) }
                Finished.Nothing ->
                    tell { callback.error(if (dictation.heardSpeech.value) SpeechRecognizer.ERROR_NO_MATCH else SpeechRecognizer.ERROR_SPEECH_TIMEOUT) }
                Finished.Cancelled -> tell { callback.error(SpeechRecognizer.ERROR_CLIENT) }
                is Finished.Failed -> tell { callback.error(errorFor(result.problem)) }
            }
        } finally {
            details.cancel()
        }
    }

    override fun onStopListening(callback: Callback) {
        dictation?.stop()
    }

    override fun onCancel(callback: Callback) {
        // Who cancels does not expect another answer.
        reporting?.cancel()
        dictation?.cancel()
        dictation = null
    }

    override fun onDestroy() {
        dictation?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    @RequiresApi(33)
    override fun onCheckRecognitionSupport(recognizerIntent: Intent, supportCallback: SupportCallback) {
        val model = app.models.selected() ?: return supportCallback.onError(noModelError())
        scope.launch {
            val languages = app.models.info(model)?.languages
            if (languages == null) {
                supportCallback.onError(SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT)
            } else {
                supportCallback.onSupportResult(RecognitionSupport.Builder().setInstalledOnDeviceLanguages(languages).build())
            }
        }
    }

    /** Records in the name of the asking app, so Android shows and checks the right one. */
    private fun contextFor(callback: Callback): Context =
        if (Build.VERSION.SDK_INT >= 31) {
            createContext(ContextParams.Builder().setNextAttributionSource(callback.callingAttributionSource).build())
        } else {
            this
        }

    private fun externalAudio(intent: Intent): AudioInput? {
        if (Build.VERSION.SDK_INT < 33) return null
        val source = IntentCompat.getParcelableExtra(intent, RecognizerIntent.EXTRA_AUDIO_SOURCE, ParcelFileDescriptor::class.java) ?: return null
        val encoding = intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        if (encoding != AudioFormat.ENCODING_PCM_16BIT) {
            source.close()
            return AudioInput { throw java.io.IOException("Unsupported encoding $encoding") }
        }
        return DescriptorInput(
            source,
            intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000).coerceIn(4_000, 192_000),
            intent.getIntExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1).coerceIn(1, 8),
        )
    }

    private inline fun tell(call: () -> Unit) {
        try {
            call()
        } catch (e: RemoteException) {
            Log.w("OfflineVoice", "the asking app is gone: ${e.message}")
            dictation?.cancel()
        }
    }

    companion object {
        private const val GIVE_UP_SECONDS = 8f
        private const val SILENCE_SECONDS = 1.5f

        private fun results(text: String) = Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
            putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, floatArrayOf(1f))
        }

        private fun noModelError() =
            if (Build.VERSION.SDK_INT >= 31) SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE else SpeechRecognizer.ERROR_SERVER

        fun errorFor(problem: Problem): Int = when (problem) {
            Problem.MICROPHONE, Problem.MICROPHONE_SILENT -> SpeechRecognizer.ERROR_AUDIO
            Problem.NO_MODEL -> noModelError()
            Problem.MODEL, Problem.RECOGNITION -> SpeechRecognizer.ERROR_SERVER
        }

        /** Apps may ask for a longer or shorter pause. Some pass a number, some a text. */
        internal fun silence(intent: Intent): Float {
            val value = @Suppress("DEPRECATION") intent.extras?.get(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS)
            val millis = (value as? Number)?.toFloat() ?: value?.toString()?.toFloatOrNull() ?: return SILENCE_SECONDS
            return (millis / 1000f).coerceIn(0.5f, 10f)
        }
    }
}
