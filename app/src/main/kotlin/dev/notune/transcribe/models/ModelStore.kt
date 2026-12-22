package dev.notune.transcribe.models

import android.content.Context
import androidx.core.content.edit
import dev.notune.transcribe.BuildConfig
import dev.notune.transcribe.R
import dev.notune.transcribe.engine.Cpu
import dev.notune.transcribe.engine.EmbeddedFile
import dev.notune.transcribe.engine.ModelInfo
import dev.notune.transcribe.engine.Native
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** [file] is null for the model inside the app. [version] changes when a file is replaced. */
data class InstalledModel(val id: String, val title: String, val file: File?, val size: Long, val version: Long)

/** The models on this phone and which one is in use. */
class ModelStore(private val context: Context) {
    private val folder = File(context.noBackupFilesDir, "models").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("models", Context.MODE_PRIVATE)

    val included: InstalledModel? =
        if (BuildConfig.INCLUDES_MODEL) InstalledModel(INCLUDED_ID, INCLUDED_TITLE, null, includedSize(), 0) else null

    private val _models = MutableStateFlow(list())
    val models: StateFlow<List<InstalledModel>> = _models

    private val _selectedId = MutableStateFlow(prefs.getString(SELECTED, null))

    /** The id of the model in use, or null when there is none. */
    val selectedId = MutableStateFlow(selected()?.id)

    /** The chosen model, or the best replacement when it is gone. */
    fun selected(): InstalledModel? {
        val all = _models.value
        return all.firstOrNull { it.id == _selectedId.value } ?: all.firstOrNull()
    }

    fun select(id: String) {
        _selectedId.value = id
        prefs.edit { putString(SELECTED, id) }
        selectedId.value = selected()?.id
    }

    /** Where an import may write; the name never clashes with an installed model. */
    fun newPartFile(): File = File.createTempFile("import", ".part", folder)

    fun find(fileName: String): InstalledModel? = _models.value.firstOrNull { it.id == idFor(fileName) }

    /** Make a checked file a model of the app. Replaces a model of the same name in one step. */
    fun install(part: File, fileName: String): InstalledModel {
        val target = File(folder, idFor(fileName))
        check(part.renameTo(target)) { "Cannot store the model" }
        refresh()
        return _models.value.first { it.file == target }
    }

    /** Moves the models of an older version here and keeps its choice. */
    fun adopt(from: File, chosen: String?) {
        for (file in from.listFiles { file -> file.name.endsWith(SUFFIX, ignoreCase = true) }.orEmpty()) {
            val target = File(folder, idFor(file.name))
            if (!target.exists()) file.renameTo(target)
        }
        refresh()
        if (chosen != null && find(chosen) != null) select(idFor(chosen))
    }

    fun delete(model: InstalledModel) {
        model.file?.delete()
        refresh()
    }

    private fun refresh() {
        _models.value = list()
        selectedId.value = selected()?.id
    }

    private fun list(): List<InstalledModel> {
        val imported = folder.listFiles { file -> file.name.endsWith(SUFFIX) }.orEmpty()
            .map { InstalledModel(it.name, titleOf(it.name), it, it.length(), it.lastModified()) }
            .sortedBy { it.title.lowercase() }
        return listOfNotNull(included) + imported
    }

    private fun includedSize(): Long =
        runCatching { context.assets.openFd(INCLUDED_ASSET).use { it.length } }.getOrDefault(0)

    /** Languages and abilities of a model, read from its header. */
    suspend fun info(model: InstalledModel): ModelInfo? = withContext(Dispatchers.IO) {
        infoCache[model.id to model.version] ?: runCatching {
            Cpu.prepare(context)
            val fields = if (model.file == null) {
                EmbeddedFile.open(context, INCLUDED_ASSET).use { Native.inspect(it.path, IntArray(1)) }
            } else {
                Native.inspect(model.file.path, IntArray(1))
            }
            fields?.let(ModelInfo::parse)?.also { infoCache[model.id to model.version] = it }
        }.getOrNull()
    }

    private val infoCache = java.util.concurrent.ConcurrentHashMap<Pair<String, Long>, ModelInfo>()

    // ---- Protection against a model that kills the app ----

    /** Notes on disk that [model] is loading, so the next start knows if the app died there. */
    fun <T> guardLoading(model: InstalledModel, load: () -> T): T {
        if (model.file == null) return load()
        prefs.edit(commit = true) { putString(LOADING, model.id) }
        try {
            return load()
        } finally {
            prefs.edit(commit = true) { remove(LOADING).remove(DEATHS) }
        }
    }

    /**
     * Call once at start. Returns the model that ended the app while it was
     * loading twice in a row, after switching to another one.
     */
    fun takeDeadlyModel(): InstalledModel? {
        val id = prefs.getString(LOADING, null) ?: return null
        val deaths = prefs.getInt(DEATHS, 0) + 1
        prefs.edit { remove(LOADING).putInt(DEATHS, deaths) }
        val model = _models.value.firstOrNull { it.id == id }
        if (deaths < 2 || model == null || selected() != model) return null
        prefs.edit { remove(DEATHS) }
        val other = _models.value.firstOrNull { it != model } ?: return null
        select(other.id)
        return model
    }

    /** Remove what an interrupted import left behind. */
    fun removeLeftovers() {
        folder.listFiles { file -> file.name.endsWith(".part") }?.forEach(File::delete)
    }

    /** The file name, tidied up: "whisper-small-Q8_0.gguf" is "whisper-small". */
    fun titleOf(fileName: String): String {
        val name = fileName.removeSuffix(SUFFIX)
        return Catalog.byFileName(fileName)?.title ?: name.ifEmpty { context.getString(R.string.model_unnamed) }
    }

    companion object {
        const val INCLUDED_ID = "included"
        const val INCLUDED_ASSET = "model/included.gguf"
        const val INCLUDED_TITLE = "Parakeet Ultra"
        private const val SUFFIX = ".gguf"
        private const val SELECTED = "selected"
        private const val LOADING = "loading"
        private const val DEATHS = "deaths"

        fun idFor(fileName: String): String =
            fileName.substringAfterLast('/').removeSuffix(SUFFIX).replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").take(100).trim() + SUFFIX
    }
}
