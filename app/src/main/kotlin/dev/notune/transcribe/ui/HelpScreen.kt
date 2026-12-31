package dev.notune.transcribe.ui

import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.notune.transcribe.BuildConfig
import dev.notune.transcribe.R

@Composable
fun HelpScreen(activity: MainActivity) = ScrollScreen(stringResource(R.string.help), activity::back) {
    SectionCard {
        SectionTitle(stringResource(R.string.help_keyboards))
        Topic(R.string.help_open_keyboards_title, R.string.help_open_keyboards)
        Topic(R.string.help_gboard_title, R.string.help_gboard)
        Topic(R.string.help_swiftkey_title, R.string.help_swiftkey)
        ListRow(
            stringResource(R.string.voice_keyboard_turn_on), icon = R.drawable.ic_keyboard,
            onClick = { activity.openSystem(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
        )
    }
    SectionCard {
        SectionTitle(stringResource(R.string.voice_keyboard))
        Topic(R.string.help_slide_title, R.string.help_slide)
        Topic(R.string.help_switch_title, R.string.help_switch)
    }
    SectionCard {
        SectionTitle(stringResource(R.string.help_apps))
        Topic(R.string.help_panel_title, R.string.help_panel)
        Topic(R.string.help_service_title, R.string.help_service)
        ListRow(
            stringResource(R.string.voice_input_settings), icon = R.drawable.ic_settings,
            onClick = { activity.openSystem(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) },
        )
    }
    SectionCard {
        SectionTitle(stringResource(R.string.help_questions))
        Topic(R.string.help_kept_title, R.string.help_kept)
        Topic(R.string.help_wrong_language_title, R.string.help_wrong_language)
        Topic(R.string.help_slow_title, R.string.help_slow)
        Topic(R.string.help_subtitles_title, R.string.help_subtitles)
    }
}

@Composable
private fun Topic(@StringRes title: Int, @StringRes text: Int) =
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

private class Work(val name: String, val by: String, val license: String, val url: String)

private val works = listOf(
    Work("transcribe.cpp, ggml", "transcribe.cpp authors, ggml authors", "MIT", "https://github.com/handy-computer/transcribe.cpp"),
    Work("Parakeet Ultra", "Moondream, NVIDIA", "CC-BY-4.0", "https://huggingface.co/moondream/parakeet-ultra"),
    Work("Silero VAD", "Silero Team", "MIT", "https://github.com/snakers4/silero-vad"),
    Work("VoxLingua107 ECAPA (on request)", "SpeechBrain", "Apache-2.0", "https://huggingface.co/handy-computer/lang-id-voxlingua107-ecapa-gguf"),
    Work("AndroidX, Jetpack Compose", "The Android Open Source Project", "Apache-2.0", "https://developer.android.com/jetpack/androidx"),
    Work("Kotlin, kotlinx.coroutines", "JetBrains", "Apache-2.0", "https://github.com/Kotlin/kotlinx.coroutines"),
    Work("Material Symbols", "Google", "Apache-2.0", "https://fonts.google.com/icons"),
)

@Composable
fun AboutScreen(activity: MainActivity) = ScrollScreen(stringResource(R.string.about), activity::back) {
    SectionCard {
        ListRow(stringResource(R.string.app_name), supporting = stringResource(R.string.version, BuildConfig.VERSION_NAME))
        ListRow(stringResource(R.string.privacy), icon = R.drawable.ic_lock, supporting = stringResource(R.string.privacy_text))
    }
    SectionCard {
        SectionTitle(stringResource(R.string.licenses))
        for (work in works) {
            // The bundled Parakeet file differs from the published one; its license wants that said.
            val note = if (work.license == "CC-BY-4.0") if (BuildConfig.INCLUDES_MODEL) "\n" + stringResource(R.string.model_changed) else "" else ""
            ListRow(work.name, supporting = work.by + " · " + work.license + note, onClick = { activity.openInBrowser(work.url) })
        }
        ListRow(stringResource(R.string.license_texts), icon = R.drawable.ic_info, onClick = { activity.open(MainActivity.SCREEN_LICENSES) })
    }
}

/** The texts that the licenses want to travel with the app, one block after another. */
@Composable
fun LicensesScreen(activity: MainActivity) = ScreenFrame(stringResource(R.string.license_texts), activity::back) { padding ->
    val blocks = remember { activity.assets.open("licenses.txt").bufferedReader().readText().split("\n\n").filter { it.isNotBlank() } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(ScreenPadding) + padding) {
        items(blocks) { Text(it, Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodySmall) }
    }
}
