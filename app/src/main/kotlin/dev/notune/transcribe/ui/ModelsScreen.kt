package dev.notune.transcribe.ui

import android.content.ActivityNotFoundException
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.R
import dev.notune.transcribe.app
import dev.notune.transcribe.engine.LanguageChoice
import dev.notune.transcribe.engine.ModelInfo
import dev.notune.transcribe.models.Catalog
import dev.notune.transcribe.models.CatalogModel
import dev.notune.transcribe.models.InstalledModel
import dev.notune.transcribe.models.LanguageDetection
import dev.notune.transcribe.models.ModelImport
import dev.notune.transcribe.models.ModelStore
import dev.notune.transcribe.models.SpeedTest
import java.util.Locale

private const val COLLECTION = "https://huggingface.co/handy-computer/collections"

@Composable
fun ModelsScreen(activity: MainActivity) {
    val app = activity.app
    val models by app.models.models.collectAsStateWithLifecycle()
    val selectedId by app.models.selectedId.collectAsStateWithLifecycle()
    val import by app.modelImport.state.collectAsStateWithLifecycle()
    val selected = models.firstOrNull { it.id == selectedId }
    val info by produceState<ModelInfo?>(null, selected) { value = selected?.let { app.models.info(it) } }
    var deleting by remember { mutableStateOf<InstalledModel?>(null) }
    var choosingLanguage by rememberSaveable { mutableStateOf(false) }
    var removingDetector by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) app.modelImport.start(file)
    }
    val pick = {
        try {
            picker.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.not_on_this_device, Toast.LENGTH_LONG).show()
        }
    }

    // The result of an import is old news when the user comes back later.
    DisposableEffect(Unit) { onDispose { if (!activity.isChangingConfigurations) app.modelImport.dismiss() } }

    ScrollScreen(stringResource(R.string.model), activity::back) {
        if (models.isEmpty()) {
            SectionCard(color = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.first_model_title), style = MaterialTheme.typography.titleLarge)
                    for (step in listOf(R.string.first_model_1, R.string.first_model_2, R.string.first_model_3)) {
                        Text(stringResource(step), style = MaterialTheme.typography.bodyLarge)
                    }
                    IconTextButton(
                        stringResource(R.string.download_named, Catalog.models[0].title), R.drawable.ic_open_in_new,
                        { activity.openInBrowser(Catalog.models[0].url) },
                    )
                }
            }
        }

        SectionCard {
            if (models.isNotEmpty()) SectionTitle(stringResource(R.string.models_installed))
            Column(Modifier.selectableGroup()) {
                for (model in models) {
                    ModelRow(model, model == selected, onSelect = {
                        app.models.select(model.id)
                        app.modelImport.dismiss()
                        app.speedTest.reset()
                        app.engine.warmUp()
                    }, onDelete = { deleting = model })
                }
            }
            ImportRow(app.modelImport, import, onPick = pick)
        }

        if (selected != null) {
            val setting by app.settings.languages.flow.collectAsStateWithLifecycle()
            val detectorPresent by app.detector.present.collectAsStateWithLifecycle()
            val translate by app.settings.translate.flow.collectAsStateWithLifecycle()
            SectionCard {
                SectionTitle(stringResource(R.string.language))
                val automatic = stringResource(R.string.language_automatic)
                val locale = currentLocale()
                val shown = info?.let { LanguageChoice.candidates(it, setting) }.orEmpty()
                ListRow(
                    stringResource(R.string.spoken_language),
                    icon = R.drawable.ic_language,
                    supporting = when {
                        info?.languages?.size == 1 -> languageName(info!!.languages[0])
                        shown.isNotEmpty() -> shown.joinToString(", ") { languageName(it, locale) }
                        else -> automatic
                    },
                    onClick = if ((info?.languages?.size ?: 0) > 1) ({ choosingLanguage = true }) else null,
                )
                if (info?.ignoresLanguage == true) {
                    Text(
                        stringResource(R.string.language_ignored),
                        Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                    )
                }
                if (shown.size > 1) {
                    if (detectorPresent) {
                        ListRow(
                            stringResource(R.string.detection), icon = R.drawable.ic_language,
                            supporting = stringResource(R.string.detection_ready), onClick = { removingDetector = true },
                        )
                    } else {
                        ListRow(
                            stringResource(R.string.detection), icon = R.drawable.ic_open_in_new,
                            supporting = stringResource(R.string.detection_missing, size(LanguageDetection.SIZE)),
                            onClick = { activity.openInBrowser(LanguageDetection.URL) },
                        )
                    }
                }
                if (info?.translates == true) {
                    SwitchRow(
                        stringResource(R.string.translate), stringResource(R.string.translate_text), R.drawable.ic_translate, translate,
                    ) { app.settings.translate.value = it }
                }
            }
            SpeedCard(app.speedTest)
        }

        SectionCard {
            SectionTitle(stringResource(R.string.models_recommended))
            Text(
                stringResource(R.string.models_recommended_text),
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (model in Catalog.models) {
                val present = models.any { it.id == model.fileName || (it.id == ModelStore.INCLUDED_ID && it.title == model.title) }
                CatalogRow(model, present) { activity.openInBrowser(model.url) }
            }
            ListRow(
                stringResource(R.string.models_more), icon = R.drawable.ic_open_in_new,
                supporting = stringResource(R.string.models_more_text), onClick = { activity.openInBrowser(COLLECTION) },
            )
        }
    }

    (import as? ModelImport.State.AskToReplace)?.let { question ->
        AlertDialog(
            onDismissRequest = app.modelImport::dismiss,
            title = { Text(stringResource(R.string.replace_title, question.title)) },
            text = { Text(stringResource(R.string.replace_text)) },
            confirmButton = { TextButton(app.modelImport::replace) { Text(stringResource(R.string.replace)) } },
            dismissButton = { TextButton(app.modelImport::dismiss) { Text(stringResource(R.string.cancel)) } },
        )
    }
    deleting?.let { model ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_title, model.title)) },
            text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = {
                TextButton({
                    app.models.delete(model)
                    app.modelImport.dismiss()
                    app.speedTest.reset()
                    deleting = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (removingDetector) {
        AlertDialog(
            onDismissRequest = { removingDetector = false },
            title = { Text(stringResource(R.string.detection_remove_title)) },
            text = { Text(stringResource(R.string.detection_remove_text)) },
            confirmButton = {
                TextButton({
                    app.detector.delete()
                    removingDetector = false
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ removingDetector = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (choosingLanguage) {
        val current by app.settings.languages.flow.collectAsStateWithLifecycle()
        val detectorPresent by app.detector.present.collectAsStateWithLifecycle()
        info?.let {
            LanguageDialog(
                it, current, detectorPresent, onChange = { app.settings.languages.value = it },
                onDownload = { activity.openInBrowser(LanguageDetection.URL) },
            ) { choosingLanguage = false }
        }
    }
}

@Composable
private fun size(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
private fun ModelRow(model: InstalledModel, selected: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    val details = listOfNotNull(
        if (model.file == null) stringResource(R.string.model_included) else null,
        if (model.size > 0) size(model.size) else null,
    ).joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 64.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(start = 20.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected, onClick = null)
            Column(Modifier.padding(start = 20.dp)) {
                Text(model.title, style = MaterialTheme.typography.bodyLarge)
                Text(details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (model.file != null) {
            IconButton(onDelete) { AppIcon(R.drawable.ic_delete, description = stringResource(R.string.delete_named, model.title)) }
        }
        Spacer(Modifier.width(8.dp))
    }
}

/** The way in for a model file, and how far it got. */
@Composable
private fun ImportRow(import: ModelImport, state: ModelImport.State, onPick: () -> Unit) {
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    when (state) {
        is ModelImport.State.Copying -> Working(stringResource(R.string.import_copying, state.title), state.progress, import::cancel)
        is ModelImport.State.Checking -> Working(stringResource(R.string.import_checking, state.title), -1f, import::cancel)
        is ModelImport.State.Done -> {
            ListRow(stringResource(R.string.import_done, state.title), live, icon = R.drawable.ic_check)
            ListRow(stringResource(R.string.import_model), icon = R.drawable.ic_add, onClick = onPick)
        }
        is ModelImport.State.Failed -> {
            ListRow(
                stringResource(
                    when (state.problem) {
                        ModelImport.Problem.CANNOT_READ -> R.string.import_cannot_read
                        ModelImport.Problem.NO_SPACE -> R.string.import_no_space
                        ModelImport.Problem.NOT_A_MODEL -> R.string.import_not_a_model
                        ModelImport.Problem.INCOMPLETE -> R.string.import_incomplete
                        ModelImport.Problem.NO_SPEECH_MODEL -> R.string.import_no_speech_model
                        ModelImport.Problem.DOES_NOT_RUN -> R.string.import_does_not_run
                    },
                ),
                live,
                icon = R.drawable.ic_error,
                supporting = if (state.problem == ModelImport.Problem.NO_SPACE) stringResource(R.string.import_free_space, size(state.missingBytes)) else null,
            )
            ListRow(stringResource(R.string.import_model), icon = R.drawable.ic_add, onClick = onPick)
        }
        else -> ListRow(
            stringResource(R.string.import_model), icon = R.drawable.ic_add,
            supporting = stringResource(R.string.import_model_text), onClick = onPick,
        )
    }
}

@Composable
private fun Working(text: String, progress: Float, onCancel: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
        TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun SpeedCard(test: SpeedTest) {
    val state by test.state.collectAsStateWithLifecycle()
    SectionCard {
        val now = state
        ListRow(
            stringResource(R.string.speed_test),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            icon = R.drawable.ic_speed,
            supporting = when (now) {
                SpeedTest.State.Idle -> stringResource(R.string.speed_test_text)
                SpeedTest.State.Running -> stringResource(R.string.speed_test_running)
                is SpeedTest.State.Failed -> message(now.problem)
                is SpeedTest.State.Done -> {
                    val factor = now.audioSeconds / now.seconds.coerceAtLeast(0.01f)
                    stringResource(R.string.speed_test_result, now.audioSeconds, now.seconds, factor) + "\n" +
                        stringResource(if (factor >= 5) R.string.speed_fast else if (factor >= 1.5f) R.string.speed_fine else R.string.speed_slow)
                }
            },
            onClick = if (now == SpeedTest.State.Running) null else test::start,
            trailing = if (now == SpeedTest.State.Running) ({ CircularProgressIndicator(Modifier.size(24.dp)) }) else null,
        )
    }
}

@Composable
private fun CatalogRow(model: CatalogModel, present: Boolean, onDownload: () -> Unit) {
    val languages = if (model.languages.size == 1) {
        languageName(model.languages[0])
    } else {
        pluralStringResource(R.plurals.languages, model.languages.size, model.languages.size)
    }
    var open by rememberSaveable(model.fileName) { mutableStateOf(false) }
    Column {
        ListRow(
            model.title,
            supporting = stringResource(model.strength) + "\n" + size(model.size) + " · " + languages,
            onClick = { open = !open },
            trailing = {
                if (present) {
                    AppIcon(R.drawable.ic_check, description = stringResource(R.string.model_present), tint = MaterialTheme.colorScheme.primary)
                } else {
                    IconButton(onDownload) {
                        AppIcon(R.drawable.ic_download, description = stringResource(R.string.download_named, model.title), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            },
        )
        if (open) {
            val names = model.languages.map { languageName(it) }
            Text(
                names.joinToString(", ") + "\n" + stringResource(R.string.model_license, model.license),
                Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LanguageDialog(
    info: ModelInfo, current: List<String>, detectorPresent: Boolean, onChange: (List<String>) -> Unit, onDownload: () -> Unit, onDismiss: () -> Unit,
) {
    val locale = currentLocale()
    val automatic = stringResource(R.string.language_automatic)
    val automaticText = stringResource(if (info.detectsLanguage) R.string.language_automatic_text else R.string.language_automatic_phone)
    val codes = remember(info, locale) {
        val collator = java.text.Collator.getInstance(locale)
        info.languages.sortedWith { a, b -> collator.compare(languageName(a, locale), languageName(b, locale)) }
    }
    val chosen = LanguageChoice.candidates(info, current)
    val full = chosen.size >= LanguageChoice.MAX
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.spoken_language)) },
        text = {
            LazyColumn {
                if (chosen.isNotEmpty() && !detectorPresent) item {
                    Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                stringResource(R.string.detection_warning, Formatter.formatShortFileSize(LocalContext.current, LanguageDetection.SIZE)),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            TextButton(onDownload) { Text(stringResource(R.string.detection_download)) }
                        }
                    }
                }
                item { Choice(automatic, automaticText, chosen.isEmpty(), Role.RadioButton) { onChange(emptyList()) } }
                items(codes) { code ->
                    val ticked = code in chosen
                    Choice(
                        languageName(code, locale), if (!ticked && full) stringResource(R.string.language_limit, LanguageChoice.MAX) else null,
                        ticked, Role.Checkbox, enabled = ticked || !full,
                    ) { onChange(if (ticked) chosen - code else chosen + code) }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
internal fun Choice(
    text: String, supporting: String?, selected: Boolean, role: Role = Role.RadioButton, enabled: Boolean = true, onClick: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, enabled = enabled, role = role, onClick = onClick).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (role == Role.Checkbox) Checkbox(selected, onCheckedChange = null, enabled = enabled) else RadioButton(selected, onClick = null)
    Column(Modifier.padding(start = 16.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
internal fun languageName(code: String): String = languageName(code, currentLocale())

/** The name of a language in the language of the app, with a capital letter as in any list. */
internal fun languageName(code: String, locale: Locale): String {
    val name = Locale.forLanguageTag(if (code == "jw") "jv" else code).getDisplayName(locale)
    return name.ifEmpty { code }.replaceFirstChar { it.titlecase(locale) }
}
