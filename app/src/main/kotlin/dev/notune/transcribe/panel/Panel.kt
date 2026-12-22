package dev.notune.transcribe.panel

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.R
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.dictation.Dictation.Problem
import dev.notune.transcribe.dictation.Dictation.State
import dev.notune.transcribe.ui.AppIcon
import dev.notune.transcribe.ui.RecordButton
import dev.notune.transcribe.ui.RoundButton
import dev.notune.transcribe.ui.Waveform
import dev.notune.transcribe.ui.message
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun Panel(
    dictation: Dictation?,
    missing: PanelActivity.Missing?,
    prompt: String?,
    onStop: () -> Unit,
    onAgain: () -> Unit,
    onAllowMicrophone: () -> Unit,
    onOpenModels: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val slide = remember { Animatable(1f) }
    // Out of sight while Android asks for the microphone: it must not look like a recording.
    val asking = dictation == null && missing == null
    LaunchedEffect(asking) { if (!asking) slide.animateTo(0f, tween(220)) }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - slide.value }
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f))
            .pointerInput(dictation) {
                detectTapGestures {
                    // A stray tap must not throw away what the user just said.
                    val speaking = dictation != null && dictation.state.value !is Finished && dictation.heardSpeech.value
                    if (!speaking && dictation?.state?.value != State.Transcribing) onClose()
                }
            },
    )
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
        val title = stringResource(R.string.app_name)
        Surface(
            Modifier
                .padding(12.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .graphicsLayer { translationY = slide.value * size.height }
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { paneTitle = title },
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            when (missing) {
                PanelActivity.Missing.MICROPHONE -> Notice(
                    text = stringResource(R.string.problem_permission),
                    action = stringResource(R.string.allow_microphone),
                    onAction = onAllowMicrophone,
                    onClose = onClose,
                )
                PanelActivity.Missing.MODEL -> Notice(
                    text = message(Problem.NO_MODEL),
                    action = stringResource(R.string.add_model),
                    onAction = onOpenModels,
                    onClose = onClose,
                )
                null -> Recorder(dictation, prompt, onStop, onAgain, onOpenModels, onClose)
            }
        }
    }
}

private val noLevel = MutableStateFlow(0f)
private val noText = MutableStateFlow("")
private val starting = MutableStateFlow<State>(State.Recording)

@Composable
private fun Recorder(
    dictation: Dictation?,
    prompt: String?,
    onStop: () -> Unit,
    onAgain: () -> Unit,
    onOpenModels: () -> Unit,
    onClose: () -> Unit,
) {
    val state by (dictation?.state ?: starting).collectAsStateWithLifecycle()
    val text by (dictation?.textSoFar ?: noText).collectAsStateWithLifecycle()
    when (val now = state) {
        is Finished.Failed -> Notice(
            text = message(now.problem),
            action = stringResource(if (now.problem == Problem.NO_MODEL) R.string.add_model else R.string.try_again),
            onAction = if (now.problem == Problem.NO_MODEL) onOpenModels else onAgain,
            onClose = onClose,
        )
        Finished.Nothing -> Notice(
            text = stringResource(R.string.nothing_recognized),
            action = stringResource(R.string.try_again),
            onAction = onAgain,
            onClose = onClose,
        )
        else -> {
            val recording = now == State.Recording
            val landscape = LocalWindowInfo.current.containerDpSize.height < 420.dp
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (recording) prompt ?: stringResource(R.string.state_listening) else stringResource(R.string.state_transcribing),
                    Modifier.semantics {
                        heading()
                        // Spoken while recording, it would end up in the text.
                        if (!recording) liveRegion = LiveRegionMode.Polite
                    },
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                )
                // Fixed, so the buttons stay where they are while text arrives.
                Box(
                    Modifier.fillMaxWidth().padding(top = 8.dp).height(if (landscape) 44.dp else 72.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val scroll = rememberScrollState()
                    LaunchedEffect(text, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                    Text(
                        text,
                        Modifier.verticalScroll(scroll),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                Waveform(
                    dictation?.level ?: noLevel,
                    active = recording,
                    Modifier.fillMaxWidth().padding(vertical = 8.dp).height(if (landscape) 32.dp else 48.dp),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RoundButton(R.drawable.ic_close, stringResource(R.string.cancel), onClose)
                    RecordButton(
                        recording = recording,
                        busy = now == State.Transcribing,
                        size = if (landscape) 64.dp else 88.dp,
                        onClick = onStop,
                    )
                    Spacer(Modifier.size(56.dp))
                }
            }
        }
    }
}

/** A message with one thing to do about it. */
@Composable
private fun Notice(text: String, action: String, onAction: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AppIcon(R.drawable.ic_mic_off, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            text,
            Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClose, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.close)) }
            Button(onAction, Modifier.heightIn(min = 48.dp)) { Text(action) }
        }
    }
}
