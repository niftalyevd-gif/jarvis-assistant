package com.user.jarvis

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private var statusText: TextView? = null
    private var sphere: ParticleSphereView? = null
    private var voice: VoiceRecognitionManager? = null
    private var isListening = false
    private var backgroundModeOn = false

    private var pendingPhotoInstruction: String = "change background to modern futuristic city"

    private val pickPhotoToEdit = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        statusText?.text = "Обрабатываю фото в облаке..."
        lifecycleScope.launch {
            val result = ImageEditorManager.editUserPhoto(this@MainActivity, uri, pendingPhotoInstruction)
            result.onSuccess { savedUri ->
                statusText?.text = "Фото готово и сохранено в Галерею!"
                ImageEditorManager.openImageInGallery(this@MainActivity, savedUri)
            }.onFailure { err ->
                statusText?.text = "Ошибка: ${err.message}"
            }
        }
    }

    private val pickModelFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        statusText?.text = "Копирую модель..."
        lifecycleScope.launch {
            val ok = ModelFileManager.importModel(this@MainActivity, uri)
            if (ok) {
                JarvisCore.init(this@MainActivity)
                statusText?.text = "Джарвис готов"
            } else {
                statusText?.text = "Ошибка копирования модели"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_main)

            statusText = findViewById(R.id.statusText)
            sphere = findViewById(R.id.particleSphere)

            val permissionsNeeded = mutableListOf<String>()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                permissionsNeeded.add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    permissionsNeeded.add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (permissionsNeeded.isNotEmpty()) {
                ActivityCompat.requestPermissions(this, permissionsNeeded.toTypedArray(), 1)
            }

            JarvisCore.init(this)
            JarvisCore.onStatusUpdate = { text -> runOnUiThread { statusText?.text = text } }

            voice = VoiceRecognitionManager(
                context = this,
                onResult = { heard ->
                    isListening = false
                    sphere?.setListening(false)
                    try {
                        val lowerHeard = heard.lowercase()
                        when {
                            ImageEditorManager.isGenerateCommand(lowerHeard) -> {
                                statusText?.text = "Генерирую картинку..."
                                lifecycleScope.launch {
                                    val res = ImageEditorManager.generateImageFromPrompt(this@MainActivity, heard)
                                    res.onSuccess { savedUri ->
                                        statusText?.text = "Картинка готова!"
                                        ImageEditorManager.openImageInGallery(this@MainActivity, savedUri)
                                    }.onFailure { err ->
                                        statusText?.text = "Ошибка генерации: ${err.message}"
                                    }
                                }
                            }
                            ImageEditorManager.isEditPhotoCommand(lowerHeard) -> {
                                pendingPhotoInstruction = heard
                                statusText?.text = "Выберите фото из галереи..."
                                pickPhotoToEdit.launch("image/*")
                            }
                            else -> {
                                if (JarvisCore.llm == null) {
                                    statusText?.text = "Услышал: «$heard».\nСкажи «Нарисуй...» или выбери модель (.task)"
                                } else {
                                    JarvisCore.handleCommand(heard)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        statusText?.text = "Ошибка команды: ${e.message}"
                    }
                },
                onError = {
                    isListening = false
                    sphere?.setListening(false)
                    statusText?.text = "Не расслышал, нажмите на сферу ещё раз"
                },
                onRmsLevel = { level -> sphere?.pulse(level) }
            )

            sphere?.setOnClickListener {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                    return@setOnClickListener
                }
                if (isListening) {
                    voice?.cancel()
                    isListening = false
                    sphere?.setListening(false)
                    statusText?.text = "Джарвис готов"
                } else {
                    statusText?.text = "Слушаю..."
                    sphere?.setListening(true)
                    isListening = true
                    voice?.startListening()
                }
            }

            findViewById<Button>(R.id.selectModelButton)?.setOnClickListener {
                pickModelFile.launch(arrayOf("*/*"))
            }

            findViewById<Button>(R.id.backgroundModeButton)?.setOnClickListener {
                toggleBackgroundMode()
            }

            findViewById<Button>(R.id.editPhotoButton)?.setOnClickListener {
                pendingPhotoInstruction = "change background to luxury modern studio, professional lighting"
                Toast.makeText(this, "Выберите фото (или скажите голосом, что изменить)", Toast.LENGTH_SHORT).show()
                pickPhotoToEdit.launch("image/*")
            }

            statusText?.text = "Джарвис готов"
        } catch (e: Exception) {
            val errorView = TextView(this).apply {
                text = "Ошибка запуска:\n${e.stackTraceToString()}"
                setTextColor(android.graphics.Color.RED)
                setPadding(32, 64, 32, 32)
            }
            setContentView(errorView)
        }
    }

    private fun toggleBackgroundMode() {
        val button = findViewById<Button>(R.id.backgroundModeButton) ?: return
        val serviceIntent = Intent(this, JarvisListeningService::class.java)
        if (!backgroundModeOn) {
            ContextCompat.startForegroundService(this, serviceIntent)
            backgroundModeOn = true
            button.text = "ФОН: ВКЛЮЧЕН"
            Toast.makeText(this, "Теперь можно говорить «Джарвис» в фоне", Toast.LENGTH_SHORT).show()
        } else {
            stopService(serviceIntent)
            backgroundModeOn = false
            button.text = "ФОН: ВЫКЛЮЧЕН"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        voice?.destroy()
    }
}
