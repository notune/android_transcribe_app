package dev.notune.transcribe.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/** Lets a service show Compose content in its own window, as activities do. */
class ServiceView : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private var view: ComposeView? = null
    private var languages: LocaleList? = null

    init {
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    /** Animations and updates run only while visible. */
    var visible: Boolean
        get() = registry.currentState == Lifecycle.State.RESUMED
        set(value) {
            if (registry.currentState != Lifecycle.State.DESTROYED) {
                registry.currentState = if (value) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
            }
        }

    /** Compose looks for its owners at the root of the window. */
    fun attachTo(root: View) {
        root.setViewTreeLifecycleOwner(this)
        root.setViewTreeSavedStateRegistryOwner(this)
    }

    /** Makes the view, in the language chosen for this app. A former view is no longer used. */
    fun create(context: Context, content: @Composable () -> Unit): View {
        view?.disposeComposition()
        languages = chosenLanguages(context)
        val localized = languages?.let { context.createConfigurationContext(Configuration().apply { setLocales(it) }) } ?: context
        return ComposeView(localized).apply {
            attachTo(this)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(this@ServiceView))
            setContent(content)
        }.also { view = it }
    }

    /** Whether the user has chosen another language since the view was made. */
    fun isOutdated(context: Context) = view != null && chosenLanguages(context) != languages

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }

    private companion object {
        /** Android applies the language of a single app to its screens, but not to keyboards. */
        fun chosenLanguages(context: Context): LocaleList? =
            if (Build.VERSION.SDK_INT >= 33) context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty } else null
    }
}
