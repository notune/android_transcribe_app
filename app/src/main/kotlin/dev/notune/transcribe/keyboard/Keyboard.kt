package dev.notune.transcribe.keyboard

import android.content.res.Configuration
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.Window
import android.view.inputmethod.EditorInfo
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.indication
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.R
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.dictation.Dictation.State
import dev.notune.transcribe.keyboard.KeyboardState.Key
import dev.notune.transcribe.ui.AppIcon
import dev.notune.transcribe.ui.AppTheme
import dev.notune.transcribe.ui.RecordButton
import dev.notune.transcribe.ui.Waveform
import dev.notune.transcribe.ui.isAppDark
import dev.notune.transcribe.ui.message
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private val idle = MutableStateFlow<State?>(null)

/** What a key does when the finger slides to the side instead of tapping. */
internal class KeySlide(
    val step: Dp,
    val onBegin: () -> Unit,
    /** Steps to the right, negative to the left. Returns whether they changed anything. */
    val onSteps: (Int) -> Boolean,
    /** With false when the slide was broken off, for example by an incoming call. */
    val onEnd: (Boolean) -> Unit,
    val onlyLeft: Boolean = false,
)

@Composable
internal fun Keyboard(
    state: KeyboardState,
    window: Window?,
    onRecord: () -> Unit,
    onCancel: () -> Unit,
    onSwitch: () -> Unit,
    onSpace: () -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onPunctuation: (String) -> Unit,
    onMarkChosen: (String) -> Unit,
    spaceSlide: KeySlide,
    backspaceSlide: KeySlide,
    onInsertPending: () -> Unit,
    onDismissPending: () -> Unit,
    onFix: () -> Unit,
) = AppTheme {
    val dictation by state.dictation.collectAsStateWithLifecycle()
    val now by (dictation?.state ?: idle).collectAsStateWithLifecycle()
    val pending by state.pending.collectAsStateWithLifecycle()
    val missing by state.missing.collectAsStateWithLifecycle()
    val action by state.enterAction.collectAsStateWithLifecycle()
    val pointed by state.pointed.collectAsStateWithLifecycle()
    val leaving by state.leaving.collectAsStateWithLifecycle()
    val punctuation by state.punctuation.collectAsStateWithLifecycle()
    val marksOpen by state.marksOpen.collectAsStateWithLifecycle()
    val mark by state.mark.collectAsStateWithLifecycle()
    val recording = now == State.Recording
    val busy = now == State.Transcribing

    state.press = { key ->
        when (key) {
            Key.OFFER -> if (missing != null) onFix() else onInsertPending()
            Key.CANCEL -> onCancel()
            Key.RECORD -> onRecord()
            Key.BACKSPACE -> onBackspace()
            Key.SWITCH -> onSwitch()
            Key.SPACE -> onSpace()
            Key.ENTER -> onEnter()
            Key.PUNCTUATION -> onPunctuation(mark)
        }
    }

    val background = MaterialTheme.colorScheme.surfaceContainer
    val dark = isAppDark()
    val view = LocalView.current
    SideEffect {
        if (window == null) return@SideEffect
        @Suppress("DEPRECATION")
        window.navigationBarColor = background.toArgb()
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !dark
    }

    // The keys are symbols; only the status line grows with the text size, up to what fits.
    val density = LocalDensity.current
    val limited = Density(density.density, density.fontScale.coerceAtMost(1.6f))
    val statusHeight = (48 * limited.fontScale).coerceAtLeast(48f).dp

    @Composable
    fun KeyFor(key: Key, @DrawableRes icon: Int, label: String, modifier: Modifier, enabled: Boolean = true, accent: Boolean = false) =
        KeyButton(
            state, key, KeyFace.Icon(icon), label, modifier, enabled, accent, highlighted = pointed == key,
            slide = when (key) {
                Key.SPACE -> spaceSlide
                Key.BACKSPACE -> backspaceSlide
                else -> null
            },
        )

    val punctuationLabel = stringResource(R.string.key_punctuation)
    val moreLabel = stringResource(R.string.key_more_punctuation)

    @Composable
    fun Punctuation(modifier: Modifier) = KeyButton(
        state, Key.PUNCTUATION, KeyFace.Symbol(mark), punctuationLabel, modifier, enabled = true, accent = false,
        highlighted = pointed == Key.PUNCTUATION, slide = null,
        hold = KeyHold(moreLabel) { state.marksOpen.value = true },
    )

    @Composable
    fun Status(modifier: Modifier) = StatusLine(
        dictation, now, leaving != null, pending, missing, highlighted = pointed == Key.OFFER, onInsertPending, onDismissPending, onFix, modifier,
    )

    @Composable
    fun Record(size: Dp) = Box(
        Modifier.size(size + 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (pointed == Key.RECORD) {
            Surface(
                Modifier.fillMaxSize(), shape = RoundedCornerShape(50), color = Color.Transparent,
                border = BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface),
            ) {}
        }
        RecordButton(recording, busy, size, onRecord)
    }

    val cancelLabel = stringResource(R.string.cancel)
    val backspaceLabel = stringResource(R.string.key_backspace)
    val switchLabel = stringResource(R.string.key_switch)
    val spaceLabel = stringResource(R.string.key_space)
    val enterLabel = stringResource(enterLabel(action))
    val enterIcon = enterIcon(action)

    CompositionLocalProvider(LocalDensity provides limited) {
        Surface(Modifier.fillMaxWidth(), color = background) {
            Box(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                contentAlignment = Alignment.TopCenter,
            ) {
                if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    Row(
                        Modifier.widthIn(max = 900.dp).fillMaxWidth().padding(8.dp).height(statusHeight + 72.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(0.16f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            KeyFor(Key.CANCEL, R.drawable.ic_close, cancelLabel, Modifier.weight(1f).fillMaxWidth(), enabled = recording || busy)
                            KeyFor(Key.SWITCH, R.drawable.ic_keyboard, switchLabel, Modifier.weight(1f).fillMaxWidth())
                        }
                        Column(Modifier.weight(0.5f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Status(Modifier.height(statusHeight).fillMaxWidth())
                            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                KeyFor(Key.SPACE, R.drawable.ic_space_bar, spaceLabel, Modifier.weight(1f).fillMaxHeight())
                                if (punctuation) Punctuation(Modifier.width(72.dp).fillMaxHeight())
                            }
                        }
                        Record(88.dp)
                        Column(Modifier.weight(0.16f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            KeyFor(Key.BACKSPACE, R.drawable.ic_backspace, backspaceLabel, Modifier.weight(1f).fillMaxWidth())
                            KeyFor(Key.ENTER, enterIcon, enterLabel, Modifier.weight(1f).fillMaxWidth(), accent = true)
                        }
                    }
                } else {
                    Column(
                        Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Status(Modifier.height(statusHeight).fillMaxWidth())
                        Row(
                            Modifier.fillMaxWidth().height(112.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            KeyFor(Key.CANCEL, R.drawable.ic_close, cancelLabel, Modifier.size(72.dp, 56.dp), enabled = recording || busy)
                            Record(96.dp)
                            KeyFor(Key.BACKSPACE, R.drawable.ic_backspace, backspaceLabel, Modifier.size(72.dp, 56.dp))
                        }
                        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KeyFor(Key.SWITCH, R.drawable.ic_keyboard, switchLabel, Modifier.size(72.dp, 56.dp))
                            KeyFor(Key.SPACE, R.drawable.ic_space_bar, spaceLabel, Modifier.weight(1f).fillMaxHeight())
                            if (punctuation) Punctuation(Modifier.size(72.dp, 56.dp))
                            KeyFor(Key.ENTER, enterIcon, enterLabel, Modifier.size(72.dp, 56.dp), accent = true)
                        }
                    }
                }
                if (marksOpen && punctuation) {
                    Marks(
                        current = mark,
                        onMark = {
                            state.marksOpen.value = false
                            onMarkChosen(it)
                            onPunctuation(it)
                        },
                        onClose = { state.marksOpen.value = false },
                        Modifier.matchParentSize(),
                    )
                }
            }
        }
    }
}

/** What a key shows. */
private sealed interface KeyFace {
    class Icon(@DrawableRes val id: Int) : KeyFace
    class Symbol(val text: String) : KeyFace
}

/** What a key does when held, instead of repeating or sliding. */
private class KeyHold(val label: String, val action: () -> Unit)

/**
 * The punctuation marks that holding the punctuation key opens, over the keys.
 * They stay until one is tapped, or the user taps beside them. The one the key has now is marked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Marks(current: String, onMark: (String) -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val view = LocalView.current
    // The keyboard is low when the phone lies on its side, so the rows are longer there.
    val perRow = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 11 else 8
    val closeLabel = stringResource(R.string.cancel)
    Box(
        modifier
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .semantics { onClick(closeLabel) { onClose(); true } },
        contentAlignment = Alignment.BottomEnd,
    ) {
        Surface(
            Modifier.padding(8.dp).widthIn(max = 48.dp * perRow + 16.dp)
                .pointerInput(Unit) { detectTapGestures {} },  // a tap between the marks does not close them
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 6.dp,
        ) {
            FlowRow(Modifier.padding(8.dp), maxItemsInEachRow = perRow) {
                for (mark in MARKS) {
                    Surface(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onMark(mark)
                        },
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = if (mark == current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(mark, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
        }
    }
}

/** Behind holding the punctuation key. Picking one makes it the mark of the key. */
private val MARKS = listOf(".", ",", "?", "!", "'", "\"", ":", ";", "-", "…", "(", ")", "@", "#", "&", "/", "%", "*", "+", "_", "|", "•")

@Composable
private fun StatusLine(
    dictation: Dictation?,
    now: State?,
    leaving: Boolean,
    pending: String?,
    missing: KeyboardState.Missing?,
    highlighted: Boolean,
    onInsertPending: () -> Unit,
    onDismissPending: () -> Unit,
    onFix: () -> Unit,
    modifier: Modifier,
) = Box(modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
    when {
        now == State.Recording && dictation != null -> Waveform(dictation.level, active = true, Modifier.widthIn(max = 420.dp).fillMaxSize())
        now == State.Transcribing -> Message(stringResource(if (leaving) R.string.state_leaving else R.string.state_transcribing))
        pending != null -> Offer(
            stringResource(R.string.insert_pending, pending.replace('\n', ' ')), highlighted, onInsertPending, onDismissPending,
        )
        missing == KeyboardState.Missing.MICROPHONE -> Offer(stringResource(R.string.allow_microphone), highlighted, onFix)
        missing == KeyboardState.Missing.MODEL -> Offer(stringResource(R.string.add_model), highlighted, onFix)
        now is Finished.Failed ->
            Message(message(now.problem) + if (now.canRetry) " " + stringResource(R.string.tap_to_try_again) else "", announce = true)
        now == Finished.Nothing -> Message(stringResource(R.string.nothing_recognized), announce = true)
        else -> Message(stringResource(R.string.tap_to_speak))
    }
}

@Composable
private fun Message(text: String, announce: Boolean = false) = Text(
    text,
    if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)

/** Something to tap in the status line, for example text that is still waiting. */
@Composable
private fun Offer(text: String, highlighted: Boolean, onClick: () -> Unit, onDismiss: (() -> Unit)? = null) = Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.secondaryContainer,
    border = if (highlighted) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick, Modifier.weight(1f, fill = false)) {
            Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        if (onDismiss != null) {
            val label = stringResource(R.string.discard)
            Surface(onDismiss, Modifier.size(48.dp).semantics { contentDescription = label }, color = Color.Transparent) {
                Box(contentAlignment = Alignment.Center) { AppIcon(R.drawable.ic_close, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}

/** A key. With a [slide], it also repeats while held. */
@Composable
private fun KeyButton(
    state: KeyboardState,
    key: Key,
    face: KeyFace,
    label: String,
    modifier: Modifier,
    enabled: Boolean,
    accent: Boolean,
    highlighted: Boolean,
    slide: KeySlide?,
    hold: KeyHold? = null,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val interactions = remember { MutableInteractionSource() }
    val isEnabled by rememberUpdatedState(enabled)
    fun down(at: Offset) = PressInteraction.Press(at).also {
        interactions.tryEmit(it)
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
    Surface(
        modifier
            .alpha(if (enabled) 1f else 0.38f)
            .semantics {
                role = Role.Button
                contentDescription = label
                if (!enabled) disabled()
                onClick {
                    if (isEnabled) state.press(key)
                    isEnabled
                }
                if (hold != null) {
                    onLongClick(hold.label) {
                        if (isEnabled) hold.action()
                        isEnabled
                    }
                }
            }
            // Next to the edge of the screen, a slide would otherwise be the gesture for going back.
            .then(if (slide != null) Modifier.systemGestureExclusion() else Modifier)
            .pointerInput(key) {
                if (slide != null) {
                    detectTapHoldOrSlide(
                        slide, scope,
                        onDown = ::down,
                        onPress = { state.press(key) },
                        onStep = {
                            if (Build.VERSION.SDK_INT >= 27) view.performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)
                        },
                        onUp = { interactions.tryEmit(PressInteraction.Release(it)) },
                        releases = { state.releases },
                    )
                } else if (hold != null) {
                    detectTapGestures(
                        onPress = { offset ->
                            if (!isEnabled) return@detectTapGestures
                            val press = down(offset)
                            tryAwaitRelease()
                            interactions.tryEmit(PressInteraction.Release(press))
                        },
                        onTap = { if (isEnabled) state.press(key) },
                        onLongPress = {
                            if (isEnabled) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                hold.action()
                            }
                        },
                    )
                } else {
                    detectTapGestures(
                        onPress = { offset ->
                            if (!isEnabled) return@detectTapGestures
                            val press = down(offset)
                            if (tryAwaitRelease() && isEnabled) state.press(key)
                            interactions.tryEmit(PressInteraction.Release(press))
                        },
                    )
                }
            },
        shape = RoundedCornerShape(16.dp),
        color = if (accent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (accent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        border = if (highlighted) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else null,
    ) {
        Box(Modifier.fillMaxSize().indication(interactions, ripple()), contentAlignment = Alignment.Center) {
            when (face) {
                is KeyFace.Icon -> AppIcon(face.id)
                is KeyFace.Symbol -> Text(face.text, style = MaterialTheme.typography.headlineSmall)
            }
        }
    }
}

/**
 * For the keys that do three things: a tap presses once, holding repeats, and
 * a finger that moves to the side slides. So a press only counts when the
 * finger is up again, or a slide would begin with a space or a lost letter.
 */
private suspend fun PointerInputScope.detectTapHoldOrSlide(
    slide: KeySlide,
    scope: CoroutineScope,
    onDown: (Offset) -> PressInteraction.Press,
    onPress: () -> Unit,
    onStep: () -> Unit,
    onUp: (PressInteraction.Press) -> Unit,
    releases: () -> Int,
) = awaitEachGesture {
    val down = awaitFirstDown()
    val press = onDown(down.position)
    var held = false
    var moved = 0f
    val turn = releases()
    val holding = scope.launch {
        delay(REPEAT_AFTER)
        if (abs(moved) >= viewConfiguration.touchSlop) return@launch  // a slow slide, not a hold
        held = true
        while (releases() == turn) {
            onPress()
            delay(REPEAT_EVERY)
        }
    }
    var sliding = false
    var origin = 0f
    var steps = 0
    var completed = false
    try {
        while (true) {
            val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
            if (finger == null || finger.isConsumed || releases() != turn) break  // broken off
            if (!finger.pressed) {
                completed = true
                break
            }
            finger.consume()
            if (held) continue
            moved = finger.position.x - down.position.x
            if (!sliding && (if (slide.onlyLeft) -moved else abs(moved)) >= SLIDE_AFTER.toPx()) {
                sliding = true
                holding.cancel()
                origin = down.position.x + sign(moved) * (SLIDE_AFTER - slide.step).toPx()  // this is the first step
                slide.onBegin()
            }
            if (sliding) {
                val now = ((finger.position.x - origin) / slide.step.toPx()).toInt()
                if (now != steps && slide.onSteps(now - steps)) onStep()
                steps = now
            }
        }
    } finally {
        holding.cancel()
        if (sliding) slide.onEnd(completed) else if (completed && !held) onPress()
        onUp(press)
    }
}

/** Fingers tremble; a tap that moves less than this is still a tap. */
private val SLIDE_AFTER = 16.dp

private const val REPEAT_AFTER = 400L
private const val REPEAT_EVERY = 50L

@DrawableRes
private fun enterIcon(action: Int?): Int = when (action) {
    null -> R.drawable.ic_keyboard_return
    EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_search
    EditorInfo.IME_ACTION_SEND -> R.drawable.ic_send
    EditorInfo.IME_ACTION_DONE -> R.drawable.ic_check
    EditorInfo.IME_ACTION_PREVIOUS -> R.drawable.ic_arrow_back
    else -> R.drawable.ic_arrow_forward
}

private fun enterLabel(action: Int?): Int = when (action) {
    null -> R.string.key_new_line
    EditorInfo.IME_ACTION_SEARCH -> R.string.key_search
    EditorInfo.IME_ACTION_SEND -> R.string.key_send
    EditorInfo.IME_ACTION_DONE -> R.string.key_done
    EditorInfo.IME_ACTION_PREVIOUS -> R.string.key_previous
    EditorInfo.IME_ACTION_NEXT -> R.string.key_next
    else -> R.string.key_go
}
