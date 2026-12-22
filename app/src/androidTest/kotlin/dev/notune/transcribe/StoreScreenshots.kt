package dev.notune.transcribe

import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dev.notune.transcribe.files.AudioDecoder
import dev.notune.transcribe.subtitles.SubtitleService
import dev.notune.transcribe.ui.MainActivity
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Not a test: takes the screenshots for the app stores, of the app at work.
 * Android's speech output says the sentences, and the app writes them down.
 *
 *     adb shell am instrument -w -e class dev.notune.transcribe.StoreScreenshots -e language de-DE ...
 *
 * They end up in /sdcard/Pictures/store/<language>.
 */
class StoreScreenshots {
    private class Words(
        val question: String, val yes: String, val plan: String, val hint: String, val answer: List<String>,
        val video: String, val narrator: String, val interview: String, val talk: List<String>,
    )

    private val words = mapOf(
        "en-US" to Words(
            "Are we still meeting tonight?", "Of course!", "Great! What time is good for you?", "Message",
            listOf("I will be there at seven.", "Shall I bring a cake for everybody, or would you rather have ice cream?"),
            "Wild rivers", "The river winds through the valley for many miles before it finally reaches the sea.",
            "Interview", listOf("When I was a child, my grandmother told us stories every evening.", "We sat in the kitchen, and nobody wanted to go to bed.", "Years later I began to write these stories down, so that they would not be forgotten."),
        ),
        "de-DE" to Words(
            "Treffen wir uns heute Abend?", "Na klar!", "Super! Wann passt es dir?", "Nachricht",
            listOf("Ich bin um sieben Uhr da.", "Soll ich einen Kuchen für alle mitbringen, oder möchtet ihr lieber Eis essen?"),
            "Wilde Flüsse", "Der Fluss schlängelt sich viele Kilometer durch das Tal, bevor er endlich das Meer erreicht.",
            "Interview", listOf("Als ich ein Kind war, erzählte uns meine Großmutter jeden Abend Geschichten.", "Wir saßen in der Küche, und niemand wollte ins Bett gehen.", "Jahre später begann ich, diese Geschichten aufzuschreiben, damit sie nicht vergessen werden."),
        ),
        "es-ES" to Words(
            "¿Nos vemos esta noche?", "¡Claro!", "¡Genial! ¿A qué hora te viene bien?", "Mensaje",
            listOf("Estaré allí a las siete.", "¿Llevo una tarta para todos o preferís comer un helado después de la cena?"),
            "Ríos salvajes", "El río recorre el valle durante muchos kilómetros antes de llegar por fin al mar.",
            "Entrevista", listOf("Cuando era niña, mi abuela nos contaba historias todas las noches.", "Nos sentábamos en la cocina y nadie quería irse a la cama.", "Años después empecé a escribir esas historias para que no se olvidaran."),
        ),
        "fr-FR" to Words(
            "On se voit ce soir ?", "Bien sûr !", "Super ! Quelle heure te convient ?", "Message",
            listOf("Je serai là à sept heures.", "Est-ce que j'apporte un gâteau pour tout le monde, ou vous préférez manger une glace ?"),
            "Rivières sauvages", "La rivière serpente dans la vallée sur de nombreux kilomètres avant d'atteindre enfin la mer.",
            "Entretien", listOf("Quand j'étais enfant, ma grand-mère nous racontait des histoires tous les soirs.", "Nous étions assis dans la cuisine et personne ne voulait aller au lit.", "Des années plus tard, j'ai commencé à écrire ces histoires pour qu'elles ne soient pas oubliées."),
        ),
        "it-IT" to Words(
            "Ci vediamo stasera?", "Certo!", "Benissimo! A che ora ti va bene?", "Messaggio",
            listOf("Arrivo stasera alle sette.", "Porto una torta per tutti, o preferite mangiare un gelato dopo la cena?"),
            "Fiumi selvaggi", "Il fiume attraversa la valle per molti chilometri prima di raggiungere finalmente il mare.",
            "Intervista", listOf("Quando ero bambina, mia nonna ci raccontava delle storie ogni sera.", "Eravamo seduti in cucina e nessuno voleva andare a letto.", "Anni dopo ho cominciato a scrivere queste storie, perché non venissero dimenticate."),
        ),
        "pt-BR" to Words(
            "A gente se encontra hoje à noite?", "Claro!", "Ótimo! Que horas fica bom para você?", "Mensagem",
            listOf("Eu chego às sete horas.", "Levo um bolo para todo mundo ou vocês preferem tomar um sorvete depois do jantar?"),
            "Rios selvagens", "O rio atravessa o vale por muitos quilômetros antes de finalmente chegar ao mar.",
            "Entrevista", listOf("Quando eu era criança, minha avó contava histórias para nós todas as noites.", "Ficávamos sentados na cozinha e ninguém queria ir para a cama.", "Anos depois, comecei a escrever essas histórias para que não fossem esquecidas."),
        ),
        "ru-RU" to Words(
            "Встречаемся сегодня вечером?", "Конечно!", "Отлично! Во сколько тебе удобно?", "Сообщение",
            listOf("Я буду там в семь часов.", "Мне принести торт для всех, или вы хотите поесть мороженое после ужина?"),
            "Дикие реки", "Река много километров течёт по долине, прежде чем наконец достигает моря.",
            "Интервью", listOf("Когда я была маленькой, бабушка каждый вечер рассказывала нам истории.", "Мы сидели на кухне, и никто не хотел идти спать.", "Много лет спустя я начала записывать эти истории, чтобы их не забыли."),
        ),
    )

    private val language = InstrumentationRegistry.getArguments().getString("language")
    private val folder = File(Phone.context.cacheDir, "store").apply { mkdirs() }

    @Test fun takeAll() {
        assumeTrue("only on request", language != null)
        val words = words.getValue(language!!)
        val answer = words.answer.map(::say)
        val narrator = say(words.narrator)
        val talk = words.talk.map(::say)

        Phone.shell("cmd locale set-app-locales ${Phone.context.packageName} --user 0 --locales $language")
        Phone.reset()
        Phone.onMain { Phone.app.settings.defaultSkipped.value = true }
        Phone.shell("ime enable ${Phone.keyboard}")
        Phone.shell("ime set ${Phone.keyboard}")
        Thread.sleep(1000)
        val chat = { scene { putExtra("chat", arrayOf(words.question, words.yes, words.plan)).putExtra("hint", words.hint) } }

        // 1: the panel, in the middle of the second sentence
        chat()
        Phone.listen(Speech(answer[0] + Speech.silence(1f) + answer[1] + Speech.silence(1f) + answer[1], 1f))
        Phone.context.startActivity(
            Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).setPackage(Phone.context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        Phone.waitUntil("both sentences") { Phone.isShown(words.answer[1].trimEnd('?', ' ').takeLast(6)) }
        Thread.sleep(900)
        shoot(1)
        Phone.device.pressBack()

        // 2: the keyboard, with the first sentence written and the second on its way
        chat()
        Phone.listen(Speech(answer[0], 2f))
        Phone.find(words.hint).click()
        Phone.device.wait(Until.hasObject(By.res("android", "inputArea")), 1500)
        Thread.sleep(800)
        Phone.onMain { Phone.app.settings.stopAfterPause.value = true }
        record()
        Phone.waitUntil("the sentence in the field", 40) { Phone.isShown(words.answer[0].take(6)) }
        Phone.onMain { Phone.app.settings.stopAfterPause.value = false }
        Phone.listen(Speech(answer[1], 1f))
        Thread.sleep(600)
        record()
        Thread.sleep(3200)
        shoot(2)
        Phone.find(appText(R.string.cancel)).click()
        Phone.device.pressBack()

        // 3: subtitles for a video
        Phone.shell("appops set ${Phone.context.packageName} SYSTEM_ALERT_WINDOW allow")
        Phone.shell("pm grant ${Phone.context.packageName} android.permission.POST_NOTIFICATIONS")
        open(MainActivity.SCREEN_SUBTITLES)
        Phone.find(appText(R.string.start_subtitles)).click()
        Phone.device.wait(Until.findObject(By.text(Pattern.compile("Start now|Start|Share screen|Start recording", Pattern.CASE_INSENSITIVE)).pkg("com.android.systemui")), 10_000).click()
        Phone.waitUntil("subtitles run") { SubtitleService.running.value }
        scene { putExtra("title", words.video) }
        val player = MediaPlayer()
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        player.setDataSource(File(folder, "${words.narrator.hashCode()}.wav").path)
        player.prepare()
        player.start()
        Thread.sleep(player.duration + 3500L)
        shoot(3)
        player.release()
        SubtitleService.stop(Phone.context)

        // 4: an interview
        val pcm = talk[0] + Speech.silence(0.7f) + talk[1] + Speech.silence(2.6f) + talk[2]
        val recording = File(folder, words.interview + ".wav").also { it.writeBytes(wav(pcm)) }
        open(MainActivity.SCREEN_FILE)
        Phone.onMain { Phone.app.files.start(Uri.fromFile(recording)) }
        Phone.waitUntil("the text", 60) { Phone.app.files.transcript.value?.running == false }
        Thread.sleep(1200)
        shoot(4)
        Phone.onMain { Phone.app.files.dismiss() }

        open(MainActivity.SCREEN_MODELS)
        Thread.sleep(1500)
        shoot(5)
        open(MainActivity.SCREEN_HOME)
        Thread.sleep(1500)
        shoot(6)
        Phone.shell("cmd locale set-app-locales ${Phone.context.packageName} --user 0 --locales ")
    }

    private fun appText(id: Int): String {
        val configuration = android.content.res.Configuration().apply { setLocale(Locale.forLanguageTag(language!!)) }
        return Phone.context.createConfigurationContext(configuration).getString(id)
    }

    private fun record() = Phone.find(appText(R.string.record)).click()

    private fun scene(extras: Intent.() -> Unit) {
        Phone.context.startActivity(
            Intent().setClassName(Phone.context, "dev.notune.transcribe.SceneActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).apply(extras),
        )
        Thread.sleep(1800)
    }

    private fun open(screen: String) {
        Phone.context.startActivity(
            Intent(Phone.context, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, screen)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        Thread.sleep(1200)
    }

    private fun shoot(number: Int) {
        Phone.shell("mkdir -p /sdcard/Pictures/store/$language")
        Phone.shell("screencap -p /sdcard/Pictures/store/$language/$number.png")
    }

    /** Lets Android say it, and returns 16 kHz sound. */
    private fun say(text: String): ShortArray {
        val file = File(folder, "${text.hashCode()}.wav")
        val ready = CountDownLatch(1)
        val tts = TextToSpeech(Phone.context) { ready.countDown() }
        check(ready.await(20, TimeUnit.SECONDS))
        val result = tts.setLanguage(Locale.forLanguageTag(language!!))
        check(result >= TextToSpeech.LANG_AVAILABLE) { "no voice for $language: $result" }
        val done = CountDownLatch(1)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = done.countDown()
            @Deprecated("Deprecated in Java") override fun onError(id: String?) = done.countDown()
        })
        tts.synthesizeToFile(text, Bundle(), file, "x")
        check(done.await(60, TimeUnit.SECONDS)) { "speech output takes too long" }
        tts.shutdown()
        return AudioDecoder { it.setDataSource(file.path) }.use { decoder ->
            generateSequence { decoder.read() }.flatMap { part -> part.asSequence().map { (it * 32767).toInt().toShort() } }.toList().toShortArray()
        }
    }

    private fun wav(pcm: ShortArray): ByteArray {
        val size = pcm.size * 2
        val out = java.nio.ByteBuffer.allocate(44 + size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16_000).putInt(32_000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        for (sample in pcm) out.putShort(sample)
        return out.array()
    }
}
