package com.yunchong.reader.core.text

/**
 * 行索引：按 `'\n'` 切分文本，记录每行起止偏移（不含行终止符，兼容 CRLF）。
 *
 * 全书读入内存后（10 MB 量级无压力），所有算法（分章、搜索、换行修复）都基于本索引定位行，
 * 不再需要原应用那套 8 KB 分块——那是 2016 年的内存妥协。
 */
class TextLines(private val text: String) {

    private val starts: IntArray

    init {
        var n = 1
        for (c in text) if (c == '\n') n++
        starts = IntArray(n)
        var idx = 1
        for (i in text.indices) {
            if (text[i] == '\n') starts[idx++] = i + 1
        }
    }

    val count: Int get() = starts.size

    fun start(line: Int): Int = starts[line]

    /** 行尾（exclusive），已剔除 `\r` 与 `\n`。 */
    fun end(line: Int): Int {
        val s = starts[line]
        val boundary = if (line + 1 < starts.size) starts[line + 1] - 1 else text.length
        var e = boundary
        if (e > s && text[e - 1] == '\r') e--
        return e
    }

    fun length(line: Int): Int = end(line) - start(line)

    fun line(line: Int): String = text.substring(start(line), end(line))

    /** 返回 offset 所在的行号；越界时钳到首/末行。 */
    fun lineOf(offset: Int): Int {
        if (offset <= 0) return 0
        if (offset >= text.length) return starts.size - 1
        var lo = 0
        var hi = starts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }
}
