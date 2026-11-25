package com.user.jarvis

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Only called when the user explicitly asks to look something up online
 * (e.g. the phrase "найди в интернете ..." / "search online ..." in
 * MainActivity's command routing) — everything else stays fully offline.
 *
 * Plug in any search API you have a key for (Bing Web Search, SerpAPI,
 * Brave Search API, etc.) — this is a minimal example using a generic
 * HTTP GET so you can swap in your provider's endpoint and key.
 */
class WebSearchManager(private val apiEndpoint: String, private val apiKey: String) {

    private val client = OkHttpClient()

    suspend fun search(query: String): String = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("$apiEndpoint?q=${java.net.URLEncoder.encode(query, "UTF-8")}")
                .header("Authorization", "Bearer $apiKey")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext "Поиск не удался: ${response.code}"
                response.body?.string() ?: "Пустой ответ от поиска"
            }
        } catch (e: Exception) {
            "Нет соединения или ошибка поиска: ${e.message}"
        }
    }
}
