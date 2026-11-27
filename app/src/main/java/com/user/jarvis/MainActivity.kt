package com.user.jarvis

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch
import kotlin.system.exitProcess

class MainActivity : AppCompatActivity() {

    private var statusText: TextView? = null
    private var sphere: ParticleSphereView? = null
    private var voice: VoiceRecognitionManager? = null
    private var chatContainer: LinearLayout? = null
    private var chatScrollView: ScrollView? = null
    private var chatInput: EditText? = null
    private var attachedPhotoBar: LinearLayout? = null
    private var settingsButton: ImageView? = null

    private var isListening = false
    private var backgroundModeOn = false
    private var attachedPhotoUri: Uri? = null

    // Переменные для анимации сферы
    private var isChatVisible = true
    private var originalSphereTranslationY = 0f

    private val pickPhotoForChat =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            attachedPhotoUri = uri
            attachedPhotoBar?.visibility = View.VISIBLE
            addImageMessageToChat(uri, isUser = true)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLogger.init(applicationContext)

        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            CrashLogger.log("КРИТИЧЕСКИЙ ВЫЛЕТ. Поток: ${thread.name}", error)
            android.os.Process.killProcess(android.os.Process.myPid())
            exitProcess(10)
        }

        try {
            setContentView(R.layout.activity_main)
            statusText = findViewById(R.id.statusText)
            sphere = findViewById(R.id.particleSphere)
            chatContainer = findViewById(R.id.chatContainer)
            chatScrollView = findViewById(R.id.chatScrollView)
            chatInput = findViewById(R.id.chatInput)
            attachedPhotoBar = findViewById(R.id.attachedPhotoBar)
            settingsButton = findViewById(R.id.settingsButton)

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
            JarvisCore.onChatReply = { reply -> runOnUiThread { addTextMessageToChat(reply, isUser = false) } }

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
                onRmsLevel = { level -> runOnUiThread { sphere?.pulse(level) } }
            )

            sphere?.setOnClickListener {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                    return@setOnClickListener
                }
                if (backgroundModeOn) toggleBackgroundMode()
                if (isListening) {
                    voice?.cancel()
                    isListening = false
                    sphere?.setListening(false)
                    statusText?.text = "Джарвис готов"
                } else {
                    JarvisCore.stopSpeaking()
                    statusText?.text = "Слушаю..."
                    sphere?.setListening(true)
                    isListening = true
                    voice?.startListening()
                }
            }

            settingsButton?.setOnClickListener { showSettingsBottomSheet() }
            
            // Слушаем фокус поля ввода для анимации сферы
            chatInput?.setOnFocusChangeListener { _, hasFocus ->
                animateSphereForChat(hasFocus)
            }

            findViewById<Button>(R.id.attachPhotoButton)?.setOnClickListener { pickPhotoForChat.launch("image/*") }
            findViewById<TextView>(R.id.removePhotoBtn)?.setOnClickListener {
                attachedPhotoUri = null
                attachedPhotoBar?.visibility = View.GONE
            }
            findViewById<Button>(R.id.sendButton)?.setOnClickListener {
                val text = chatInput?.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    chatInput?.setText("")
                    processUserMessage(text)
                }
            }

            syncBackgroundButtonState()
            addTextMessageToChat("Системы онлайн, сэр. Можете говорить или писать сюда.", isUser = false)
            
            // Изначально сфера в центре, чат скрыт (по твоему запросу)
            chatScrollView?.visibility = View.INVISIBLE
            isChatVisible = false

        } catch (e: Exception) {
            CrashLogger.log("ОШИБКА В ONCREATE", e)
            val errorView = TextView(this).apply {
                text = "Ошибка запуска:\n${e.stackTraceToString()}"
                setTextColor(Color.RED)
                setPadding(32, 64, 32, 32)
            }
            setContentView(errorView)
        }
    }

    // Анимация сферы
    private fun animateSphereForChat(hasFocus: Boolean) {
        val s = sphere ?: return
        val targetTranslationY: Float
        val targetScale: Float

        if (hasFocus) {
            // Поле ввода в фокусе (клавиатура открыта) - сфера уменьшается и уезжает вверх
            targetTranslationY = -s.height * 0.6f // Поднимаем вверх
            targetScale = 0.5f // Уменьшаем
            chatScrollView?.visibility = View.VISIBLE
            isChatVisible = true
        } else {
            // Поле ввода не в фокусе - сфера возвращается в центр и увеличивается
            targetTranslationY = 0f // В центр
            targetScale = 1f // Обычный размер
            chatScrollView?.visibility = View.INVISIBLE
            isChatVisible = false
        }

        s.animate()
            .translationY(targetTranslationY)
            .scaleX(targetScale)
            .scaleY(targetScale)
            .setDuration(400)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    override fun onResume() {
        super.onResume()
        syncBackgroundButtonState()
    }

    private fun isListeningServiceRunning(): Boolean {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        @Suppress("DEPRECATION")
        for (service in manager.getRunningServices(Int.MAX_VALUE)) {
            if (JarvisListeningService::class.java.name == service.service.className) return true
        }
        return false
    }

    private fun syncBackgroundButtonState() {
        backgroundModeOn = isListeningServiceRunning()
    }

    // Выезжающая панель настроек
    private fun showSettingsBottomSheet() {
        syncBackgroundButtonState()
        val bottomSheetDialog = BottomSheetDialog(this)
        val sheetView = layoutInflater.inflate(R.layout.sheet_settings, null)
        bottomSheetDialog.setContentView(sheetView)

        val switchBackground = sheetView.findViewById<Switch>(R.id.switchBackground)
        val switchRude = sheetView.findViewById<Switch>(R.id.switchRude)
        val seekVolume = sheetView.findViewById<SeekBar>(R.id.seekVolume)
        val btnClose = sheetView.findViewById<Button>(R.id.btnCloseSheet)

        switchBackground.isChecked = backgroundModeOn
        switchRude.isChecked = Personality.rudeModeEnabled
        seekVolume.progress = 100 // Можно привязать к реальной громкости TTS

        switchBackground.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked != backgroundModeOn) toggleBackgroundMode()
        }

        switchRude.setOnCheckedChangeListener { _, isChecked ->
            Personality.rudeModeEnabled = isChecked
            val msg = if (isChecked) "Дерзкий режим включён." else "Вежливый режим, сэр."
            addTextMessageToChat(msg, isUser = false)
            JarvisCore.speakQuick(msg)
        }

        seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                // Здесь можно добавить регулировку громкости, если TTS поддерживает
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        btnClose.setOnClickListener { bottomSheetDialog.dismiss() }
        bottomSheetDialog.show()
    }

    private fun processUserMessage(text: String) {
        try {
            val displayText = text.removePrefix("__INTERRUPTED__").trim()
            addTextMessageToChat(displayText, isUser = true)
            val lower = displayText.lowercase()
            val photoToEdit = attachedPhotoUri

            if (photoToEdit != null) {
                attachedPhotoUri = null
                attachedPhotoBar?.visibility = View.GONE
                statusText?.text = "Редактирую фото в облаке..."
                addTextMessageToChat("Принял, сэр. Обрабатываю изображение...", isUser = false)
                lifecycleScope.launch {
                    try {
                        val res = ImageEditorManager.editUserPhoto(this@MainActivity, photoToEdit, displayText)
                        res.onSuccess { savedUri ->
                            statusText?.text = "Фото готово!"
                            addImageMessageToChat(savedUri, isUser = false)
                            addTextMessageToChat("Готово, сэр! Сохранил результат в Галерею.", isUser = false)
                        }.onFailure { err ->
                            CrashLogger.log("ОШИБКА РЕДАКТИРОВАНИЯ ФОТО", err)
                            statusText?.text = "Ошибка редактирования"
                            addTextMessageToChat("Ошибка: ${err.message}", isUser = false)
                        }
                    } catch (e: Exception) {
                        CrashLogger.log("СБОЙ COROUTINE РЕДАКТИРОВАНИЯ", e)
                    }
                }
                return
            }

            if (ImageEditorManager.isGenerateCommand(lower)) {
                statusText?.text = "Генерирую картинку..."
                addTextMessageToChat("Создаю изображение по вашему описанию...", isUser = false)
                lifecycleScope.launch {
                    try {
                        val res = ImageEditorManager.generateImageFromPrompt(this@MainActivity, displayText)
                        res.onSuccess { savedUri ->
                            statusText?.text = "Картинка готова!"
                            addImageMessageToChat(savedUri, isUser = false)
                            addTextMessageToChat("Изображение готово и сохранено в Галерею, сэр.", isUser = false)
                        }.onFailure { err ->
                            CrashLogger.log("ОШИБКА ГЕНЕРАЦИИ ИЗОБРАЖЕНИЯ", err)
                            statusText?.text = "Ошибка генерации"
                            addTextMessageToChat("Ошибка генерации: ${err.message}", isUser = false)
                        }
                    } catch (e: Exception) {
                        CrashLogger.log("СБОЙ COROUTINE ГЕНЕРАЦИИ", e)
                    }
                }
                return
            }

            JarvisCore.handleCommand(text)
        } catch (e: Throwable) {
            CrashLogger.log("ОШИБКА PROCESS USER MESSAGE", e)
            statusText?.text = "Ошибка обработки сообщения"
        }
    }

    private fun addTextMessageToChat(message: String, isUser: Boolean) {
        val container = chatContainer ?: return
        val tv = TextView(this).apply {
            text = if (isUser) "Вы: $message" else "Джарвис: $message"
            setTextColor(if (isUser) Color.WHITE else Color.parseColor("#00E5FF"))
            textSize = 14f
            setPadding(24, 16, 24, 16)
            setBackgroundColor(if (isUser) Color.parseColor("#142238") else Color.parseColor("#0B1320"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) Gravity.END else Gravity.START
                setMargins(0, 6, 0, 6)
            }
        }
        container.addView(tv)
        chatScrollView?.post { chatScrollView?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addImageMessageToChat(uri: Uri, isUser: Boolean) {
        val container = chatContainer ?: return
        val iv = ImageView(this).apply {
            setImageURI(uri)
            adjustViewBounds = true
            maxHeight = 520
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) Gravity.END else Gravity.START
                setMargins(0, 8, 0, 8)
            }
            setOnClickListener { ImageEditorManager.openImageInGallery(this@MainActivity, uri) }
        }
        container.addView(iv)
        chatScrollView?.post { chatScrollView?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun toggleBackgroundMode() {
        val serviceIntent = Intent(this, JarvisListeningService::class.java)
        if (!backgroundModeOn) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Разрешите показ поверх других окон", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            backgroundModeOn = true
        } else {
            stopService(serviceIntent)
            backgroundModeOn = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        voice?.destroy()
    }
}
