package dev.notune.transcribe.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.R
import dev.notune.transcribe.app
import dev.notune.transcribe.settings.Settings
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(activity: MainActivity) {
    val settings = activity.app.settings
    ScrollScreen(stringResource(R.string.settings), activity::back) {
        SectionCard {
            SectionTitle(stringResource(R.string.settings_recording))
            SwitchRow(stringResource(R.string.stop_after_pause), stringResource(R.string.stop_after_pause_text), null, settings.stopAfterPause)
            SwitchRow(stringResource(R.string.pause_other_audio), stringResource(R.string.pause_other_audio_text), null, settings.pauseOtherAudio)
        }
        SectionCard {
            SectionTitle(stringResource(R.string.voice_keyboard))
            SwitchRow(stringResource(R.string.record_on_open), stringResource(R.string.record_on_open_text), null, settings.recordOnOpen)
            SwitchRow(stringResource(R.string.record_when_hidden), stringResource(R.string.record_when_hidden_text), null, settings.recordWhenHidden)
            SwitchRow(stringResource(R.string.select_inserted), stringResource(R.string.select_inserted_text), null, settings.selectInsertedText)
            SwitchRow(stringResource(R.string.punctuation_key), stringResource(R.string.punctuation_key_text), null, settings.punctuationKey)
        }
        SectionCard {
            SectionTitle(stringResource(R.string.subtitles))
            SubtitleLength(settings)
        }
        SectionCard {
            SectionTitle(stringResource(R.string.appearance))
            val theme by settings.theme.flow.collectAsStateWithLifecycle()
            Column(Modifier.selectableGroup().padding(horizontal = 20.dp)) {
                Choice(stringResource(R.string.theme_system), null, theme == Settings.Theme.SYSTEM) { settings.theme.value = Settings.Theme.SYSTEM }
                Choice(stringResource(R.string.theme_light), null, theme == Settings.Theme.LIGHT) { settings.theme.value = Settings.Theme.LIGHT }
                Choice(stringResource(R.string.theme_dark), null, theme == Settings.Theme.DARK) { settings.theme.value = Settings.Theme.DARK }
            }
        }
    }
}

/** How many lines the subtitles have. */
@Composable
fun SubtitleLength(settings: Settings) {
    val lines by settings.subtitleLines.flow.collectAsStateWithLifecycle()
    val title = stringResource(R.string.subtitle_length)
    val value = pluralStringResource(R.plurals.lines, lines, lines)
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = lines.toFloat(),
            onValueChange = { settings.subtitleLines.value = it.roundToInt() },
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = value
            },
            valueRange = Settings.SUBTITLE_LINES.first.toFloat()..Settings.SUBTITLE_LINES.last.toFloat(),
            steps = Settings.SUBTITLE_LINES.count() - 2,
        )
    }
}

@Composable
private fun SwitchRow(title: String, supporting: String?, @DrawableRes icon: Int?, setting: Settings.Value<Boolean>) {
    val value by setting.flow.collectAsStateWithLifecycle()
    SwitchRow(title, supporting, icon, value) { setting.value = it }
}

@Composable
fun SwitchRow(title: String, supporting: String?, @DrawableRes icon: Int?, checked: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.heightIn(min = 64.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 20.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) {
        AppIcon(icon, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(20.dp))
    }
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.width(16.dp))
    Switch(checked, onCheckedChange = null)
}
