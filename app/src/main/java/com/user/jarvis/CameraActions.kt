package com.user.jarvis

import android.content.Context
import android.content.Intent
import android.provider.MediaStore

object CameraActions {

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()

        if (!(l.contains("камер") || l.contains("сделай фото") || l.contains("сфотографируй") ||
                l.contains("открой фото") || l.contains("включи камеру"))) {
            return null
        }

        return try {
            val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (rude) "Камеру открыл. Жми спуск сам." else "Открыл камеру."
        } catch (e: Exception) {
            try {
                val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                if (rude) "Камеру открыл." else "Открыл камеру."
            } catch (e2: Exception) {
                "Не удалось открыть камеру: ${e2.message}"
            }
        }
    }
}
