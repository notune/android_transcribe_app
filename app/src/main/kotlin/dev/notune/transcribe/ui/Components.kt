package dev.notune.transcribe.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.notune.transcribe.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@Composable
fun AppIcon(@DrawableRes icon: Int, modifier: Modifier = Modifier, description: String? = null, tint: Color = LocalContentColor.current) =
    Icon(painterResource(icon), description, modifier, tint)

/**
 * The level display: loudness of the last seconds as bars, newest at the end.
 * It is the motif of the app icon.
 */
@Composable
fun Waveform(level: StateFlow<Float>, active: Boolean, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, bars: Int = 36) {
    val heights = remember(bars) { FloatArray(bars) }
    val tick = remember { mutableIntStateOf(0) }
    val strength by animateFloatAsState(if (active) 1f else 0.35f, tween(300), label = "strength")
    LaunchedEffect(active, bars) {
        if (!active) return@LaunchedEffect
        var peak = 0f
        while (true) {
            // Rises at once and falls slowly, so the bars look calm.
            repeat(3) {
                peak = maxOf(peak, level.value)
                delay(20)
            }
            heights.copyInto(heights, 0, 1)
            heights[bars - 1] = peak
            peak = level.value
            tick.intValue++
        }
    }
    Canvas(modifier.clearAndSetSemantics { }) {
        tick.intValue
        val step = size.width / bars
        val width = (step * 0.55f).coerceAtLeast(2f)
        for (i in 0 until bars) {
            val height = (size.height * heights[i]).coerceAtLeast(width)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * step + (step - width) / 2, (size.height - height) / 2),
                size = Size(width, height),
                cornerRadius = CornerRadius(width / 2),
                alpha = strength * (0.35f + 0.65f * (i + 1) / bars),
            )
        }
    }
}

/** A card with a title, one of the building blocks of all screens. */
@Composable
fun SectionCard(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = color) {
        Column(Modifier.padding(vertical = 8.dp), content = content)
    }
}

/** One line of a card: icon, text, and something at the end. Grows with large text. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    @DrawableRes icon: Int? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    val content = @Composable {
        Row(
            Modifier.heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                AppIcon(icon, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (supporting != null) {
                    Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(16.dp))
                trailing()
            } else if (onClick != null) {
                AppIcon(R.drawable.ic_chevron_right, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (onClick != null) {
        Surface(onClick, modifier.fillMaxWidth().semantics { role = Role.Button }, color = Color.Transparent, content = content)
    } else {
        Surface(modifier.fillMaxWidth(), color = Color.Transparent, content = content)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
)

@Composable
fun IconTextButton(text: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    Button(onClick, modifier.heightIn(min = 48.dp), enabled, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        AppIcon(icon, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text)
    }

val ScreenPadding: Dp = 16.dp
val ScreenArrangement: Arrangement.Vertical = Arrangement.spacedBy(16.dp)
