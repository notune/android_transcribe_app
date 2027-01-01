package dev.notune.transcribe.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import dev.notune.transcribe.R
import dev.notune.transcribe.app
import kotlinx.coroutines.launch

/** The app itself: setup, models, settings, files and subtitles. */
class MainActivity : ComponentActivity() {
    private var stack by mutableStateOf(listOf(SCREEN_HOME))
    var setup by mutableStateOf<Setup?>(null)
        private set

    /** A file that waits for the user to give up the one in progress. */
    var waitingFile by mutableStateOf<Uri?>(null)

    private val askForMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        setup = Setup.check(this)
        if (!granted && !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)) openAppSettings()
    }
    private val askForNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getStringArrayList(STACK)?.let { stack = it }
        setContent {
            val dark = isAppDark()
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
                enableEdgeToEdge(style, style)
            }
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    BackHandler(stack.size > 1) { back() }
                    val states = rememberSaveableStateHolder()
                    AnimatedContent(stack.last(), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { screen ->
                        states.SaveableStateProvider(screen) {
                            when (screen) {
                                SCREEN_MODELS -> ModelsScreen(this@MainActivity)
                                SCREEN_SETTINGS -> SettingsScreen(this@MainActivity)
                                SCREEN_HELP -> HelpScreen(this@MainActivity)
                                SCREEN_ABOUT -> AboutScreen(this@MainActivity)
                                SCREEN_LICENSES -> LicensesScreen(this@MainActivity)
                                SCREEN_FILE -> FileScreen(this@MainActivity)
                                SCREEN_SUBTITLES -> SubtitlesScreen(this@MainActivity)
                                else -> HomeScreen(this@MainActivity)
                            }
                        }
                    }
                }
            }
        }
        // A model can come or go while the app is open: an import takes a while.
        lifecycleScope.launch { app.models.selectedId.collect { refresh() } }
        // Coming back through the list of recent apps must not do the same thing once more.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::openFile)
            Intent.ACTION_VIEW -> intent.data?.let { if (hasSound(intent.resolveType(this))) openFile(it) else openModel(it) }
            else -> intent.getStringExtra(EXTRA_SCREEN)?.let { if (it in SCREENS) stack = listOf(SCREEN_HOME, it).distinct() }
        }
        if (intent.getBooleanExtra(EXTRA_ASK_MICROPHONE, false)) allowMicrophone()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STACK, ArrayList(stack))
    }

    override fun onStart() {
        super.onStart()
        visible = true
    }

    override fun onResume() {
        super.onResume()
        setup = Setup.check(this)
    }

    override fun onStop() {
        visible = false
        super.onStop()
    }

    // ---- What the screens can ask for ----

    fun open(screen: String) {
        if (stack.last() != screen) stack = stack + screen
    }

    fun back() {
        if (stack.size > 1) stack = stack.dropLast(1)
    }

    fun refresh() {
        setup = Setup.check(this)
    }

    /** Everything else that Android hands over is meant to be a model, see the manifest. */
    private fun hasSound(type: String?) =
        type != null && (type.startsWith("audio/") || type.startsWith("video/") || type == "application/ogg")

    private fun openModel(source: Uri) {
        open(SCREEN_MODELS)
        app.modelImport.start(source)
    }

    fun openFile(source: Uri) {
        open(SCREEN_FILE)
        if (app.files.transcript.value?.running == true) waitingFile = source else transcribe(source)
    }

    fun transcribe(source: Uri) {
        waitingFile = null
        if (Build.VERSION.SDK_INT >= 33) askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        app.files.start(source)
    }

    fun allowMicrophone() = askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)

    fun openAppSettings(packageName: String = this.packageName) =
        openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    fun openAccessibilitySettings() = openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    /** The app has no internet access. The browser does the download. */
    fun openInBrowser(url: String) = openSystem(Intent(Intent.ACTION_VIEW, url.toUri()))

    fun openSystem(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.not_on_this_device, Toast.LENGTH_LONG).show()
        false
    }

    companion object {
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_ASK_MICROPHONE = "microphone"
        const val SCREEN_HOME = "home"
        const val SCREEN_MODELS = "models"
        const val SCREEN_SETTINGS = "settings"
        const val SCREEN_HELP = "help"
        const val SCREEN_ABOUT = "about"
        const val SCREEN_LICENSES = "licenses"
        const val SCREEN_FILE = "file"
        const val SCREEN_SUBTITLES = "subtitles"
        private val SCREENS = setOf(SCREEN_HOME, SCREEN_MODELS, SCREEN_SETTINGS, SCREEN_HELP, SCREEN_ABOUT, SCREEN_LICENSES, SCREEN_FILE, SCREEN_SUBTITLES)
        private const val STACK = "stack"

        /** Whether the user sees the app right now. */
        @Volatile var visible = false
            private set
    }
}
