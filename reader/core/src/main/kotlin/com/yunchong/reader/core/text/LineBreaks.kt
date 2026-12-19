package com.yunchong.reader.core.text

import java.util.BitSet

/**
 * 修复「错误断行」：把被硬折行的一段话合并回一行。
 *
 * 规则（详见 docs/DESIGN.md §5.6.2）：
 * 1. 当前行与下一行都非空；
 * 2. 当前行不以句子终止符结尾（`，` `、` `：` **不算**终止符）；
 * 3. 下一行不是章节标题；
 * 4. 下一行不是段首缩进开头（缩进视为新段落）；
 * 5. 当前（累积）行长度 ≥ [RepairOptions.minLineLength]；
 * 6. 下一行非空。
 *
 * 合并 = 删除行终止符与续行缩进。**不插入字符**，因此只产生「删除」，
 * 偏移映射只需记录被删位置即可双向精确换算。
 */
data class RepairOptions(
    val minLineLength: Int = 10,
    val respectIndent: Boolean = true,
    val skipChapterTitles: Boolean = true,
    /** 由调用方注入章节标题判定（复用 [com.yunchong.reader.core.chapter.ChapterSplitter]）。 */
    val isChapterTitle: (String) -> Boolean = { false }
)

class RepairResult internal constructor(
    val text: String,
    private val deleted: IntArray,
    val mergedCount: Int
) {

    val deletedOffsets: IntArray get() = deleted

    /** 原始偏移 → 修复后偏移（对未被删除的位置精确）。 */
    fun mapForward(originalOffset: Int): Int {
        if (originalOffset <= 0) return 0
        return originalOffset - lowerBound(deleted, originalOffset)
    }

    /** 修复后偏移 → 原始偏移（结果为未被删除的位置）。 */
    fun mapBackward(repairedOffset: Int): Int {
        if (repairedOffset <= 0) return 0
        var lo = repairedOffset
        var hi = repairedOffset + deleted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (mid - lowerBound(deleted, mid) >= repairedOffset) hi = mid else lo = mid + 1
        }
        // 一段连续的删除位置可能与后一个存活位置有相同的映射值，
        // 因此二分落点若落在被删位置上，需要向后跳到真正存活的那个字符。
        var position = lo
        while (isDeleted(position)) position++
        return position
    }

    private fun isDeleted(position: Int): Boolean {
        if (deleted.isEmpty()) return false
        val index = lowerBound(deleted, position)
        return index < deleted.size && deleted[index] == position
    }

    private fun lowerBound(arr: IntArray, value: Int): Int {
        var lo = 0
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < value) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

object LineBreaks {

    private const val FULLWIDTH_SPACE = '\u3000'

    private const val TERMINATORS = "。！？；…—.!?;~～"
    private const val CLOSERS = "”’』」】）》\"'"

    fun repair(text: String, options: RepairOptions = RepairOptions()): RepairResult {
        if (text.isEmpty()) return RepairResult(text, IntArray(0), 0)

        val lines = TextLines(text)
        if (lines.count < 2) return RepairResult(text, IntArray(0), 0)

        val typicalLength = medianLineLength(text, lines)
        val mergeFlags = BooleanArray(lines.count - 1)
        val buffer = StringBuilder()

        for (i in 0 until lines.count) {
            val isContinuation = i > 0 && mergeFlags[i - 1]
            if (!isContinuation) {
                buffer.setLength(0)
                buffer.append(text, lines.start(i), lines.end(i))
            } else {
                val contentStart = skipIndent(text, lines.start(i), lines.end(i))
                buffer.append(text, contentStart, lines.end(i))
            }

            if (i < lines.count - 1) {
                val next = text.substring(lines.start(i + 1), lines.end(i + 1))
                // 当前行是否「接近整行宽」—— 硬换行的行通常接近满宽，段落末行往往短
                val nearFullWidth = typicalLength > 0 && buffer.trimEnd().length >= typicalLength * 0.9
                mergeFlags[i] = shouldMerge(buffer, next, options, nearFullWidth)
            }
        }

        var merged = 0
        for (flag in mergeFlags) if (flag) merged++
        if (merged == 0) return RepairResult(text, IntArray(0), 0)

        val deletedBits = BitSet(text.length)
        for (i in mergeFlags.indices) {
            if (!mergeFlags[i]) continue
            // 行尾空白：换行符前面常常还夹着空格/全角空格，合并后会变成句中空洞
            val trimFrom = trailingWhitespaceStart(text, lines.start(i), lines.end(i))
            for (p in trimFrom until lines.end(i)) deletedBits.set(p)
            // 删除行终止符
            for (p in lines.end(i) until lines.start(i + 1)) deletedBits.set(p)
            // 删除续行缩进
            val contentStart = skipIndent(text, lines.start(i + 1), lines.end(i + 1))
            for (p in lines.start(i + 1) until contentStart) deletedBits.set(p)
        }

        val deletedCount = deletedBits.cardinality()
        val out = StringBuilder(text.length - deletedCount)
        var p = 0
        while (p < text.length) {
            if (!deletedBits.get(p)) out.append(text[p])
            p++
        }

        val deleted = IntArray(deletedCount)
        var k = 0
        var idx = deletedBits.nextSetBit(0)
        while (idx >= 0) {
            deleted[k++] = idx
            idx = deletedBits.nextSetBit(idx + 1)
        }

        return RepairResult(out.toString(), deleted, merged)
    }

    private fun shouldMerge(
        current: CharSequence,
        next: String,
        options: RepairOptions,
        nearFullWidth: Boolean
    ): Boolean {
        if (next.isEmpty()) return false

        val nextTrim = next.trim()
        if (nextTrim.isEmpty()) return false
        // 章节标题既不能被并入上一行，也不能把正文并进自己
        if (options.skipChapterTitles) {
            if (options.isChapterTitle(nextTrim)) return false
            val currentTrim = current.toString().trim()
            if (currentTrim.isNotEmpty() && options.isChapterTitle(currentTrim)) return false
        }
        // 缩进通常代表新段落；但当上一行接近满宽时，更可能是硬换行，允许合并
        if (options.respectIndent && hasLeadingIndent(next) && !nearFullWidth) return false

        var end = current.length
        while (end > 0 && current[end - 1].isWhitespace()) end--
        if (end < options.minLineLength) return false

        return !endsWithTerminator(current, end)
    }

    /** 非空行的行长中位数（采样前 5000 行，够用且快）。 */
    private fun medianLineLength(text: String, lines: TextLines): Int {
        val sample = ArrayList<Int>(minOf(lines.count, 5000))
        val limit = minOf(lines.count, 5000)
        for (i in 0 until limit) {
            val len = (lines.end(i) - lines.start(i))
            if (len > 0) sample.add(len)
        }
        if (sample.isEmpty()) return 0
        sample.sort()
        return sample[sample.size / 2]
    }

    private fun hasLeadingIndent(line: String): Boolean {
        if (line.isEmpty()) return false
        if (line[0] == FULLWIDTH_SPACE || line[0] == '\t') return true
        return line.length >= 2 && line[0] == ' ' && line[1] == ' '
    }

    private fun skipIndent(text: String, from: Int, to: Int): Int {
        var k = from
        while (k < to) {
            val c = text[k]
            if (c == ' ' || c == FULLWIDTH_SPACE || c == '\t') k++ else break
        }
        return k
    }

    /** 行尾连续的空白起点（用于合并时一并删掉）。 */
    private fun trailingWhitespaceStart(text: String, from: Int, to: Int): Int {
        var k = to
        while (k > from) {
            val c = text[k - 1]
            if (c == ' ' || c == FULLWIDTH_SPACE || c == '\t') k-- else break
        }
        return k
    }

    /** 先剥掉尾部成对收尾符号（引号/括号），再看是否以句终符结尾。 */
    private fun endsWithTerminator(current: CharSequence, endExclusive: Int): Boolean {
        var i = endExclusive - 1
        while (i >= 0 && CLOSERS.indexOf(current[i]) >= 0) i--
        if (i < 0) return false
        return TERMINATORS.indexOf(current[i]) >= 0
    }
}
