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

    /**
     * The language to tell the model, or null to let it find out.
     *
     * The user's setting comes first. Without one, a model that cannot detect
     * the language gets the best guess from [hints] (the asking app, then the
     * languages of the phone).
     */
    fun resolve(info: ModelInfo, setting: String, hints: List<String>): String? {
        if (setting != AUTOMATIC) find(info, setting)?.let { return it }
        if (info.detectsLanguage || info.languages.size < 2) return null
        return hints.firstNotNullOfOrNull { find(info, it) } ?: find(info, "en") ?: info.languages.first()
    }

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
