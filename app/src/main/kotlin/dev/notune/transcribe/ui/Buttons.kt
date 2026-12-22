package dev.notune.transcribe.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.notune.transcribe.R
import dev.notune.transcribe.dictation.Dictation.Problem

/** The large button that starts and stops a recording. Its size never changes. */
@Composable
fun RecordButton(recording: Boolean, busy: Boolean, size: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (busy) R.string.state_transcribing else if (recording) R.string.stop_recording else R.string.record)
    val corner by animateDpAsState(if (recording) size * 0.32f else size / 2, label = "corner")
    val color by animateColorAsState(
        if (busy) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primary, label = "color",
    )
    Surface(
        onClick = onClick,
        enabled = !busy,
        modifier = modifier.size(size).semantics {
            role = Role.Button
            contentDescription = label
        },
        shape = RoundedCornerShape(corner),
        color = color,
        contentColor = if (busy) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimary,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(size * 0.45f), color = MaterialTheme.colorScheme.onSecondaryContainer)
            } else {
                AppIcon(if (recording) R.drawable.ic_stop else R.drawable.ic_mic, modifier = Modifier.size(size * 0.45f))
            }
        }
    }
}

@Composable
fun RoundButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(56.dp).alpha(if (enabled) 1f else 0.38f).semantics {
            role = Role.Button
            contentDescription = label
        },
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AppIcon(icon) }
    }

/** What went wrong, and what to do about it, in the words of the user. */
@Composable
fun message(problem: Problem): String = stringResource(
    when (problem) {
        Problem.MICROPHONE -> R.string.problem_microphone
        Problem.MICROPHONE_SILENT -> R.string.problem_microphone_silent
        Problem.NO_MODEL -> R.string.problem_no_model
        Problem.MODEL -> R.string.problem_model
        Problem.RECOGNITION -> R.string.problem_recognition
    },
)
