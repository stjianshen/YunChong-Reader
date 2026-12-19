package com.yunchong.reader.core.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AhoCorasickTest {

    @Test
    fun `finds overlapping patterns`() {
        val ac = AhoCorasick(listOf("he", "she", "his", "hers"))
        val found = ac.findAll("ushers")
            .map { "${it.pattern}:${it.start}-${it.end}" }
            .toSet()
        assertEquals(setOf("1:1-4", "0:2-4", "3:2-6"), found)
    }

    @Test
    fun `returns nothing when no pattern matches`() {
        val ac = AhoCorasick(listOf("xyz", "abc"))
        assertTrue(ac.findAll("hello world").isEmpty())
    }

    @Test
    fun `respects per pattern limit`() {
        val ac = AhoCorasick(listOf("aa"))
        val occurrences = ac.findAll("aaaa", limitPerPattern = 2)
        assertEquals(2, occurrences.size)
    }

    @Test
    fun `handles empty and blank patterns`() {
        val ac = AhoCorasick(listOf("", "中"))
        val occurrences = ac.findAll("中文")
        assertEquals(1, occurrences.size)
        assertEquals(0, occurrences[0].start)
        assertEquals(1, occurrences[0].end)
    }

    @Test
    fun `finds multiple occurrences in chinese text`() {
        val ac = AhoCorasick(listOf("真实", "标题"))
        // "真实的标题，真实的描述"：真实 ×2 + 标题 ×1
        val occurrences = ac.findAll("真实的标题，真实的描述")
        assertEquals(3, occurrences.size)
    }
}
