package com.yunchong.reader.core.search

/**
 * 搜索归一化：**逐字符 1:1**，因此归一化后的偏移与原文完全一致，无需映射表。
 *
 * 已实现：ASCII 大小写折叠、全角 ASCII → 半角。
 * 未实现（TODO）：简繁互转，需要原应用的 `zh2Hans/zh2Hant.properties`（见 docs/DESIGN.md §5.6.3）。
 */
object SearchNormalizer {

    fun normalize(src: CharSequence): String {
        val sb = StringBuilder(src.length)
        for (c in src) sb.append(normalizeChar(c))
        return sb.toString()
    }

    fun normalizeChar(c: Char): Char {
        var ch = c
        // 全角 ASCII（！到 ～）转半角
        if (ch in '\uFF01'..'\uFF5E') {
            ch = (ch.code - 0xFEE0).toChar()
        }
        // ASCII 大写转小写
        if (ch in 'A'..'Z') {
            ch = (ch.code + 32).toChar()
        }
        return ch
    }
}
