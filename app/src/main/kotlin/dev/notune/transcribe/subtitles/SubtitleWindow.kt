package dev.notune.transcribe.subtitles

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.R
import dev.notune.transcribe.ui.AppIcon
import dev.notune.transcribe.ui.AppTheme
import kotlinx.coroutines.flow.StateFlow

/** The movable box with the subtitles. Always dark, because it lies on videos. */
@Composable
internal fun SubtitleWindow(
    captions: LiveCaptions,
    hint: StateFlow<Int?>,
    lineCount: StateFlow<Int>,
    onMove: (Float) -> Unit,
    onMoved: () -> Unit,
    onClose: () -> Unit,
) = AppTheme(dark = true) {
    val text by captions.text.collectAsStateWithLifecycle()
    val failed by captions.failed.collectAsStateWithLifecycle()
    val hintText by hint.collectAsStateWithLifecycle()
    val lines by lineCount.collectAsStateWithLifecycle()
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    val step = with(LocalDensity.current) { 80.dp.toPx() }

    // Simple line breaks: more text at the end never moves the words before it.
    val style = TextStyle(
        fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.Medium,
        lineBreak = LineBreak.Simple, hyphens = Hyphens.None, color = MaterialTheme.colorScheme.onSurface,
    )
    val height = with(LocalDensity.current) { (style.lineHeight * lines).toDp() }

    Surface(
        Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = onMoved, onDragCancel = onMoved) { change, drag ->
                    change.consume()
                    onMove(drag.y)
                }
            },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp)
                    .height(height)
                    .clipToBounds()
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(up) { onMove(-step); onMoved(); true },
                            CustomAccessibilityAction(down) { onMove(step); onMoved(); true },
                        )
                    },
                contentAlignment = Alignment.BottomStart,
            ) {
                val message = when {
                    failed -> stringResource(R.string.problem_model)
                    // Old text would look as if the subtitles had stopped working.
                    text.isEmpty() || hintText == R.string.subtitles_blocked -> stringResource(hintText ?: R.string.subtitles_listening)
                    else -> null
                }
                if (message != null) {
                    Text(message, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(
                        text,
                        Modifier.fillMaxWidth().wrapContentHeight(Alignment.Bottom, unbounded = true),
                        style = style,
                        onTextLayout = { layout ->
                            // Drop whole lines only, so the remaining ones keep their shape.
                            if (layout.lineCount > lines + 20) captions.forget(layout.getLineStart(layout.lineCount - lines - 4))
                        },
                    )
                }
            }
            val close = stringResource(R.string.stop_subtitles)
            Surface(onClose, Modifier.size(48.dp).semantics { contentDescription = close }, color = Color.Transparent) {
                Box(contentAlignment = Alignment.Center) { AppIcon(R.drawable.ic_close) }
            }
        }
    }
}
