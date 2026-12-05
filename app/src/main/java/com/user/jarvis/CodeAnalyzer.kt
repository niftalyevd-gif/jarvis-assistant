
package com.user.jarvis

/**
 * Локальный анализатор исходного кода.
 * Разбивает большие файлы на части с перекрытием.
 */
object CodeAnalyzer {

    data class Chunk(
        val startLine: Int,
        val endLine: Int,
        val text: String
    )

    /**
     * Разбивает код на фрагменты.
     *
     * Например:
     * 140 строк в блоке
     * 20 строк перекрытия
     *
     * Это помогает не терять контекст между блоками.
     */
    fun splitIntoChunks(
        source: String,
        linesPerChunk: Int = 140,
        overlapLines: Int = 20
    ): List<Chunk> {

        val lines = source.lines()

        if (lines.isEmpty()) return emptyList()

        val size = linesPerChunk.coerceAtLeast(1)

        val overlap = overlapLines.coerceIn(
            0,
            size - 1
        )

        val step = size - overlap

        val chunks = ArrayList<Chunk>()

        var start = 0

        while (start < lines.size) {

            val endExclusive = minOf(
                start + size,
                lines.size
            )

            chunks += Chunk(
                startLine = start + 1,
                endLine = endExclusive,
                text = lines.subList(
                    start,
                    endExclusive
                ).joinToString("\n")
            )

            if (endExclusive == lines.size) {
                break
            }

            start += step
        }

        return chunks
    }

    /**
     * Создаёт краткое описание структуры файла.
     */
    fun buildFileOverview(
        path: String,
        source: String
    ): String {

        val lines = source.lines()

        val declarations = lines.mapIndexedNotNull {
                index,
                line ->

            val trimmed = line.trim()

            if (
                trimmed.startsWith("class ") ||
                trimmed.startsWith("object ") ||
                trimmed.startsWith("interface ") ||
                trimmed.startsWith("fun ") ||
                trimmed.startsWith("data class ") ||
                trimmed.startsWith("enum class ")
            ) {
                "${index + 1}: $trimmed"
            } else {
                null
            }
        }

        return buildString {

            append("Файл: ")
                .append(path)
                .append('\n')

            append("Строк: ")
                .append(lines.size)
                .append('\n')

            append("Объявления (первые 120):\n")

            declarations.take(120).forEach {
                append(it).append('\n')
            }
        }
    }
}
