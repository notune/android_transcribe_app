package dev.notune.transcribe.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.R
import dev.notune.transcribe.app
import dev.notune.transcribe.subtitles.SubtitleService

@Composable
fun SubtitlesScreen(activity: MainActivity) = ScrollScreen(stringResource(R.string.subtitles), activity::back) {
    if (Build.VERSION.SDK_INT < 29) {
        SectionCard { Text(stringResource(R.string.subtitles_too_old), Modifier.padding(20.dp, 12.dp), style = MaterialTheme.typography.bodyLarge) }
        return@ScrollScreen
    }
    val running by SubtitleService.running.collectAsStateWithLifecycle()
    val failed by SubtitleService.failed.collectAsStateWithLifecycle()
    activity.setup  // read again whenever the user comes back from the settings

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) SubtitleService.start(activity, data)
    }
    val askConsent = {
        val manager = activity.getSystemService(MediaProjectionManager::class.java)
        consent.launch(
            // Everything the phone plays, not a single app.
            if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else manager.createScreenCaptureIntent(),
        )
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        activity.refresh()
        if (granted[Manifest.permission.RECORD_AUDIO] != false) askConsent()
    }

    SectionCard {
        Column(Modifier.padding(20.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val mayOverlay = Settings.canDrawOverlays(activity)
            Text(stringResource(R.string.subtitles_intro), style = MaterialTheme.typography.bodyLarge)
            if (failed) Text(stringResource(R.string.subtitles_failed), color = MaterialTheme.colorScheme.error)
            when {
                running -> IconTextButton(stringResource(R.string.stop_subtitles), R.drawable.ic_stop, { SubtitleService.stop(activity) })
                SetupStep.MODEL in activity.setup?.missing.orEmpty() -> {
                    Text(stringResource(R.string.problem_no_model))
                    IconTextButton(stringResource(R.string.add_model), R.drawable.ic_add, { activity.open(MainActivity.SCREEN_MODELS) })
                }
                !mayOverlay -> {
                    Text(stringResource(R.string.subtitles_overlay), style = MaterialTheme.typography.bodyMedium)
                    IconTextButton(stringResource(R.string.subtitles_allow_overlay), R.drawable.ic_open_in_new, {
                        activity.openSystem(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", activity.packageName, null)))
                    })
                }
                else -> {
                    Text(stringResource(R.string.subtitles_consent), style = MaterialTheme.typography.bodyMedium)
                    IconTextButton(stringResource(R.string.start_subtitles), R.drawable.ic_subtitles, {
                        val wanted = buildList {
                            if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        if (wanted.isEmpty()) askConsent() else permissions.launch(wanted.toTypedArray())
                    })
                }
            }
        }
    }
    SectionCard { SubtitleLength(activity.app.settings) }
}
