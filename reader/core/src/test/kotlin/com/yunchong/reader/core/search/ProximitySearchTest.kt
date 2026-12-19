package com.yunchong.reader.core.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximitySearchTest {

    @Test
    fun `matches multiple keywords within window`() {
        val text = "这是一条真实的章节标题，用来举例"
        val hits = ProximitySearch.search(text, listOf("真实", "标题"), SearchOptions(window = 30))
        assertEquals(1, hits.size)
        assertEquals(4, hits[0].start)
    }

    @Test
    fun `rejects keywords that are too far apart`() {
        val text = "真实" + "字".repeat(100) + "标题"
        val hits = ProximitySearch.search(text, listOf("真实", "标题"), SearchOptions(window = 30))
        assertTrue(hits.isEmpty())
    }

    @Test
    fun `accepts when window is widened`() {
        val text = "真实" + "字".repeat(100) + "标题"
        val hits = ProximitySearch.search(text, listOf("真实", "标题"), SearchOptions(window = 200))
        assertEquals(1, hits.size)
        assertEquals(0, hits[0].start)
    }

    @Test
    fun `single term returns every occurrence`() {
        val text = "真实的标题，真实的描述"
        val hits = ProximitySearch.search(text, listOf("真实"))
        assertEquals(2, hits.size)
        assertEquals(0, hits[0].start)
        assertEquals(6, hits[1].start)
    }

    @Test
    fun `rejects matches crossing chapter boundary`() {
        val text = "真实标题"
        val hits = ProximitySearch.search(
            text,
            listOf("真实", "标题"),
            SearchOptions(window = 30),
            boundaries = intArrayOf(2)
        )
        assertTrue(hits.isEmpty())
    }

    @Test
    fun `keeps matches inside a single chapter`() {
        val text = "第一章真实标题的内容"
        val hits = ProximitySearch.search(
            text,
            listOf("真实", "标题"),
            SearchOptions(window = 30),
            boundaries = intArrayOf(0)
        )
        assertEquals(1, hits.size)
    }

    @Test
    fun `is case insensitive by default`() {
        val hits = ProximitySearch.search("Hello World", listOf("hello"))
        assertEquals(1, hits.size)
        assertEquals(0, hits[0].start)
    }

    @Test
    fun `normalizes full width characters`() {
        val hits = ProximitySearch.search("ＡＢＣ中文", listOf("abc"))
        assertEquals(1, hits.size)
        assertEquals(0, hits[0].start)
        assertEquals(3, hits[0].end)
    }

    @Test
    fun `blank terms yield no hits`() {
        assertTrue(ProximitySearch.search("任意文本", listOf("", "  ")).isEmpty())
    }

    @Test
    fun `deduplicates repeated terms`() {
        val hits = ProximitySearch.search("真实标题", listOf("真实", "真实", "标题"))
        assertEquals(1, hits.size)
        assertEquals(0, hits[0].start)
        assertEquals(4, hits[0].end)
    }

    @Test
    fun `respects max hits cap`() {
        val text = "真实标题".repeat(50)
        val hits = ProximitySearch.search(text, listOf("真实", "标题"), SearchOptions(window = 30, maxHits = 5))
        assertEquals(5, hits.size)
    }
}
