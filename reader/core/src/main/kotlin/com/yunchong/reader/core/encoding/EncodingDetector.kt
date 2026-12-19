package com.yunchong.reader.core.encoding

/**
 * 探测出的文本字符集。命名对应 `Charset.forName(javaName)`。
 */
enum class TextCharset(val javaName: String) {
    ASCII("US-ASCII"),
    UTF_8("UTF-8"),
    UTF_16LE("UTF-16LE"),
    UTF_16BE("UTF-16BE"),
    GB2312("GB2312"),
    BIG5("BIG5"),
    ISO_8859_1("ISO-8859-1");

    val isUtf16: Boolean
        get() = this == UTF_16LE || this == UTF_16BE
}

/**
 * @param bomLength 需要跳过的 BOM 字节数，0 表示无 BOM
 * @param confidence 仅用于日志/调试，0..1
 */
data class EncodingGuess(
    val charset: TextCharset,
    val bomLength: Int = 0,
    val confidence: Float = 0f
)

/**
 * TXT 编码探测，移植自原应用 `q/u.java:134-279` 的三层策略：
 * BOM → UTF-8 结构校验（含纯 ASCII 延伸扫描）→ GB2312/BIG5 比例判定。
 *
 * 纯 Kotlin，无 Android 依赖，可在 JVM 上单测。
 */
object EncodingDetector {

    /** 头部采样字节数 */
    const val HEAD_SAMPLE = 512

    /** 纯 ASCII 时向后扫描的窗口大小 */
    private const val ASCII_SCAN_STEP = 500

    /** 发现高位字节后用于判定的窗口 */
    private const val GB_WINDOW = 512

    /** GB 双字节占比阈值：>= 判 GB2312，否则 BIG5 */
    private const val GB_RATIO_THRESHOLD = 0.65f

    fun detect(bytes: ByteArray, length: Int = bytes.size): EncodingGuess {
        val n = minOf(length.coerceAtLeast(0), bytes.size)
        if (n == 0) return EncodingGuess(TextCharset.UTF_8, 0, 0f)

        detectBom(bytes, n)?.let { return it }

        val head = minOf(n, HEAD_SAMPLE)
        return when (utf8State(bytes, 0, head)) {
            Utf8State.INVALID -> guessAnsi(bytes, 0, head)
            Utf8State.VALID -> EncodingGuess(TextCharset.UTF_8, 0, 0.95f)
            Utf8State.ASCII -> scanForHighByte(bytes, head, n)
        }
    }

    // ---------------------------------------------------------------- BOM

    private fun detectBom(b: ByteArray, n: Int): EncodingGuess? {
        if (n >= 3 && u(b[0]) == 0xEF && u(b[1]) == 0xBB && u(b[2]) == 0xBF) {
            return EncodingGuess(TextCharset.UTF_8, 3, 1f)
        }
        if (n >= 2 && u(b[0]) == 0xFF && u(b[1]) == 0xFE) {
            return EncodingGuess(TextCharset.UTF_16LE, 2, 1f)
        }
        if (n >= 2 && u(b[0]) == 0xFE && u(b[1]) == 0xFF) {
            return EncodingGuess(TextCharset.UTF_16BE, 2, 1f)
        }
        return null
    }

    // ------------------------------------------------------- ASCII 延伸扫描

    private fun scanForHighByte(b: ByteArray, from: Int, n: Int): EncodingGuess {
        var pos = from
        while (pos < n) {
            val end = minOf(pos + ASCII_SCAN_STEP, n)
            for (i in pos until end) {
                if (u(b[i]) >= 0x80) {
                    val winEnd = minOf(i + GB_WINDOW, n)
                    return when (utf8State(b, i, winEnd)) {
                        Utf8State.INVALID -> guessAnsi(b, i, winEnd)
                        else -> EncodingGuess(TextCharset.UTF_8, 0, 0.9f)
                    }
                }
            }
            pos = end
        }
        return EncodingGuess(TextCharset.ASCII, 0, 0.9f)
    }

    // ------------------------------------------------------- UTF-8 结构校验

    private enum class Utf8State { ASCII, VALID, INVALID }

    private fun utf8State(b: ByteArray, from: Int, to: Int): Utf8State {
        var i = from
        var hasHigh = false
        while (i < to) {
            val c = u(b[i])
            if (c < 0x80) {
                i++
                continue
            }
            hasHigh = true
            val (extra, min2, max2) = when {
                c in 0xC2..0xDF -> Triple(1, 0x80, 0xBF)
                c == 0xE0 -> Triple(2, 0xA0, 0xBF)
                c == 0xED -> Triple(2, 0x80, 0x9F)
                c in 0xE1..0xEF -> Triple(2, 0x80, 0xBF)
                c == 0xF0 -> Triple(3, 0x90, 0xBF)
                c == 0xF4 -> Triple(3, 0x80, 0x8F)
                c in 0xF1..0xF3 -> Triple(3, 0x80, 0xBF)
                else -> return Utf8State.INVALID // 0x80..0xC1、0xF5..0xFF
            }
            // 采样窗口边界截断：当作有效，交给后续窗口
            if (i + extra >= to) break
            val t1 = u(b[i + 1])
            if (t1 < min2 || t1 > max2) return Utf8State.INVALID
            for (k in 2..extra) {
                if (u(b[i + k]) !in 0x80..0xBF) return Utf8State.INVALID
            }
            i += extra + 1
        }
        return if (hasHigh) Utf8State.VALID else Utf8State.ASCII
    }

    // ------------------------------------------------- GB2312 / BIG5 比例判定

    private fun guessAnsi(b: ByteArray, from: Int, to: Int): EncodingGuess {
        val (pairs, gbPairs) = countDoubleBytes(b, from, to)
        if (pairs == 0) return EncodingGuess(TextCharset.ISO_8859_1, 0, 0.3f)
        val ratio = gbPairs.toFloat() / pairs
        return if (ratio >= GB_RATIO_THRESHOLD) {
            EncodingGuess(TextCharset.GB2312, 0, ratio)
        } else {
            EncodingGuess(TextCharset.BIG5, 0, 1f - ratio)
        }
    }

    /**
     * 统计双字节序列总数与其中落在 GB2312 常见区间的数量。
     * GB2312：lead 0xA1..0xF7，trail 0xA1..0xFE。
     */
    private fun countDoubleBytes(b: ByteArray, from: Int, to: Int): Pair<Int, Int> {
        var pairs = 0
        var gbPairs = 0
        var i = from
        while (i < to) {
            val lead = u(b[i])
            if (lead < 0x81) {
                i++
                continue
            }
            if (i + 1 >= to) break
            val trail = u(b[i + 1])
            val validTrail = trail in 0x40..0xFE && trail != 0x7F
            if (!validTrail) {
                i++
                continue
            }
            pairs++
            if (lead in 0xA1..0xF7 && trail in 0xA1..0xFE) gbPairs++
            i += 2
        }
        return pairs to gbPairs
    }

    private fun u(b: Byte): Int = b.toInt() and 0xFF
}
