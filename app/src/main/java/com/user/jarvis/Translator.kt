package com.user.jarvis

import android.content.Context
import android.speech.tts.TextToSpeech
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Перевод на лету (нужен интернет): «как по-английски где вокзал», «переведи на немецкий доброе утро».
 * Перевод показывается в чате и произносится голосом нужного языка, если он есть на телефоне.
 */
object Translator {

    private class Lang(val prefix: String, val code: String, val name: String)

    private val langs = listOf(
        Lang("английск", "en", "английский"),
        Lang("немецк", "de", "немецкий"),
        Lang("француз", "fr", "французский"),
        Lang("испанск", "es", "испанский"),
        Lang("итальянск", "it", "итальянский"),
        Lang("турецк", "tr", "турецкий"),
        Lang("азербайджанск", "az", "азербайджанский"),
        Lang("китайск", "zh-CN", "китайский"),
        Lang("арабск", "ar", "арабский"),
        Lang("польск", "pl", "польский"),
        Lang("украинск", "uk", "украинский"),
        Lang("японск", "ja", "японский"),
        Lang("корейск", "ko", "корейский"),
        Lang("португальск", "pt", "португальский"),
        Lang("русск", "ru", "русский")
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var sysTts: TextToSpeech? = null

    private fun langOf(word: String): Lang? = langs.firstOrNull { word.startsWith(it.prefix) }

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.replace('-', ' ').replace(Regex("\\s+"), " ").trim()

        var lang: Lang? = null
        var text: String? = null

        val how = Regex("^как по (\\S+) (?:будет |сказать |звучит )?(.+)$").find(l)
        if (how != null) {
            lang = langOf(how.groupValues[1]) ?: return null
            text = how.groupValues[2]
        }

        if (lang == null) {
            val tr = Regex("^(?:переведи|перевести|переведите)(?: мне)?(?: на (\\S+))? (.+)$").find(l) ?: return null
            var body = tr.groupValues[2]
            val first = tr.groupValues[1]
            if (first.isNotEmpty()) {
                lang = langOf(first)
            }
            if (lang == null) {
                val tail = Regex("^(.+) на (\\S+)$").find(body)
                if (tail != null) {
                    lang = langOf(tail.groupValues[2])
                    if (lang != null) body = tail.groupValues[1]
                }
            }
            if (lang == null) return "На какой язык перевести, сэр?"
            text = body
        }

        val target = lang ?: return null
        val source = text?.trim().orEmpty()
        if (source.isEmpty()) return null

        translate(context, source, target, rude)
        return if (rude) "Секунду, перевожу." else "Секунду, перевожу, сэр."
    }

    private fun translate(context: Context, source: String, lang: Lang, rude: Boolean) {
        val app = context.applicationContext
        Thread {
            try {
                val pair = if (lang.code == "ru") "Autodetect|ru" else "ru|${lang.code}"
                val url = "https://api.mymemory.translated.net/get?q=" +
                    URLEncoder.encode(source, "UTF-8") + "&langpair=" + URLEncoder.encode(pair, "UTF-8")
                val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").get().build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful || body.isBlank()) throw IllegalStateException("HTTP ${resp.code}")
                    val raw = JSONObject(body).getJSONObject("responseData").getString("translatedText")
                    val translated = android.text.Html.fromHtml(raw, android.text.Html.FROM_HTML_MODE_LEGACY)
                        .toString().trim()
                    if (translated.isEmpty()) throw IllegalStateException("пусто")
                    JarvisCore.reportResult(true)
                    JarvisCore.postChat("«$source» → ${lang.name}: $translated")
                    speakTranslation(app, translated, lang)
                }
            } catch (e: java.io.IOException) {
                JarvisCore.reportResult(false)
                JarvisCore.speakQuick(
                    if (rude) "Для перевода нужен интернет." else "Для перевода нужен интернет, сэр."
                )
            } catch (e: Throwable) {
                CrashLogger.log("ОШИБКА ПЕРЕВОДА", e)
                JarvisCore.reportResult(false)
                JarvisCore.speakQuick("Не получилось перевести, сэр.")
            }
        }.start()
    }

    private fun speakTranslation(context: Context, text: String, lang: Lang) {
        if (lang.code == "ru") {
            JarvisCore.speakOnly(text)
            return
        }
        val locale = Locale.forLanguageTag(lang.code)
        try {
            sysTts?.shutdown()
            var engine: TextToSpeech? = null
            engine = TextToSpeech(context) { status ->
                val e = engine
                if (status != TextToSpeech.SUCCESS || e == null) {
                    JarvisCore.speakOnly(text)
                } else {
                    val r = e.setLanguage(locale)
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        // Голоса этого языка на телефоне нет: читаем русским голосом
                        JarvisCore.speakOnly(text)
                    } else {
                        e.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_translation")
                    }
                }
            }
            sysTts = engine
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА ОЗВУЧКИ ПЕРЕВОДА", e)
            JarvisCore.speakOnly(text)
        }
    }
}
