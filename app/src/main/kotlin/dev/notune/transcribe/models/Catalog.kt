package dev.notune.transcribe.models

import androidx.annotation.StringRes
import dev.notune.transcribe.R

/** A model that we know works well, with a direct link to its file. */
data class CatalogModel(
    val title: String,
    private val repository: String,
    val fileName: String,
    /** Size of the file in bytes. Tells a complete download from a broken one. */
    val size: Long,
    val languages: List<String>,
    @StringRes val strength: Int,
    val license: String,
) {
    val url: String get() = "https://huggingface.co/handy-computer/$repository/resolve/main/$fileName"
}

/** The recommended models. The app only links to them; the browser downloads. */
object Catalog {
    private fun languages(codes: String) = codes.split(',')

    val models = listOf(
        CatalogModel(
            "Parakeet Ultra", "parakeet-ultra-gguf", "parakeet-ultra-Q4_K_M.gguf", 486_280_096,
            languages("en,de,fr,es,it,pt,ru,uk,hr,sl,lv,lt,et,fi,sv,da,nl,pl,cs,sk,hu,ro,bg,el,mt"),
            R.string.strength_all_round, "CC-BY-4.0",
        ),
        CatalogModel(
            "Cohere Transcribe 2 Nano", "cohere-transcribe-2.0-nano-gguf", "cohere-transcribe-2.0-nano-Q4_K_M.gguf", 334_728_224,
            languages("en,fr,de,it,es,pt,el,nl,pl,zh,ja,ko,vi,ar"),
            R.string.strength_asian, "Apache-2.0",
        ),
        CatalogModel(
            "Cohere Transcribe 2", "cohere-transcribe-2.0-gguf", "cohere-transcribe-2.0-Q4_K_M.gguf", 1_404_711_296,
            languages("en,fr,de,it,es,pt,el,nl,pl,zh,ja,ko,vi,ar"),
            R.string.strength_accurate, "Apache-2.0",
        ),
        CatalogModel(
            "Nemotron 3.5 Streaming", "nemotron-3.5-asr-streaming-0.6b-gguf", "nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf", 495_831_520,
            languages("en,es,fr,it,pt,nl,de,tr,ru,ar,hi,ja,ko,vi,uk,pl,sv,cs,nb,da,bg,fi,hr,sk,zh,hu,ro,et"),
            R.string.strength_subtitles, "OpenMDW-1.1",
        ),
        CatalogModel(
            "GigaAM Multilingual v2", "gigaam-multilingual-v2-e2e-rnnt-gguf", "gigaam-multilingual-v2-e2e-rnnt-Q4_K_M.gguf", 465_101_952,
            languages("ru,en,kk,ky,uz,be,fr,es,ba,ka,hy,ro,tk,az,tg,de,it,nl,pl,pt,tt"),
            R.string.strength_russian, "MIT",
        ),
        CatalogModel(
            "Canary 1B v2", "canary-1b-v2-gguf", "canary-1b-v2-Q4_K_M.gguf", 735_476_448,
            languages("en,de,fr,es,it,pt,ru,uk,bg,hr,cs,da,nl,et,fi,el,hu,lv,lt,mt,pl,ro,sk,sl,sv"),
            R.string.strength_translation, "CC-BY-4.0",
        ),
        CatalogModel(
            "Whisper Small", "whisper-small-gguf", "whisper-small-Q4_K_M.gguf", 171_630_656,
            languages(
                "en,de,fr,es,it,pt,ru,uk,pl,nl,tr,ar,zh,ja,ko,hi,vi,id,th,sv,da,no,fi,cs,sk,hu,ro,bg,el,hr,sr,sl,he,fa,ur,bn,ta,te," +
                    "af,am,as,az,ba,be,bo,br,bs,ca,cy,et,eu,fo,gl,gu,haw,ha,ht,hy,is,jw,ka,kk,km,kn,la,lb,ln,lo,lt,lv,mg,mi,mk,ml,mn," +
                    "mr,ms,mt,my,ne,nn,oc,pa,ps,sa,sd,si,sn,so,sq,su,sw,tg,tk,tl,tt,uz,yi,yo",
            ),
            R.string.strength_most_languages, "Apache-2.0",
        ),
        CatalogModel(
            "Parakeet 110M", "parakeet-tdt_ctc-110m-gguf", "parakeet-tdt_ctc-110m-Q4_K_M.gguf", 89_989_600,
            languages("en"),
            R.string.strength_small, "CC-BY-4.0",
        ),
    )

    fun byFileName(name: String): CatalogModel? = models.firstOrNull { it.fileName.equals(name, ignoreCase = true) }
}

/**
 * The small model that tells which of the chosen languages is spoken. It is not a
 * speech model: the app keeps it apart, and only links to it like the others.
 * The link names one revision, so size and checksum stay true.
 */
object LanguageDetection {
    const val TITLE = "Language detection"
    const val FILE_NAME = "lang-id-voxlingua107-ecapa-Q8_0.gguf"
    const val SIZE = 26_693_632L
    const val SHA256 = "063e6cb0af3d53085fc7d68356dfde5ecee2ffa7bc79855f7e4ff930081bfe3a"
    private const val REVISION = "e59f0f3847e77723b7d58447ef9456fa0c7e9436"
    const val URL = "https://huggingface.co/handy-computer/lang-id-voxlingua107-ecapa-gguf/resolve/$REVISION/$FILE_NAME"

    /** Whether [name], as a browser saves it, is this model. */
    fun isFile(name: String) = name.equals(FILE_NAME, ignoreCase = true)
}
