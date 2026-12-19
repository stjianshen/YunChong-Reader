package com.yunchong.reader.core.chapter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateHeadingsTest {

    private val mixed = """
        《测试之书》
        作者：某人

        作品简介
        这是简介里的一章内容，说这个人走了很远的路，然后停下了。

        第一章 起风
        风起了。

        第二章 落雨
        雨落下来了，他站在屋檐下，看着雨水顺着瓦片流下来，心里想着很多事情。

        第十二章 归途
        天亮了。

        番外一 旧事
        很久以前。
    """.trimIndent()

    @Test
    fun `candidates only contain heading-like lines`() {
        val result = ChapterSplitter.candidateHeadings(mixed, limit = 10)
        assertTrue("应找到标题", result.isNotEmpty())
        assertEquals("第一章 起风", result[0])
        assertTrue(result.any { it.contains("番外") })
        assertFalse("正文句子不应入选", result.any { it.contains("瓦片") })
        assertFalse("简介句子不应入选", result.any { it.contains("走了很远") })
    }

    @Test
    fun `same shape deduplicated`() {
        val text = """
            第一章 起风
            正文。
            第二章 落雨
            正文。
            第三章 归途
            正文。
        """.trimIndent()
        val result = ChapterSplitter.candidateHeadings(text, limit = 10)
        assertEquals("同形状标题只保留一条", 1, result.size)
        assertEquals("第一章 起风", result[0])
    }
}
