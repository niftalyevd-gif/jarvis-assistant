package com.user.jarvis

import android.Manifest
import android.content.Intent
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

    private lateinit var voice: VoiceRecognitionManager
    private lateinit var statusText: TextView
    private lateinit var sphere: ParticleSphereView
    private var isListening = false
    private var backgroundModeOn = false
        private var pendingPhotoInstruction: String = "change background to modern futuristic city"

    private val pickPhotoToEdit = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        statusText.text = "Обрабатываю фото в облаке..."
        lifecycleScope.launch {
            val result = ImageEditorManager.editUserPhoto(this@MainActivity, uri, pendingPhotoInstruction)
            result.onSuccess { savedUri ->
                statusText.text = "Фото готово и сохранено в Галерею!"
                ImageEditorManager.openImageInGallery(this@MainActivity, savedUri)
            }.onFailure { err ->
                statusText.text = "Ошибка: ${err.message}"
            }
        }
    }

    private val pickModelFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        statusText.text = "Копирую файл модели..."
        lifecycleScope.launch {
            val ok = ModelFileManager.importModel(this@MainActivity, uri)
            if (ok) {
                JarvisCore.init(this@MainActivity)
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

        val permissionsNeeded = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionsNeeded.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, permissionsNeeded.toTypedArray(), 1)

        JarvisCore.init(this)
        JarvisCore.onStatusUpdate = { text -> runOnUiThread { statusText.text = text } }

        voice = VoiceRecognitionManager(
            context = this,
            onResult = { heard ->
                isListening = false
                sphere.setListening(false)
                                val lowerHeard = heard.lowercase()
                when {
                    ImageEditorManager.isGenerateCommand(lowerHeard) -> {
                        statusText.text = "Генерирую картинку..."
                        lifecycleScope.launch {
                            val res = ImageEditorManager.generateImageFromPrompt(this@MainActivity, heard)
                            res.onSuccess { savedUri ->
                                statusText.text = "Картинка готова!"
                                ImageEditorManager.openImageInGallery(this@MainActivity, savedUri)
                            }.onFailure { err ->
                                statusText.text = "Ошибка генерации: ${err.message}"
                            }
                        }
                    }
                    ImageEditorManager.isEditPhotoCommand(lowerHeard) -> {
                        pendingPhotoInstruction = heard
                        statusText.text = "Выберите фото из галереи..."
                        pickPhotoToEdit.launch("image/*")
                    }
                    else -> {
                        JarvisCore.handleCommand(heard)
                    }
                }

            },
            onError = {
                isListening = false
                sphere.setListening(false)
            },
            onRmsLevel = { level -> sphere.pulse(level) }
        )

        sphere.setOnClickListener {
            if (JarvisCore.llm == null) {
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

        findViewById<Button>(R.id.selectModelButton).setOnClickListener {
            pickModelFile.launch(arrayOf("*/*"))
        }

        findViewById<Button>(R.id.backgroundModeButton).setOnClickListener {
            toggleBackgroundMode()
        } 
        findViewById<Button>(R.id.editPhotoButton).setOnClickListener {
            pendingPhotoInstruction = "change background to luxury modern studio, professional lighting"
            Toast.makeText(this, "Выберите фото (или скажите голосом, что изменить)", Toast.LENGTH_SHORT).show()
            pickPhotoToEdit.launch("image/*")
        }

        if (ModelFileManager.modelReady(this)) {
            statusText.text = "Джарвис готов"
        } else {
            statusText.text = "Нажми \"Выбрать модель\" и укажи скачанный файл model.task"
        }
    }

    private fun toggleBackgroundMode() {
        if (JarvisCore.llm == null) {
            Toast.makeText(this, "Сначала выбери файл модели", Toast.LENGTH_SHORT).show()
            return
        }
        val button = findViewById<Button>(R.id.backgroundModeButton)
        val serviceIntent = Intent(this, JarvisListeningService::class.java)
        if (!backgroundModeOn) {
            ContextCompat.startForegroundService(this, serviceIntent)
            backgroundModeOn = true
            button.text = "ФОН: ВКЛЮЧЁН (нажми, чтобы выключить)"
            Toast.makeText(this, "Теперь просто скажи «Джарвис» в любой момент", Toast.LENGTH_LONG).show()
        } else {
            stopService(serviceIntent)
            backgroundModeOn = false
            button.text = "РАБОТАТЬ В ФОНЕ"
        }
    }

    override fun onDestroy() {
        voice.destroy()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }
}
