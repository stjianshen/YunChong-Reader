package com.yunchong.reader.core.chapter

import com.yunchong.reader.core.text.TextLines

enum class ChapterMode { CORE, LOOSE, SPECIAL }

/** 目录规则模板：名称 + 行首正则。 */
data class TocTemplate(val key: String, val name: String, val pattern: String) {
    /** 去掉冒号后的示例说明，用于组合规则时生成短名称（如「标准章节」）。 */
    val shortName: String get() = name.substringBefore('：').substringBefore(':')
}

data class Chapter(
    val title: String,
    /** 章节标题所在行首偏移。 */
    val start: Int,
    /** 本章结束偏移（exclusive）。 */
    val end: Int
) {
    val length: Int get() = end - start
}

data class ChapterQuality(
    val count: Int,
    val avgLength: Int,
    val maxLength: Int,
    val firstOffset: Int,
    val tooSparse: Boolean,
    val tooLoose: Boolean,
    val avgOutOfRange: Boolean
) {
    val passes: Boolean get() = !tooSparse && !tooLoose && !avgOutOfRange
}

data class ChapterDetection(
    val mode: ChapterMode,
    val chapters: List<Chapter>,
    val quality: ChapterQuality
)

/**
 * 章节识别，移植原应用 `q/u.java:971-978` 的三套正则并加上位置/行长/间距约束。
 *
 * 与原实现的差异：
 * - 原应用在**字节**上判 400 间距，这里在**字符**上判 200（约等于 400 字节的中文）；
 * - 全书读入内存后按行索引扫描，不再需要块表。
 */
object ChapterSplitter {

    const val DEFAULT_MIN_GAP = 200
    const val DEFAULT_MAX_TITLE_LEN = 64
    const val MAX_AVG_LENGTH = 9216
    const val MAX_CHAPTER_LENGTH = 50_000

    private const val NUMS =
        "0-9○一二三四五六七八九十零壹贰叁肆伍陆柒捌玖拾百佰千仟０１２３４５６７８９Ｏ两〇"

    private val CORE = Regex("[第]?[\\s]*[$NUMS]+[\\s]*[章节卷集回话幕篇部]", RegexOption.IGNORE_CASE)

    private val LOOSE = Regex(
        "[$NUMS☆★]+[章节集回]?[\\s\\.\\)\\]•　、】）]+",
        RegexOption.IGNORE_CASE
    )

    private val SPECIAL = Regex(
        "^[\\s]*(([\\[【]?正文[\\]】]?)|([章卷][$NUMS]+))[\\s　、】）]+",
        RegexOption.IGNORE_CASE
    )

    private val FIXED_TITLES = listOf("引子", "楔子", "前言", "引言", "序言")

    fun split(
        text: String,
        mode: ChapterMode,
        minGap: Int = DEFAULT_MIN_GAP,
        maxTitleLength: Int = DEFAULT_MAX_TITLE_LEN,
        addFrontMatter: Boolean = true
    ): List<Chapter> {
        if (text.isEmpty()) return emptyList()

        val lines = TextLines(text)
        val heads = ArrayList<Chapter>()
        var lastStart = -1

        for (i in 0 until lines.count) {
            val lineStart = lines.start(i)
            val raw = text.substring(lineStart, lines.end(i))
            val title = raw.trim()
            if (title.isEmpty() || title.length >= maxTitleLength) continue
            if (!isTitle(title, mode)) continue
            if (lastStart >= 0 && lineStart - lastStart < minGap) continue

            heads.add(Chapter(title, lineStart, lines.end(i)))
            lastStart = lineStart
        }

        if (heads.isEmpty()) return emptyList()

        val result = ArrayList<Chapter>(heads.size + 1)
        if (addFrontMatter && heads[0].start > 0) {
            result.add(Chapter("扉页", 0, heads[0].start))
        }
        for (i in heads.indices) {
            val end = if (i + 1 < heads.size) heads[i + 1].start else text.length
            result.add(Chapter(heads[i].title, heads[i].start, end))
        }
        return result
    }

    /**
     * 按自定义正则分章：整行**行首**匹配 [pattern] 且行长度 < [maxTitleLength] 视为章节标题。
     * 用于「目录规则模板」与用户自定义规则。
     */
    fun splitByPattern(
        text: String,
        pattern: String,
        minGap: Int = DEFAULT_MIN_GAP,
        maxTitleLength: Int = DEFAULT_MAX_TITLE_LEN,
        addFrontMatter: Boolean = true
    ): List<Chapter> {
        if (text.isEmpty()) return emptyList()
        val regex = runCatching { Regex(pattern) }.getOrNull() ?: return emptyList()

        val lines = TextLines(text)
        val heads = ArrayList<Chapter>()
        var lastStart = -1

        for (i in 0 until lines.count) {
            val lineStart = lines.start(i)
            val raw = text.substring(lineStart, lines.end(i))
            val title = raw.trim()
            if (title.isEmpty() || title.length >= maxTitleLength) continue
            val match = regex.find(title) ?: continue
            if (match.range.first != 0) continue
            if (lastStart >= 0 && lineStart - lastStart < minGap) continue

            heads.add(Chapter(title, lineStart, lines.end(i)))
            lastStart = lineStart
        }

        if (heads.isEmpty()) return emptyList()
        val result = ArrayList<Chapter>(heads.size + 1)
        if (addFrontMatter && heads[0].start > 0) result.add(Chapter("扉页", 0, heads[0].start))
        for (i in heads.indices) {
            val end = if (i + 1 < heads.size) heads[i + 1].start else text.length
            result.add(Chapter(heads[i].title, heads[i].start, end))
        }
        return result
    }

    /** 只统计某个正则能匹配多少章标题（用于规则预览，不构建章节）。 */
    fun countByPattern(
        text: String,
        pattern: String,
        minGap: Int = DEFAULT_MIN_GAP,
        maxTitleLength: Int = DEFAULT_MAX_TITLE_LEN
    ): Int {
        if (text.isEmpty()) return 0
        val regex = runCatching { Regex(pattern) }.getOrNull() ?: return 0
        val lines = TextLines(text)
        var count = 0
        var lastStart = -1
        for (i in 0 until lines.count) {
            val lineStart = lines.start(i)
            val title = text.substring(lineStart, lines.end(i)).trim()
            if (title.isEmpty() || title.length >= maxTitleLength) continue
            val match = regex.find(title) ?: continue
            if (match.range.first != 0) continue
            if (lastStart >= 0 && lineStart - lastStart < minGap) continue
            count++
            lastStart = lineStart
        }
        return count
    }

    /**
     * 合并多条预置规则：任一行首正则命中即算标题。
     * 单条时**原样返回**，这样旧的「按 pattern 反查模板名」逻辑仍然有效。
     */
    fun combinePatterns(patterns: List<String>): String {
        val clean = patterns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return when (clean.size) {
            0 -> ""
            1 -> clean[0]
            else -> clean.joinToString("|") { "(?:$it)" }
        }
    }

    /** 常用目录规则模板（自用为主，覆盖网文常见格式）。 */
    val TEMPLATES: List<TocTemplate> = listOf(
        TocTemplate(
            key = "core",
            name = "标准章节：第X章 / 第X节 / 第X回",
            pattern = "^第\\s*[0-9零一二三四五六七八九十百千万两〇]+\\s*[章节回卷集部篇]"
        ),
        TocTemplate(
            key = "loose",
            name = "宽松：001 标题 / 1、标题 / 卷X",
            pattern = "^(第?\\s*[0-9]{1,4}\\s*[章节回卷集部篇.、]|[卷部篇]\\s*[0-9零一二三四五六七八九十百千]+)"
        ),
        TocTemplate(
            key = "special",
            name = "特殊篇名：序章 / 楔子 / 番外 / 尾声",
            pattern = "^(序章|序言|楔子|引子|前言|后记|尾声|终章|番外|外传|正文)"
        ),
        TocTemplate(
            key = "english",
            name = "英文章节：Chapter 1 / CHAPTER IV",
            pattern = "^(?i)(chapter|part|section)\\s*[0-9ivxlcdm]+"
        ),
        TocTemplate(
            key = "number",
            name = "纯数字行：001 / 1、/ 1.",
            pattern = "^[0-9]{1,4}([\\s、.．:：]|$)"
        ),
        TocTemplate(
            key = "volume",
            name = "分卷：第X卷 / 第X部",
            pattern = "^第\\s*[0-9零一二三四五六七八九十百千两]+\\s*[卷部篇]"
        ),
        TocTemplate(
            key = "bracket",
            name = "方括号：（一）/【第一章】/ [1]",
            pattern = "^[（(【\\[]\\s*第?\\s*[0-9零一二三四五六七八九十百千两]+\\s*[章节回]?\\s*[)）】\\]]"
        )
    )

    /**
     * 从正文里挑出「像章节标题」的行，供 AI 推断 / 用户挑选样例。
     *
     * 与旧实现（只判断是否含「章/回」等字）的区别：要求**行首**命中某个模板，
     * 并排除含多个句读的行（正文）。相同「形状」的标题只保留一条。
     */
    fun candidateHeadings(text: String, limit: Int = 30, maxScanLines: Int = 20000): List<String> {
        if (text.isEmpty()) return emptyList()
        val regexes = TEMPLATES.mapNotNull { runCatching { Regex(it.pattern) }.getOrNull() }
        val lines = TextLines(text)
        val result = LinkedHashSet<String>()
        val shapes = HashSet<String>()
        val scan = minOf(lines.count, maxScanLines)

        for (i in 0 until scan) {
            val title = text.substring(lines.start(i), lines.end(i)).trim()
            if (title.length !in 2..40) continue
            if (looksLikeProse(title)) continue
            val match = regexes.firstNotNullOfOrNull { regex ->
                val m = regex.find(title)
                if (m != null && m.range.first == 0) m else null
            } ?: continue
            // 用「命中片段的形状」去重：第一章 / 第二章 / 第三章 只留一条
            val shape = match.value.replace(NUMERAL_RUN, "#")
            if (!shapes.add(shape)) continue
            result.add(title)
            if (result.size >= limit) break
        }
        return result.toList()
    }

    private val NUMERAL_RUN = Regex("[0-9零〇一二三四五六七八九十百千万两]+")

    /** 含两个以上句读或句末标点收尾的，基本是正文句子。 */
    private fun looksLikeProse(line: String): Boolean {
        var stops = 0
        for (c in line) if (c in "。！？；，、") stops++
        if (stops >= 2) return true
        val last = line.lastOrNull() ?: return true
        return last in "。！？，；"
    }

    /** 给 [com.yunchong.reader.core.text.LineBreaks] 用：判断某行是否是章节标题。 */
    fun titleMatcher(mode: ChapterMode): (String) -> Boolean = { raw ->
        val t = raw.trim()
        t.isNotEmpty() && t.length < DEFAULT_MAX_TITLE_LEN && isTitle(t, mode)
    }

    fun isTitle(title: String, mode: ChapterMode): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        if (FIXED_TITLES.any { it.equals(t, ignoreCase = true) }) return true

        val regex = when (mode) {
            ChapterMode.CORE -> CORE
            ChapterMode.LOOSE -> LOOSE
            ChapterMode.SPECIAL -> SPECIAL
        }
        val maxLead = if (mode == ChapterMode.CORE) 20 else 3
        val match = regex.find(t) ?: return false
        return match.range.first <= maxLead
    }

    fun quality(chapters: List<Chapter>, textLength: Int): ChapterQuality {
        if (chapters.isEmpty()) {
            return ChapterQuality(0, 0, 0, 0, true, false, true)
        }
        var total = 0
        var max = 0
        for (c in chapters) {
            total += c.length
            if (c.length > max) max = c.length
        }
        val avg = total / chapters.size
        return ChapterQuality(
            count = chapters.size,
            avgLength = avg,
            maxLength = max,
            firstOffset = chapters.first().start,
            tooSparse = chapters.size < 3,
            tooLoose = max > MAX_CHAPTER_LENGTH,
            avgOutOfRange = avg !in 500..MAX_AVG_LENGTH
        )
    }

    /**
     * 依次尝试 CORE / LOOSE / SPECIAL，取第一个「章节数 ≥ 3 且平均章长 ≤ 9216」的结果；
     * 都不满足时取平均章长最小的一种（与原应用 `q/u.java:1913-1953` 的策略一致）。
     */
    fun autoDetect(text: String): ChapterDetection {
        val modes = listOf(ChapterMode.CORE, ChapterMode.LOOSE, ChapterMode.SPECIAL)
        var best: Pair<ChapterMode, List<Chapter>>? = null
        var bestAvg = Int.MAX_VALUE

        for (mode in modes) {
            val chapters = split(text, mode)
            val q = quality(chapters, text.length)
            if (chapters.isNotEmpty() && !q.tooSparse && q.avgLength <= MAX_AVG_LENGTH) {
                return ChapterDetection(mode, chapters, q)
            }
            if (chapters.isNotEmpty() && q.avgLength < bestAvg) {
                bestAvg = q.avgLength
                best = mode to chapters
            }
        }

        val chosen = best ?: (ChapterMode.CORE to emptyList())
        return ChapterDetection(chosen.first, chosen.second, quality(chosen.second, text.length))
    }
}
