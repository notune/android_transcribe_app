package dev.notune.transcribe.ui

import android.content.Intent
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.R
import dev.notune.transcribe.app
import dev.notune.transcribe.dictation.Clipboard

@Composable
fun HomeScreen(activity: MainActivity) {
    val app = activity.app
    val setup = activity.setup
    val problem by app.engine.problem.collectAsStateWithLifecycle()
    val pending by app.pendingText.text.collectAsStateWithLifecycle()
    val models by app.models.models.collectAsStateWithLifecycle()
    val selected by app.models.selectedId.collectAsStateWithLifecycle()
    var tried by rememberSaveable { mutableStateOf<String?>(null) }
    val panel = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        tried = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        activity.refresh()
    }

    ScrollScreen(
        stringResource(R.string.app_name),
        onBack = null,
    ) {
        problem?.let {
            Card(
                icon = R.drawable.ic_error,
                title = stringResource(R.string.model_problem_title, it.title),
                text = stringResource(R.string.model_problem_text),
                color = MaterialTheme.colorScheme.errorContainer,
                onColor = MaterialTheme.colorScheme.onErrorContainer,
            ) {
                TextButton(app.engine::dismissProblem) { Text(stringResource(R.string.ok), color = MaterialTheme.colorScheme.onErrorContainer) }
            }
        }

        if (setup != null) StatusCard(activity, setup, onTry = { panel.launch(Setup.panel(activity)) })

        tried?.let { text ->
            TextCard(stringResource(R.string.you_said), text) {
                TextButton({ Clipboard.copy(activity, text) }) { Text(stringResource(R.string.copy)) }
                TextButton({ tried = null }) { Text(stringResource(R.string.close)) }
            }
        }
        pending?.let { text ->
            TextCard(stringResource(R.string.pending_title), text) {
                TextButton({ if (Clipboard.copy(activity, text)) app.pendingText.take() }) { Text(stringResource(R.string.copy)) }
                TextButton({ app.pendingText.take() }) { Text(stringResource(R.string.discard)) }
            }
        }

        SectionCard {
            ListRow(
                stringResource(R.string.voice_keyboard),
                icon = R.drawable.ic_keyboard,
                supporting = stringResource(if (setup?.keyboardOn == true) R.string.voice_keyboard_on else R.string.voice_keyboard_off),
                onClick = { activity.openSystem(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
            )
            ListRow(
                stringResource(R.string.subtitles),
                icon = R.drawable.ic_subtitles,
                supporting = stringResource(R.string.subtitles_short),
                onClick = { activity.open(MainActivity.SCREEN_SUBTITLES) },
            )
            ListRow(
                stringResource(R.string.file),
                icon = R.drawable.ic_audio_file,
                supporting = stringResource(R.string.file_short),
                onClick = { activity.open(MainActivity.SCREEN_FILE) },
            )
        }
        SectionCard {
            ListRow(
                stringResource(R.string.model),
                icon = R.drawable.ic_memory,
                supporting = models.firstOrNull { it.id == selected }?.title ?: stringResource(R.string.model_none),
                onClick = { activity.open(MainActivity.SCREEN_MODELS) },
            )
            ListRow(stringResource(R.string.settings), icon = R.drawable.ic_settings, onClick = { activity.open(MainActivity.SCREEN_SETTINGS) })
            ListRow(stringResource(R.string.help), icon = R.drawable.ic_help, onClick = { activity.open(MainActivity.SCREEN_HELP) })
            ListRow(stringResource(R.string.about), icon = R.drawable.ic_info, onClick = { activity.open(MainActivity.SCREEN_ABOUT) })
        }
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(R.drawable.ic_lock, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.privacy_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Says at a glance whether voice input works, or what to do next. */
@Composable
private fun StatusCard(activity: MainActivity, setup: Setup, onTry: () -> Unit) {
    val color = MaterialTheme.colorScheme.primaryContainer
    val onColor = MaterialTheme.colorScheme.onPrimaryContainer
    when (setup.missing.firstOrNull()) {
        null -> Card(R.drawable.ic_check, stringResource(R.string.ready_title), stringResource(R.string.ready_text), color, onColor) {
            IconTextButton(stringResource(R.string.try_it), R.drawable.ic_mic, onTry)
        }
        SetupStep.MICROPHONE -> Card(R.drawable.ic_mic, stringResource(R.string.step_microphone), stringResource(R.string.step_microphone_text), color, onColor) {
            IconTextButton(stringResource(R.string.allow_microphone), R.drawable.ic_mic, activity::allowMicrophone)
        }
        SetupStep.MODEL -> Card(R.drawable.ic_memory, stringResource(R.string.step_model), stringResource(R.string.step_model_text), color, onColor) {
            IconTextButton(stringResource(R.string.add_model), R.drawable.ic_add, { activity.open(MainActivity.SCREEN_MODELS) })
        }
        SetupStep.DEFAULT -> {
            val other = setup.otherDefault
            val name = other?.let { appName(activity, it) }
            Card(
                R.drawable.ic_mic, stringResource(R.string.step_default),
                if (name != null) stringResource(R.string.step_default_other, name) else stringResource(R.string.step_default_text), color, onColor,
            ) {
                if (other != null) {
                    IconTextButton(stringResource(R.string.open_app_info, name!!), R.drawable.ic_open_in_new, { activity.openAppSettings(other) })
                } else {
                    // Android itself asks which app to use, now and for good.
                    IconTextButton(stringResource(R.string.choose_app), R.drawable.ic_check, {
                        activity.openSystem(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH))
                    })
                }
                TextButton(onTry) { Text(stringResource(R.string.try_it), color = onColor) }
                TextButton({
                    activity.app.settings.defaultSkipped.value = true
                    activity.refresh()
                }) { Text(stringResource(R.string.not_now), color = onColor) }
            }
        }
    }
}

private fun appName(activity: MainActivity, packageName: String): String = runCatching {
    activity.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
}.getOrDefault(packageName)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Card(icon: Int, title: String, text: String, color: Color, onColor: Color, actions: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = color, contentColor = onColor) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppIcon(icon, modifier = Modifier.size(36.dp))
            Text(
                title,
                Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(text, style = MaterialTheme.typography.bodyLarge)
            FlowRow(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) { actions() }
        }
    }
}

/** Text that belongs to the user, with something to do with it. */
@Composable
private fun TextCard(title: String, text: String, actions: @Composable () -> Unit) = SectionCard {
    SectionTitle(title)
    SelectionContainer(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
    }
    Row(Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) { actions() }
}
