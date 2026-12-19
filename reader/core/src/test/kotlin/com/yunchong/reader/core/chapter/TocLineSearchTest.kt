package com.yunchong.reader.core.chapter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TocLineSearchTest {

    private val text = listOf(
        "第一章 起风",
        "第二章 落雨",
        "第一章 起风",
        "这是一段很长的正文，里面包含章这个字和很多很多其他的内容，用来验证默认只搜短行，所以它必须长于四十个字符才能被默认过滤掉。",
        "番外 旧事",
        "Chapter 1 The Night",
        "番外 旧事"
    ).joinToString("\n")

    @Test
    fun `any mode matches lines containing at least one keyword`() {
        val result = TocLineSearch.search(text, listOf("章", "番外"), TocLineSearch.Mode.ANY)
        val lines = result.hits.map { it.line }
        assertEquals(listOf("第一章 起风", "第二章 落雨", "番外 旧事"), lines)
        assertEquals(3, result.total)
    }

    @Test
    fun `all mode requires every keyword`() {
        val result = TocLineSearch.search(text, listOf("第", "章"), TocLineSearch.Mode.ALL)
        assertEquals(listOf("第一章 起风", "第二章 落雨"), result.hits.map { it.line })
    }

    @Test
    fun `identical lines are deduplicated with count and first line number`() {
        val result = TocLineSearch.search(text, listOf("起风"), TocLineSearch.Mode.ANY)
        assertEquals(1, result.hits.size)
        val hit = result.hits.first()
        assertEquals("第一章 起风", hit.line)
        assertEquals(2, hit.occurrences)
        assertEquals(1, hit.lineNumber)
    }

    @Test
    fun `search is case insensitive for english`() {
        val result = TocLineSearch.search(text, listOf("chapter"), TocLineSearch.Mode.ANY)
        assertEquals(listOf("Chapter 1 The Night"), result.hits.map { it.line })
    }

    @Test
    fun `long prose lines are excluded by default`() {
        val defaultResult = TocLineSearch.search(text, listOf("章"), TocLineSearch.Mode.ANY)
        assertTrue(defaultResult.hits.none { it.line.contains("很长的正文") })

        val all = TocLineSearch.search(
            text, listOf("章"), TocLineSearch.Mode.ANY, maxLineLength = Int.MAX_VALUE
        )
        assertTrue(all.hits.any { it.line.contains("很长的正文") })
    }

    @Test
    fun `limit truncates hits but keeps total`() {
        val result = TocLineSearch.search(text, listOf("第", "番外"), TocLineSearch.Mode.ANY, limit = 2)
        assertEquals(2, result.hits.size)
        assertEquals(3, result.total)
    }

    @Test
    fun `blank keywords return empty`() {
        assertTrue(TocLineSearch.search(text, listOf(" ", ""), TocLineSearch.Mode.ANY).hits.isEmpty())
        assertTrue(TocLineSearch.search("", listOf("章"), TocLineSearch.Mode.ANY).hits.isEmpty())
    }
}
