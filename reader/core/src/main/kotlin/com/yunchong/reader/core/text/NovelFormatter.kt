package com.yunchong.reader.core.text

/**
 * 小说「智能格式化」的纯文本实现。
 *
 * 只处理段落结构（缩进、行首行尾空白、空行），**不改动正文里的字、标点和句内空格**：
 * - 所有行先去掉行首已有的杂乱缩进（全角空格 / 半角空格 / Tab / 不换行空格），再统一加上指定缩进，
 *   不会出现「原来的缩进 + 新缩进」越缩越多；
 * - 章节标题、分隔线等结构行由调用方传入的 [isHeading] 判定，不缩进；
 * - 空行按需折叠，行尾空白清理，Windows \r\n 统一成 \n；
 * - 返回改动统计和若干 (原文, 结果) 样例，供界面先预览再决定是否应用。
 */
data class NovelFormatOptions(
    /** 正文段首缩进，默认两个全角空格；空串 = 不缩进。 */
    val indent: String = "\u3000\u3000",
    /** 章节标题 / 分隔线不缩进。 */
    val skipHeadings: Boolean = true,
    /** 去掉空行（段间距由阅读器排版设置控制）。 */
    val collapseBlankLines: Boolean = true
)

data class FormatSample(
    val before: String,
    val after: String
)

data class NovelFormatResult(
    val text: String,
    /** 按正文处理的段数。 */
    val paragraphs: Int,
    /** 识别为章节标题 / 分隔线、没有缩进的结构行数。 */
    val headings: Int,
    /** 与原文不同的行数。 */
    val changedLines: Int,
    /** 从行首行尾清掉的空白字符数（含已有缩进）。 */
    val trimmedChars: Int,
    val samples: List<FormatSample> = emptyList()
) {
    val changed: Boolean get() = changedLines > 0
}

object NovelFormatter {

    private fun isGap(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\u3000' || c == '\u00A0' ||
            c == '\u2002' || c == '\u2003' || c == '\u2009' || c == '\uFEFF'

    fun format(
        text: String,
        options: NovelFormatOptions = NovelFormatOptions(),
        maxSamples: Int = 6,
        isHeading: (String) -> Boolean = { false }
    ): NovelFormatResult {
        if (text.isEmpty()) return NovelFormatResult(text, 0, 0, 0, 0)

        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val trailingNewline = normalized.endsWith('\n')
        val rawLines = normalized.split('\n')
        val lines = if (trailingNewline) rawLines.dropLast(1) else rawLines

        val out = ArrayList<String>(lines.size)
        val samples = ArrayList<FormatSample>(minOf(maxSamples, 16))
        var paragraphs = 0
        var headings = 0
        var changedLines = 0
        var trimmedChars = 0

        for (raw in lines) {
            val content = raw.trim { isGap(it) }
            val gapChars = raw.length - content.length
            if (content.isEmpty()) {
                // 被丢掉的空行本身也是「清理掉的空白」
                trimmedChars += gapChars
                if (!options.collapseBlankLines) out.add("")
                continue
            }
            val heading = options.skipHeadings && isHeading(content)
            if (heading) headings++ else paragraphs++
            val after = if (heading) content else options.indent + content
            // 只统计「净减少」的空白：统一加上的缩进不算清理；标题行不加缩进，清掉的都算
            val indentLength = if (heading) 0 else options.indent.length
            trimmedChars += (gapChars - indentLength).coerceAtLeast(0)
            if (after != raw) {
                changedLines++
                if (samples.size < maxSamples) samples.add(FormatSample(raw, after))
            }
            out.add(after)
        }

        val sb = StringBuilder(text.length + 64)
        for ((index, line) in out.withIndex()) {
            if (index > 0) sb.append('\n')
            sb.append(line)
        }
        if (trailingNewline && out.isNotEmpty()) sb.append('\n')

        return NovelFormatResult(
            text = sb.toString(),
            paragraphs = paragraphs,
            headings = headings,
            changedLines = changedLines,
            trimmedChars = trimmedChars,
            samples = samples
        )
    }

    private const val DIVIDER_PUNCT = "*＊-－_＿=＝~～—–…·•◇◆☆★※#＃+＋/／\\|｜"

    /**
     * 是否是分隔线：整行只由 `* - _ = ~ — …` 之类的符号（允许夹空格）组成，且至少 3 个符号。
     * 两字符的 `——` / `……` 也是常见分节线，单独放行。
     */
    fun looksLikeDivider(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        var signs = 0
        for (c in t) {
            if (c == ' ' || c == '\t' || c == '\u3000') continue
            if (c !in DIVIDER_PUNCT) return false
            signs++
        }
        if (signs >= 3) return true
        return signs == 2 && t.length == 2 &&
            (t.all { it == '—' || it == '－' || it == '-' } || t.all { it == '…' || it == '.' })
    }
}
