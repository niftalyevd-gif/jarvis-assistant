package com.user.jarvis

import android.Manifest
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var voice: VoiceRecognitionManager
    private lateinit var tts: TextToSpeechManager
    private var llm: LlmInferenceManager? = null
    private lateinit var appLauncher: AppLauncher
    private lateinit var statusText: TextView
    private lateinit var sphere: ParticleSphereView
        private var isListening = false

    private val webSearch = WebSearchManager(
        apiEndpoint = "https://your-search-api.example.com/search",
        apiKey = "YOUR_API_KEY"
    )

    private val pickModelFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        statusText.text = "Копирую файл модели..."
        lifecycleScope.launch {
            val ok = ModelFileManager.importModel(this@MainActivity, uri)
            if (ok) {
                initLlm()
                statusText.text = "Модель загружена. Джарвис готов."
            } else {
                statusText.text = "Не получилось скопировать файл модели."
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        sphere = findViewById(R.id.sphereView)

        ActivityCompat.requestPermissions(
            this, arrayOf(Manifest.permission.RECORD_AUDIO), 1
        )

        tts = TextToSpeechManager(this)
        appLauncher = AppLauncher(this)

        voice = VoiceRecognitionManager(
            context = this,
                        onResult = { heard ->
                isListening = false
                sphere.setListening(false)
                handleCommand(heard)
            },
            onError = { sphere.setListening(false) },
            onRmsLevel = { level -> sphere.pulse(level) }
        )

        
        sphere.setOnClickListener {
            if (llm == null) {
                Toast.makeText(this, "Сначала выбери файл модели", Toast.LENGTH_SHORT).show()
            } else if (isListening) {
                voice.cancel()
                isListening = false
                sphere.setListening(false)
                statusText.text = "Джарвис готов"
            } else {
                statusText.text = "Слушаю..."
                sphere.setListening(true)
                isListening = true
                voice.startListening()
            }
        }
        findViewById<android.widget.Button>(R.id.selectModelButton).setOnClickListener {
            pickModelFile.launch(arrayOf("*/*"))
        }

        if (ModelFileManager.modelReady(this)) {
            initLlm()
            statusText.text = "Джарвис готов"
        } else {
            statusText.text = "Нажми \"Выбрать модель\" и укажи скачанный файл model.task"
        }
    }

    private fun initLlm() {
        llm = LlmInferenceManager(this, ModelFileManager.modelFile(this).absolutePath)
    }

    private fun handleCommand(heard: String) {
        val text = heard.trim()
        val lower = text.lowercase()
        statusText.text = text

        when {
            lower.contains("включи грубый режим") -> {
                Personality.rudeModeEnabled = true
                tts.speak("Ладно, без цензуры так без цензуры.")
            }

            lower.contains("включи вежливый режим") -> {
                Personality.rudeModeEnabled = false
                tts.speak("Хорошо, веду себя прилично.")
            }

            lower.startsWith("открой ") -> {
                val appName = text.removePrefix("открой ").trim()
                val opened = appLauncher.openApp(appName)
                tts.speak(if (opened) "Открываю $appName" else "Не нашёл приложение \"$appName\"")
            }

            lower.startsWith("найди в интернете") || lower.startsWith("поищи в интернете") -> {
                val query = text.substringAfter("интернете").trim()
                lifecycleScope.launch {
                    val result = webSearch.search(query)
                    tts.speak(result)
                }
            }

            else -> {
                val activeLlm = llm ?: return
                lifecycleScope.launch {
                    val reply = activeLlm.respond(text)
                    tts.speak(reply)
                }
            }
        }
    }

    override fun onDestroy() {
        voice.destroy()
        tts.shutdown()
        llm?.close()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }
}
