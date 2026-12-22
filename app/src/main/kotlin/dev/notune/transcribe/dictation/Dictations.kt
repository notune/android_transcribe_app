package dev.notune.transcribe.dictation

import android.content.Context
import dev.notune.transcribe.audio.AudioFocus
import dev.notune.transcribe.audio.AudioInput
import dev.notune.transcribe.audio.Microphone
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.Vad
import dev.notune.transcribe.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Starts dictations. There is one microphone, so a new one ends the one before. */
class Dictations(
    private val context: Context,
    private val engine: Engine,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    private val focus = AudioFocus(context)
    private var recording: Dictation? = null

    /** Replaced by tests, which speak through a file. */
    var microphone: (Context) -> AudioInput = ::Microphone

    /** For the panel and the keyboard: the user decides when it ends. */
    fun start(languageHint: String? = null): Dictation = start(
        microphone(context),
        Dictation.Options(
            stopAfterSilence = if (settings.stopAfterPause.value) PAUSE_SECONDS else null,
            languageHint = languageHint,
        ),
    )

    fun start(input: AudioInput, options: Dictation.Options): Dictation {
        recording?.stop()
        val dictation = Dictation(engine, { Vad(context) }, input, options, scope)
        recording = dictation
        if (settings.pauseOtherAudio.value) focus.take()
        dictation.start()
        scope.launch(Dispatchers.Main) {
            dictation.state.first { it != Dictation.State.Recording }
            if (recording === dictation) {
                recording = null
                focus.giveBack()
            }
        }
        return dictation
    }

    companion object {
        const val PAUSE_SECONDS = 2f
    }
}
