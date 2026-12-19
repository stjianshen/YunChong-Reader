package com.yunchong.reader.core.chapter

import com.yunchong.reader.core.text.TextLines

/**
 * 给「AI 推断目录规则」筛候选标题行：按关键字在全书行里找，支持多关键字 AND / OR。
 *
 * 相同内容的行只保留一条（记录首次行号与出现次数），结果按首次出现顺序返回。
 * 默认只保留 ≤ 40 字的短行：章节标题通常很短，也能避开包含关键字的长正文段落。
 */
object TocLineSearch {

    enum class Mode { ALL, ANY }

    data class Hit(
        val line: String,
        /** 首次出现的行号（从 1 开始，便于用户回原文核对）。 */
        val lineNumber: Int,
        val occurrences: Int
    )

    data class Result(
        /** 已按 [limit] 截断。 */
        val hits: List<Hit>,
        /** 截断前的去重命中行数。 */
        val total: Int
    )

    fun search(
        text: String,
        keywords: List<String>,
        mode: Mode,
        maxLineLength: Int = 40,
        limit: Int = 200,
        maxScanLines: Int = Int.MAX_VALUE
    ): Result {
        val words = keywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (text.isEmpty() || words.isEmpty()) return Result(emptyList(), 0)

        val lines = TextLines(text)
        val scan = minOf(lines.count, maxScanLines)
        val found = LinkedHashMap<String, MutableHit>()
        for (i in 0 until scan) {
            val line = lines.line(i).trim()
            if (line.isEmpty() || line.length > maxLineLength) continue
            val lower = line.lowercase()
            val matched = when (mode) {
                Mode.ALL -> words.all { lower.contains(it) }
                Mode.ANY -> words.any { lower.contains(it) }
            }
            if (!matched) continue
            val existing = found[line]
            if (existing != null) {
                existing.occurrences++
            } else {
                found[line] = MutableHit(line, i + 1, 1)
            }
        }

        val all = found.values.map { Hit(it.line, it.lineNumber, it.occurrences) }
        return Result(all.take(limit), all.size)
    }

    private class MutableHit(val line: String, val lineNumber: Int, var occurrences: Int)
}
