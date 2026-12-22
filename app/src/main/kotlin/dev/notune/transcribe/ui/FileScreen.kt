package dev.notune.transcribe.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.R
import dev.notune.transcribe.app
import dev.notune.transcribe.dictation.Clipboard
import dev.notune.transcribe.files.Transcript
import dev.notune.transcribe.files.Transcript.Status
import java.io.IOException

@Composable
fun FileScreen(activity: MainActivity) {
    val files = activity.app.files
    val transcript by files.transcript.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file -> if (file != null) activity.openFile(file) }
    val pick: () -> Unit = {
        try {
            picker.launch(arrayOf("audio/*", "video/*"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.not_on_this_device, Toast.LENGTH_LONG).show()
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { target ->
        if (target != null) save(activity, target, files.transcript.value)
    }

    ScreenFrame(stringResource(R.string.file), activity::back) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = ScreenPadding, end = ScreenPadding,
                top = padding.calculateTopPadding() + ScreenPadding, bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val now = transcript
            item {
                if (now == null) {
                    Intro(pick)
                } else {
                    Head(
                        now,
                        onCancel = files::cancel,
                        onCopy = { Clipboard.copy(activity, now.text) },
                        onSave = { saver.launch(now.name.substringBeforeLast('.').ifEmpty { "text" } + ".txt") },
                        onShare = { share(activity, now) },
                        onAnother = pick,
                        onDiscard = files::dismiss,
                        onModels = { activity.open(MainActivity.SCREEN_MODELS) },
                    )
                }
            }
            if (now != null) {
                itemsIndexed(now.paragraphs) { _, paragraph ->
                    SelectionContainer(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 4.dp)) {
                        Text(paragraph, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }

    activity.waitingFile?.let { waiting ->
        AlertDialog(
            onDismissRequest = { activity.waitingFile = null },
            title = { Text(stringResource(R.string.file_busy_title)) },
            text = { Text(stringResource(R.string.file_busy_text)) },
            confirmButton = { TextButton({ activity.transcribe(waiting) }) { Text(stringResource(R.string.file_busy_start)) } },
            dismissButton = { TextButton({ activity.waitingFile = null }) { Text(stringResource(R.string.file_busy_keep)) } },
        )
    }
}

@Composable
private fun Intro(onPick: () -> Unit) = SectionCard(Modifier.widthIn(max = 640.dp)) {
    Column(Modifier.padding(20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.file_intro), style = MaterialTheme.typography.bodyLarge)
        IconTextButton(stringResource(R.string.file_choose), R.drawable.ic_audio_file, onPick)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Head(
    transcript: Transcript,
    onCancel: () -> Unit,
    onCopy: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onAnother: () -> Unit,
    onDiscard: () -> Unit,
    onModels: () -> Unit,
) = SectionCard(Modifier.widthIn(max = 640.dp)) {
    Column(Modifier.padding(20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(transcript.name, style = MaterialTheme.typography.titleMedium)
        val empty = transcript.paragraphs.isEmpty()
        Text(
            stringResource(
                when (transcript.status) {
                    Status.PREPARING -> R.string.file_preparing
                    Status.RUNNING -> R.string.file_transcribing
                    Status.DONE -> if (empty) R.string.nothing_recognized else R.string.file_done
                    Status.CANCELLED -> R.string.file_cancelled
                    Status.INTERRUPTED -> R.string.file_interrupted
                    Status.NO_SOUND -> R.string.file_no_sound
                    Status.UNREADABLE -> if (empty) R.string.file_unreadable else R.string.file_unreadable_later
                    Status.NO_MODEL -> R.string.problem_no_model
                    Status.FAILED -> R.string.problem_recognition
                },
            ),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (transcript.running) {
            if (transcript.progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator({ transcript.progress }, Modifier.fillMaxWidth())
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!empty) IconTextButton(stringResource(R.string.copy), R.drawable.ic_content_copy, onCopy)
            if (transcript.running) {
                TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
            } else {
                if (!empty) {
                    TextButton(onSave) { Text(stringResource(R.string.save)) }
                    TextButton(onShare) { Text(stringResource(R.string.share)) }
                }
                if (transcript.status == Status.NO_MODEL) TextButton(onModels) { Text(stringResource(R.string.add_model)) }
                TextButton(onAnother) { Text(stringResource(R.string.file_another)) }
                TextButton(onDiscard) { Text(stringResource(R.string.discard)) }
            }
        }
    }
}

private fun save(activity: MainActivity, target: Uri, transcript: Transcript?) {
    val saved = try {
        activity.contentResolver.openOutputStream(target, "wt")?.use { it.write(transcript?.text.orEmpty().toByteArray()) } != null
    } catch (_: IOException) {
        false
    }
    Toast.makeText(activity, if (saved) R.string.saved else R.string.not_saved, Toast.LENGTH_SHORT).show()
}

private fun share(activity: MainActivity, transcript: Transcript) {
    val text = transcript.text
    if (text.length > 100_000) {  // more than Android passes between apps
        Toast.makeText(activity, R.string.too_long_to_share, Toast.LENGTH_LONG).show()
        return
    }
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_TITLE, transcript.name)
    activity.startActivity(Intent.createChooser(send, null))
}
