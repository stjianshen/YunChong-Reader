package com.yunchong.reader.core.text

/**
 * 简繁转换。
 *
 * 映射表来自原版 APK 自带资源（`zh2Hans.properties` / `zh2Hant.properties`），
 * 构建时转成 UTF-8 的 `key\tvalue` 表放在 `core/src/main/resources/tradsimpl/`：
 * - `t2s.tsv` 繁 → 简（5384 条）
 * - `s2t.tsv` 简 → 繁（9154 条）
 *
 * 表里既有单字也有词组（最长 12 字），转换用「最长匹配优先」。
 */
object TradSimpl {

    private class Table(entries: Map<String, String>) {
        /** 首字 → 以该字开头的所有 key（按长度降序，保证最长匹配）。 */
        val byFirst: Map<Char, List<String>> = buildMap<Char, MutableList<String>> {
            for (key in entries.keys) {
                if (key.isEmpty()) continue
                getOrPut(key[0]) { ArrayList() }.add(key)
            }
            for (list in values) list.sortByDescending { it.length }
        }
        val map: Map<String, String> = entries
    }

    private val simplified: Table by lazy { load("t2s.tsv") }
    private val traditional: Table by lazy { load("s2t.tsv") }

    private fun load(name: String): Table {
        val entries = HashMap<String, String>(10240)
        val stream = TradSimpl::class.java.getResourceAsStream("/tradsimpl/$name")
        if (stream != null) {
            stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    entries[line.substring(0, tab)] = line.substring(tab + 1)
                }
            }
        }
        return Table(entries)
    }

    /** 繁 → 简。 */
    fun toSimplified(text: String): String = convert(text, simplified)

    /** 简 → 繁。 */
    fun toTraditional(text: String): String = convert(text, traditional)

    /** 只统计会被改动的字符数（用于预览，不构建整段新文本）。 */
    fun countChanges(text: String, toSimplified: Boolean): Int {
        val table = if (toSimplified) simplified else traditional
        var i = 0
        var changed = 0
        while (i < text.length) {
            val keys = table.byFirst[text[i]]
            var matched: String? = null
            if (keys != null) {
                for (key in keys) {
                    if (i + key.length <= text.length && text.regionMatches(i, key, 0, key.length)) {
                        matched = key
                        break
                    }
                }
            }
            if (matched != null) {
                if (table.map[matched] != matched) changed++
                i += matched.length
            } else {
                i++
            }
        }
        return changed
    }

    private fun convert(text: String, table: Table): String {
        if (text.isEmpty() || table.byFirst.isEmpty()) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val keys = table.byFirst[c]
            var matched: String? = null
            if (keys != null) {
                for (key in keys) {
                    if (i + key.length <= text.length && text.regionMatches(i, key, 0, key.length)) {
                        matched = key
                        break
                    }
                }
            }
            if (matched != null) {
                sb.append(table.map[matched])
                i += matched.length
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
