package com.yunchong.reader.core.chapter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterSplitterTest {

    private fun sample(): String = buildString {
        append("第一章 初入江湖\n")
        repeat(40) { append("他推开门，看见院子里站着一个人。\n") }
        append("第二章 夜行\n")
        repeat(40) { append("天刚蒙蒙亮，雾气还没散尽的时候。\n") }
        append("第三章 归途\n")
        repeat(40) { append("他忽然想起很多年前的那个清晨。\n") }
    }

    @Test
    fun `detects chapters with core mode`() {
        val chapters = ChapterSplitter.split(sample(), ChapterMode.CORE)
        assertEquals(3, chapters.size)
        assertEquals("第一章 初入江湖", chapters[0].title)
        assertEquals("第二章 夜行", chapters[1].title)
        assertEquals("第三章 归途", chapters[2].title)
        assertEquals(0, chapters[0].start)
        assertEquals(chapters[1].start, chapters[0].end)
    }

    @Test
    fun `adds front matter when first chapter is not at start`() {
        val text = "这是扉页上的一段介绍文字。\n" + sample()
        val chapters = ChapterSplitter.split(text, ChapterMode.CORE)
        assertEquals(4, chapters.size)
        assertEquals("扉页", chapters[0].title)
        assertEquals(0, chapters[0].start)
    }

    @Test
    fun `recognizes fixed titles`() {
        val text = "引子\n" + "正文内容示例文字。\n".repeat(60) +
            "第一章 开始\n" + "正文内容示例文字。\n".repeat(60)
        val chapters = ChapterSplitter.split(text, ChapterMode.CORE)
        assertTrue(chapters.any { it.title == "引子" })
    }

    @Test
    fun `rejects chapters that are too close`() {
        val text = "第一章 甲\n" + "正文内容\n".repeat(2) +
            "第二章 乙\n" + "正文\n".repeat(80)
        val chapters = ChapterSplitter.split(text, ChapterMode.CORE)
        assertEquals(1, chapters.size)
    }

    @Test
    fun `isTitle recognizes common forms`() {
        assertTrue(ChapterSplitter.isTitle("第一章 初入江湖", ChapterMode.CORE))
        assertTrue(ChapterSplitter.isTitle("第12节", ChapterMode.CORE))
        assertTrue(ChapterSplitter.isTitle("引子", ChapterMode.CORE))
        assertFalse(ChapterSplitter.isTitle("他推开门，看见院子里站着一个人。", ChapterMode.CORE))
        assertFalse(ChapterSplitter.isTitle("", ChapterMode.CORE))
    }

    @Test
    fun `autoDetect picks a mode and reports quality`() {
        val detection = ChapterSplitter.autoDetect(sample())
        assertEquals(ChapterMode.CORE, detection.mode)
        assertEquals(3, detection.chapters.size)
        assertFalse(detection.quality.tooSparse)
        assertFalse(detection.quality.tooLoose)
        assertTrue(detection.quality.avgLength in 500..ChapterSplitter.MAX_AVG_LENGTH)
        assertTrue(detection.quality.passes)
    }

    @Test
    fun `quality flags oversized chapter`() {
        val chapters = listOf(
            Chapter("第一章", 0, 100),
            Chapter("第二章", 100, 200),
            Chapter("第三章", 200, 200 + 60_000)
        )
        val q = ChapterSplitter.quality(chapters, 60_200)
        assertTrue(q.tooLoose)
        assertFalse(q.passes)
    }

    @Test
    fun `titleMatcher works as injectable predicate`() {
        val matcher = ChapterSplitter.titleMatcher(ChapterMode.CORE)
        assertTrue(matcher("第三章 归途"))
        assertFalse(matcher("他推开门。"))
    }
}
