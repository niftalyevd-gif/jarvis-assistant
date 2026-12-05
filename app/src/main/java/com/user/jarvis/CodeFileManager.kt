
package com.user.jarvis

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Менеджер чтения встроенных исходников Jarvis.
 * Все файлы читаются локально из assets/code_project.
 */
class CodeFileManager(context: Context) {

    private val assets = context.applicationContext.assets
    private val root = "code_project"

    /**
     * Возвращает список встроенных исходников.
     */
    fun listFiles(): List<String> {
        return collect(root)
            .filter {
                it.substringAfterLast('.', "").lowercase() in TEXT_EXTENSIONS
            }
            .map {
                it.removePrefix("$root/")
            }
            .sorted()
    }

    /**
     * Читает полный файл или ограниченное количество символов.
     */
    fun readFile(
        relativePath: String,
        maxChars: Int = DEFAULT_MAX_CHARS
    ): String? {

        val clean = normalize(relativePath) ?: return null
        val assetPath = "$root/$clean"

        return try {
            assets.open(assetPath).use { input ->

                BufferedReader(
                    InputStreamReader(input, Charsets.UTF_8)
                ).use { reader ->

                    val result = StringBuilder()
                    val buffer = CharArray(4096)

                    while (result.length < maxChars) {

                        val amount = reader.read(
                            buffer,
                            0,
                            minOf(buffer.size, maxChars - result.length)
                        )

                        if (amount <= 0) break

                        result.append(buffer, 0, amount)
                    }

                    result.toString()
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Ищет файлы по ключевым словам.
     */
    fun searchFiles(
        query: String,
        limit: Int = 8
    ): List<String> {

        val terms = query.lowercase()
            .split(Regex("[^\\p{L}\\p{N}_]+"))
            .filter { it.length >= 2 }
            .distinct()

        if (terms.isEmpty()) return emptyList()

        return listFiles()
            .mapNotNull { path ->

                val content = readFile(
                    path,
                    SEARCH_SCAN_LIMIT
                )?.lowercase() ?: return@mapNotNull null

                val score = terms.sumOf { term ->

                    (if (path.lowercase().contains(term)) 4 else 0) +
                        Regex(
                            Regex.escape(term)
                        ).findAll(content).count().coerceAtMost(20)
                }

                if (score > 0) {
                    path to score
                } else {
                    null
                }
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    /**
     * Рекурсивно собирает файлы из assets.
     */
    private fun collect(directory: String): List<String> {

        val names = try {
            assets.list(directory) ?: emptyArray()
        } catch (_: Exception) {
            emptyArray()
        }

        val result = ArrayList<String>()

        for (name in names) {

            val path = "$directory/$name"

            val children = try {
                assets.list(path) ?: emptyArray()
            } catch (_: Exception) {
                emptyArray()
            }

            if (children.isNotEmpty()) {
                result += collect(path)
            } else {
                result += path
            }
        }

        return result
    }

    /**
     * Защита от некорректных путей.
     */
    private fun normalize(path: String): String? {

        val clean = path.trim()
            .replace('\\', '/')
            .removePrefix("$root/")
            .removePrefix("/")

        if (clean.isBlank()) return null

        if (clean.split('/').any { it == ".." }) {
            return null
        }

        return clean
    }

    companion object {

        private val TEXT_EXTENSIONS = setOf(
            "kt",
            "kts",
            "xml",
            "md",
            "properties",
            "yml",
            "yaml",
            "txt"
        )

        private const val DEFAULT_MAX_CHARS = 80_000
        private const val SEARCH_SCAN_LIMIT = 120_000
    }
}
