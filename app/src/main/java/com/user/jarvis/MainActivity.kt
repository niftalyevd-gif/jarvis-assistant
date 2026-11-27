
package com.user.jarvis

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private var chatContainer: LinearLayout? = null
    private var chatScrollView: ScrollView? = null
    private var chatInput: EditText? = null
    private var attachedPhotoBar: LinearLayout? = null

    private var isListening = false
    private var backgroundModeOn = false
    private var attachedPhotoUri: Uri? = null

    private val pickPhotoForChat =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult

            attachedPhotoUri = uri
            attachedPhotoBar?.visibility = View.VISIBLE
            addImageMessageToChat(uri, isUser = true)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            setContentView(R.layout.activity_main)

            statusText = findViewById(R.id.statusText)
            sphere = findViewById(R.id.particleSphere)
            chatContainer = findViewById(R.id.chatContainer)
            chatScrollView = findViewById(R.id.chatScrollView)
            chatInput = findViewById(R.id.chatInput)
            attachedPhotoBar = findViewById(R.id.attachedPhotoBar)

            val permissionsNeeded = mutableListOf<String>()

            if (
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsNeeded.add(Manifest.permission.RECORD_AUDIO)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    permissionsNeeded.add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            if (permissionsNeeded.isNotEmpty()) {
                ActivityCompat.requestPermissions(
                    this,
                    permissionsNeeded.toTypedArray(),
                    1
                )
            }

            JarvisCore.init(this)

            JarvisCore.onStatusUpdate = { text ->
                runOnUiThread {
                    statusText?.text = text
                }
            }

            JarvisCore.onChatReply = { reply ->
                runOnUiThread {
                    addTextMessageToChat(reply, isUser = false)
                }
            }

            voice = VoiceRecognitionManager(
                context = this,
                onResult = { heard ->
                    runOnUiThread {
                        isListening = false
                        sphere?.setListening(false)
                        processUserMessage(heard)
                    }
                },
                onError = {
                    runOnUiThread {
                        isListening = false
                        sphere?.setListening(false)
                        statusText?.text = "Не расслышал, нажмите на сферу"
                    }
                },
                onRmsLevel = { level ->
                    runOnUiThread {
                        sphere?.pulse(level)
                    }
                }
            )

            sphere?.setOnClickListener {
                if (
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.RECORD_AUDIO),
                        1
                    )
                    return@setOnClickListener
                }

                if (backgroundModeOn) {
                    toggleBackgroundMode()
                }

                if (isListening) {
                    voice?.cancel()
                    isListening = false
                    sphere?.setListening(false)
                    statusText?.text = "Джарвис готов"
                } else {
                    // Останавливаем речь Джарвиса перед включением микрофона.
                    JarvisCore.stopSpeaking()

                    statusText?.text = "Слушаю..."
                    sphere?.setListening(true)
                    isListening = true
                    voice?.startListening()
                }
            }

            findViewById<Button>(R.id.backgroundModeButton)
                ?.setOnClickListener {
                    toggleBackgroundMode()
                }

            findViewById<Button>(R.id.attachPhotoButton)
                ?.setOnClickListener {
                    pickPhotoForChat.launch("image/*")
                }

            findViewById<TextView>(R.id.removePhotoBtn)
                ?.setOnClickListener {
                    attachedPhotoUri = null
                    attachedPhotoBar?.visibility = View.GONE
                }

            findViewById<Button>(R.id.sendButton)
                ?.setOnClickListener {
                    val text = chatInput
                        ?.text
                        ?.toString()
                        ?.trim()
                        .orEmpty()

                    if (text.isNotEmpty()) {
                        chatInput?.setText("")
                        processUserMessage(text)
                    }
                }

            addTextMessageToChat(
                "Системы онлайн, сэр. Можете говорить или писать сюда.",
                isUser = false
            )

        } catch (e: Exception) {
            val errorView = TextView(this).apply {
                text = "Ошибка запуска:\n${e.stackTraceToString()}"
                setTextColor(Color.RED)
                setPadding(32, 64, 32, 32)
            }

            setContentView(errorView)
        }
    }

    private fun processUserMessage(text: String) {
        val displayText = text
            .removePrefix("__INTERRUPTED__")
            .trim()

        addTextMessageToChat(displayText, isUser = true)

        val lower = displayText.lowercase()
        val photoToEdit = attachedPhotoUri

        if (photoToEdit != null) {
            attachedPhotoUri = null
            attachedPhotoBar?.visibility = View.GONE

            statusText?.text = "Редактирую фото в облаке..."

            addTextMessageToChat(
                "Принял, сэр. Обрабатываю изображение...",
                isUser = false
            )

            lifecycleScope.launch {
                val res = ImageEditorManager.editUserPhoto(
                    this@MainActivity,
                    photoToEdit,
                    displayText
                )

                res.onSuccess { savedUri ->
                    statusText?.text = "Фото готово!"

                    addImageMessageToChat(
                        savedUri,
                        isUser = false
                    )

                    addTextMessageToChat(
                        "Готово, сэр! Сохранил результат в Галерею.",
                        isUser = false
                    )
                }.onFailure { err ->
                    statusText?.text = "Ошибка редактирования"

                    addTextMessageToChat(
                        "Ошибка: ${err.message}",
                        isUser = false
                    )
                }
            }

            return
        }

        if (ImageEditorManager.isGenerateCommand(lower)) {
            statusText?.text = "Генерирую картинку..."

            addTextMessageToChat(
                "Создаю изображение по вашему описанию...",
                isUser = false
            )

            lifecycleScope.launch {
                val res = ImageEditorManager.generateImageFromPrompt(
                    this@MainActivity,
                    displayText
                )

                res.onSuccess { savedUri ->
                    statusText?.text = "Картинка готова!"

                    addImageMessageToChat(
                        savedUri,
                        isUser = false
                    )

                    addTextMessageToChat(
                        "Изображение готово и сохранено в Галерею, сэр.",
                        isUser = false
                    )
                }.onFailure { err ->
                    statusText?.text = "Ошибка генерации"

                    addTextMessageToChat(
                        "Ошибка генерации: ${err.message}",
                        isUser = false
                    )
                }
            }

            return
        }

        // Передаём оригинальный текст вместе с маркером,
        // чтобы JarvisCore мог определить перебивание.
        JarvisCore.handleCommand(text)
    }

    private fun addTextMessageToChat(
        message: String,
        isUser: Boolean
    ) {
        val container = chatContainer ?: return

        val tv = TextView(this).apply {
            text = if (isUser) {
                "Вы: $message"
            } else {
                "Джарвис: $message"
            }

            setTextColor(
                if (isUser) {
                    Color.WHITE
                } else {
                    Color.parseColor("#00E5FF")
                }
            )

            textSize = 14f
            setPadding(24, 16, 24, 16)

            setBackgroundColor(
                if (isUser) {
                    Color.parseColor("#142238")
                } else {
                    Color.parseColor("#0B1320")
                }
            )

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) {
                    Gravity.END
                } else {
                    Gravity.START
                }

                setMargins(0, 6, 0, 6)
            }

            layoutParams = params
        }

        container.addView(tv)

        chatScrollView?.post {
            chatScrollView?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun addImageMessageToChat(
        uri: Uri,
        isUser: Boolean
    ) {
        val container = chatContainer ?: return

        val iv = ImageView(this).apply {
            setImageURI(uri)
            adjustViewBounds = true
            maxHeight = 520

            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) {
                    Gravity.END
                } else {
                    Gravity.START
                }

                setMargins(0, 8, 0, 8)
            }

            layoutParams = params

            setOnClickListener {
                ImageEditorManager.openImageInGallery(
                    this@MainActivity,
                    uri
                )
            }
        }

        container.addView(iv)

        chatScrollView?.post {
            chatScrollView?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun toggleBackgroundMode() {
        val button =
            findViewById<Button>(R.id.backgroundModeButton) ?: return

        val serviceIntent = Intent(
            this,
            JarvisListeningService::class.java
        )

        if (!backgroundModeOn) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this,
                    "Разрешите показ поверх других окон",
                    Toast.LENGTH_LONG
                ).show()

                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )

                return
            }

            ContextCompat.startForegroundService(
                this,
                serviceIntent
            )

            backgroundModeOn = true
            button.text = "ФОН: ВКЛ"

        } else {
            stopService(serviceIntent)

            backgroundModeOn = false
            button.text = "ФОН: ВЫКЛ"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        voice?.destroy()
    }
}
