package com.user.jarvis

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object ImageEditorManager {

    // При желании можно вставить бесплатный токен с huggingface.co (Settings -> Access Tokens)
    // для максимальной скорости и приоритета при редактировании фото:
    private const val HF_FREE_TOKEN = ""

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * Проверяет, является ли команда запросом на генерацию новой картинки.
     */
    fun isGenerateCommand(lowerText: String): Boolean {
        val triggers = listOf("нарисуй", "сгенерируй", "создай фото", "создай картинку", "сделай картинку")
        return triggers.any { lowerText.contains(it) }
    }

    /**
     * Проверяет, является ли команда запросом на редактирование существующего фото.
     */
    fun isEditPhotoCommand(lowerText: String): Boolean {
        val triggers = listOf(
            "поменяй фон", "измени фон", "другой фон", "убери фон", "удали фон",
            "поменяй одежду", "смени одежду", "измени одежду", "отредактируй фото", "редактировать фото"
        )
        return triggers.any { lowerText.contains(it) }
    }

    /**
     * Генерация новой картинки по текстовому описанию через бесплатный Pollinations.ai (без ключей).
     */
    suspend fun generateImageFromPrompt(context: Context, rawRussianPrompt: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            try {
                val englishPrompt = translateToEnglishFree(rawRussianPrompt)
                val encoded = URLEncoder.encode(englishPrompt, "UTF-8")
                val url = "https://pollinations.ai"

                val request = Request.Builder().url(url).get().build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(Exception("Сервер генерации ответил кодом ${response.code}"))
                    }
                    val bytes = response.body?.bytes()
                        ?: return@withContext Result.failure(Exception("Пустой ответ от сервера"))

                    val savedUri = saveImageToGallery(context, bytes, "Jarvis_Gen_${System.currentTimeMillis()}.jpg")
                        ?: return@withContext Result.failure(Exception("Не удалось сохранить фото в галерею"))

                    Result.success(savedUri)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Редактирование выбранного пользователем фото (смена фона, одежды или удаление фона).
     */
    suspend fun editUserPhoto(context: Context, imageUri: Uri, rawRussianInstruction: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            try {
                val compressedBytes = compressUriToJpeg(context, imageUri)
                    ?: return@withContext Result.failure(Exception("Не удалось прочитать выбранное фото"))

                val lower = rawRussianInstruction.lowercase()
                val isRemoveBgOnly = lower.contains("убери фон") || lower.contains("удали фон")

                val resultBytes = if (isRemoveBgOnly) {
                    callHuggingFaceBinaryModel(
                        modelUrl = "https://huggingface.co",
                        imageBytes = compressedBytes
                    )
                } else {
                    val englishInstruction = translateToEnglishFree(rawRussianInstruction)
                    callHuggingFaceImageEdit(
                        imageBytes = compressedBytes,
                        instruction = englishInstruction
                    )
                }

                val savedUri = saveImageToGallery(context, resultBytes, "Jarvis_Edit_${System.currentTimeMillis()}.jpg")
                    ?: return@withContext Result.failure(Exception("Не удалось сохранить результат в галерею"))

                Result.success(savedUri)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Бесплатный перевод запроса на английский через публичный endpoint Google Translate,
     * чтобы нейросети понимали команды на русском языке.
     */
    private fun translateToEnglishFree(text: String): String {
        return try {
            val clean = text
                .replace(Regex("(?i)(джарвис|нарисуй|сгенерируй|создай фото|создай картинку|сделай картинку|отредактируй фото)"), "")
                .trim()
            if (clean.isBlank()) return "futuristic assistant portrait"

            val encoded = URLEncoder.encode(clean, "UTF-8")
            val url = "https://googleapis.com"
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: return clean
                // Ответ приходит в формате [[["translated text","original",...]]]
                val start = body.indexOf("\"") + 1
                val end = body.indexOf("\"", start)
                if (start > 0 && end > start) body.substring(start, end) else clean
            }
        } catch (_: Exception) {
            text
        }
    }

    private fun callHuggingFaceBinaryModel(modelUrl: String, imageBytes: ByteArray): ByteArray {
        val builder = Request.Builder()
            .url(modelUrl)
            .post(imageBytes.toRequestBody("image/jpeg".toMediaType()))
        if (HF_FREE_TOKEN.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer $HF_FREE_TOKEN")
        }
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("Сервер удаления фона временно занят (${response.code}). Попробуйте через минуту или добавьте бесплатный HF токен.")
            }
            return response.body?.bytes() ?: throw Exception("Пустой ответ от сервера")
        }
    }

    private fun callHuggingFaceImageEdit(imageBytes: ByteArray, instruction: String): ByteArray {
        val base64Image = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("inputs", base64Image)
            put("parameters", JSONObject().apply {
                put("prompt", instruction)
                put("num_inference_steps", 20)
                put("image_guidance_scale", 1.5)
            })
        }

        val builder = Request.Builder()
            .url("https://huggingface.co")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))

        if (HF_FREE_TOKEN.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer $HF_FREE_TOKEN")
        }

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("AI-редактор временно перегружен (${response.code}). Попробуйте повторить через 30 секунд.")
            }
            return response.body?.bytes() ?: throw Exception("Пустой ответ от AI-редактора")
        }
    }

    private fun compressUriToJpeg(context: Context, uri: Uri): ByteArray? {
        val inputStream = context.contentResolver.openInputStream(uri) ?: return null
        val original = BitmapFactory.decodeStream(inputStream) ?: return null
        inputStream.close()

        val maxSide = 768
        val ratio = minOf(maxSide.toFloat() / original.width, maxSide.toFloat() / original.height, 1f)
        val scaled = if (ratio < 1f) {
            Bitmap.createScaledBitmap(
                original,
                (original.width * ratio).toInt(),
                (original.height * ratio).toInt(),
                true
            )
        } else {
            original
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
        return out.toByteArray()
    }

    private fun saveImageToGallery(context: Context, bytes: ByteArray, fileName: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Jarvis")
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { stream ->
            stream.write(bytes)
        }
        return uri
    }

    fun openImageInGallery(context: Context, imageUri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(imageUri, "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Готовое фото от Джарвиса"))
    }
}
