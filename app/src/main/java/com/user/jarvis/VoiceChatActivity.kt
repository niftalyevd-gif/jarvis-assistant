package com.user.jarvis

import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Разговор напрямую с моделью, без команд. Модель: на телефоне или на компьютере. */
class VoiceChatActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var dialog: TextView
    private var voice: VoiceRecognitionManager? = null
    private var job: Job? = null
    private var active = false
    private val history = ArrayList<Pair<String, String>>()

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    private val prefs by lazy { getSharedPreferences("atlas_voice_chat", MODE_PRIVATE) }
    private fun server(): String = prefs.getString("server", "").orEmpty()

    private val listenTask = Runnable { listen() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        status = TextView(this).apply {
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, 80, 0, 80)
            // нажатие перебивает Атласа и снова слушает
            setOnClickListener { interrupt() }
        }
        dialog = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.LTGRAY)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(dialog) }
        val serverButton = Button(this).apply {
            text = "Сервер на компьютере"
            setOnClickListener { askServer() }
        }
        val exit = Button(this).apply {
            text = "Закончить"
            setOnClickListener { finish() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(10, 14, 24))
            setPadding(40, 60, 40, 40)
            addView(status)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(serverButton)
            addView(exit)
        })

        JarvisCore.init(applicationContext)
        voice = VoiceRecognitionManager(
            applicationContext,
            onResult = { heard -> if (active) ask(heard.removePrefix("__INTERRUPTED__")) },
            onError = { if (active) later(700) }
        )
    }

    override fun onResume() {
        super.onResume()
        active = true
        JarvisListeningService.voiceChatActive = true
        JarvisCore.stopSpeaking()
        later(500)
    }

    override fun onPause() {
        active = false
        handler.removeCallbacksAndMessages(null)
        job?.cancel()
        JarvisCore.llm?.stop()
        voice?.cancel()
        JarvisCore.stopSpeaking()
        JarvisListeningService.voiceChatActive = false
        super.onPause()
    }

    override fun onDestroy() {
        voice?.destroy()
        super.onDestroy()
    }

    private fun later(ms: Long) {
        handler.removeCallbacks(listenTask)
        handler.postDelayed(listenTask, ms)
    }

    private fun listen() {
        if (!active) return
        status.text = "🎙 Говори"
        voice?.startListening()
    }

    private fun interrupt() {
        handler.removeCallbacksAndMessages(null)
        job?.cancel()
        JarvisCore.llm?.stop()
        JarvisCore.stopSpeaking()
        voice?.cancel()
        later(300)
    }

    private fun ask(text: String) {
        dialog.append("Ты: $text\n\n")
        status.text = "… думаю (нажми, чтобы прервать)"
        job = lifecycleScope.launch {
            val url = server()
            val answer = if (url.isBlank()) askPhone(text) else askServerModel(url, text)
            dialog.append("Атлас: $answer\n\n")
            status.text = "🔊 Отвечаю (нажми, чтобы перебить)"
            JarvisCore.speakOnly(answer)
            waitSpeechEnd()
        }
    }

    private fun waitSpeechEnd() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!active) return
                if (JarvisCore.isSpeaking()) handler.postDelayed(this, 300) else later(400)
            }
        }, 900)
    }

    private suspend fun askPhone(text: String): String {
        val model = JarvisCore.llm
        if (model == null || !model.isReady) return "Модель ещё не загружена. Подожди немного."
        model.resetStop()
        return model.reply(text) ?: "Не получилось ответить. ${model.lastError}"
    }

    /** Любой сервер в формате OpenAI, например llama-server на компьютере. */
    private suspend fun askServerModel(url: String, text: String): String = withContext(Dispatchers.IO) {
        try {
            val messages = JSONArray()
            fun add(role: String, content: String) =
                messages.put(JSONObject().put("role", role).put("content", content))
            add("system", "Ты Атлас, голосовой собеседник. Отвечай по-русски, живо и коротко.")
            for ((u, a) in history.takeLast(10)) {
                add("user", u)
                add("assistant", a)
            }
            add("user", text)
            val body = JSONObject().put("messages", messages).put("max_tokens", 400)
                .toString().toRequestBody("application/json".toMediaType())
            val full = url.trimEnd('/') + "/v1/chat/completions"
            http.newCall(Request.Builder().url(full).post(body).build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext "Сервер ответил ошибкой ${r.code}."
                val answer = JSONObject(r.body?.string().orEmpty())
                    .getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content")
                    .replace(Regex("(?s)<think>.*?</think>"), "").trim()
                history.add(text to answer)
                answer
            }
        } catch (e: Exception) {
            "Не получилось связаться с сервером."
        }
    }

    private fun askServer() {
        interrupt()
        handler.removeCallbacksAndMessages(null)
        val input = EditText(this).apply {
            setText(server())
            hint = "http://192.168.1.10:8080"
        }
        AlertDialog.Builder(this)
            .setTitle("Адрес сервера (пусто = модель в телефоне)")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putString("server", input.text.toString().trim()).apply()
                history.clear()
            }
            .setNegativeButton("Отмена", null)
            .setOnDismissListener { later(300) }
            .show()
    }
}
