package dev.notune.transcribe.engine

/** What a model file says about itself. */
data class ModelInfo(
    val architecture: String,
    val variant: String,
    val languages: List<String>,
    val recognizesSpeech: Boolean,
    val detectsLanguage: Boolean,
    val translates: Boolean,
    val streams: Boolean,
) {
    /** Parakeet finds the language itself and takes no hint, so the user's choice has no effect on it. */
    val ignoresLanguage: Boolean
        get() = languages.size > 1 && (architecture.contains("parakeet", ignoreCase = true) || variant.contains("parakeet", ignoreCase = true))

    companion object {
        /** Fields in the order of describe() in native.cpp. */
        internal fun parse(fields: Array<String>): ModelInfo {
            val flags = fields[5]
            val targets = fields[6].split(',').filter { it.isNotEmpty() }
            return ModelInfo(
                architecture = fields[0],
                variant = fields[1].ifEmpty { fields[2] },
                languages = fields[3].split(',').filter { it.isNotEmpty() },
                recognizesSpeech = 'a' in flags,
                detectsLanguage = 'd' in flags,
                translates = 't' in flags && (targets.isEmpty() || "en" in targets),
                streams = 's' in flags,
            )
        }
    }
}

object LanguageChoice {
    const val AUTOMATIC = "auto"

    /** Most languages the user can tick. */
    const val MAX = 3

    /** The model's own codes for the languages the user ticked, without duplicates, at most [MAX]. */
    fun candidates(info: ModelInfo, setting: List<String>): List<String> =
        setting.mapNotNull { find(info, it) }.distinct().take(MAX)

    /**
     * The language to tell the model, or null to let it find out.
     *
     * One ticked language is used as it is. With several, [lastDetected] is the
     * best guess when nothing was detected, then the first of them. Without any, a model that cannot detect the
     * language gets the best guess from [hints] (the asking app, then the
     * languages of the phone).
     */
    fun resolve(info: ModelInfo, setting: List<String>, hints: List<String>, lastDetected: String? = null): String? {
        val candidates = candidates(info, setting)
        if (candidates.size == 1) return candidates.first()
        if (candidates.size > 1) {
            // Always one of them, so that the model never strays to a language that was not chosen.
            return candidates.firstOrNull { it == lastDetected } ?: candidates.first()
        }
        if (info.detectsLanguage || info.languages.size < 2) return null
        return hints.firstNotNullOfOrNull { find(info, it) } ?: find(info, "en") ?: info.languages.first()
    }

    /** Settings are stored as "de,en". An empty text, and the old "auto", mean automatic. */
    fun parse(stored: String?): List<String> =
        stored.orEmpty().split(',').map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(AUTOMATIC, ignoreCase = true) }
            .distinct().take(MAX)

    /** The model's own code for a language tag: "de-AT" finds "de-AT", "de" or "de-DE". */
    fun find(info: ModelInfo, tag: String): String? {
        val wanted = tag.replace('_', '-')
        val base = base(wanted)
        return info.languages.firstOrNull { it.equals(wanted, ignoreCase = true) }
            ?: info.languages.firstOrNull { it.equals(base, ignoreCase = true) }
            ?: info.languages.firstOrNull { base(it).equals(base, ignoreCase = true) }
    }

    fun base(tag: String): String = tag.substringBefore('-').substringBefore('_').lowercase()
}
