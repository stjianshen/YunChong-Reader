package com.yunchong.reader.core.chapter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TocRuleTest {

    private val chinese = """
        书名：测试
        作者：某人

        第一章 开端
        正文内容一。
        这一行不是标题，长度也够。

        第二章 转折
        正文内容二。

        第三章 结局
        正文内容三。
    """.trimIndent()

    private val english = """
        Chapter 1 The Night
        The night was dark.

        Chapter 2 The Return
        He came back.

        Chapter 3 The Road
        He walked away.
    """.trimIndent()

    @Test
    fun `standard pattern finds chinese chapters`() {
        val template = ChapterSplitter.TEMPLATES.first { it.key == "core" }
        val chapters = ChapterSplitter.splitByPattern(chinese, template.pattern, minGap = 1)
        // 扉页 + 3 章
        assertEquals(4, chapters.size)
        assertEquals("第一章 开端", chapters[1].title)
        assertEquals("第三章 结局", chapters[3].title)
    }

    @Test
    fun `english pattern finds chapter headings`() {
        val template = ChapterSplitter.TEMPLATES.first { it.key == "english" }
        val chapters = ChapterSplitter.splitByPattern(english, template.pattern, minGap = 1)
        assertEquals(3, chapters.size)
        assertEquals("Chapter 1 The Night", chapters[0].title)
    }

    @Test
    fun `number pattern matches leading digits`() {
        val text = """
            001 开场
            内容。
            002 发展
            内容。
        """.trimIndent()
        val template = ChapterSplitter.TEMPLATES.first { it.key == "number" }
        val chapters = ChapterSplitter.splitByPattern(text, template.pattern, minGap = 1)
        assertEquals(2, chapters.size)
        assertEquals("001 开场", chapters[0].title)
    }

    @Test
    fun `count matches split result`() {
        val template = ChapterSplitter.TEMPLATES.first { it.key == "core" }
        val count = ChapterSplitter.countByPattern(chinese, template.pattern, minGap = 1)
        val split = ChapterSplitter.splitByPattern(chinese, template.pattern, minGap = 1)
        // split 里多一个「扉页」
        assertEquals(split.size - 1, count)
    }

    @Test
    fun `invalid pattern yields empty`() {
        assertTrue(ChapterSplitter.splitByPattern(chinese, "([", minGap = 1).isEmpty())
        assertEquals(0, ChapterSplitter.countByPattern(chinese, "([", minGap = 1))
    }

    @Test
    fun `templates have unique keys and valid regex`() {
        val keys = ChapterSplitter.TEMPLATES.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        ChapterSplitter.TEMPLATES.forEach { template ->
            assertTrue("模板正则应可编译: ${template.key}", runCatching { Regex(template.pattern) }.isSuccess)
        }
    }

    @Test
    fun `short name strips example after colon`() {
        val core = ChapterSplitter.TEMPLATES.first { it.key == "core" }
        assertEquals("标准章节", core.shortName)
        val volume = ChapterSplitter.TEMPLATES.first { it.key == "volume" }
        assertEquals("分卷", volume.shortName)
    }

    @Test
    fun `single pattern is returned unchanged`() {
        val core = ChapterSplitter.TEMPLATES.first { it.key == "core" }.pattern
        assertEquals(core, ChapterSplitter.combinePatterns(listOf(core)))
    }

    @Test
    fun `combined patterns match any selected preset`() {
        val text = """
            第一章 开端
            内容。
            番外一 旧事
            往事如烟。
            第二章 结局
            内容。
        """.trimIndent()
        val core = ChapterSplitter.TEMPLATES.first { it.key == "core" }.pattern
        val special = ChapterSplitter.TEMPLATES.first { it.key == "special" }.pattern
        val combined = ChapterSplitter.combinePatterns(listOf(core, special))

        assertEquals(3, ChapterSplitter.countByPattern(text, combined, minGap = 1))
        val chapters = ChapterSplitter.splitByPattern(text, combined, minGap = 1)
        assertTrue("应同时识别普通章与番外", chapters.any { it.title == "番外一 旧事" })
    }

    @Test
    fun `combined pattern handles inline case flag`() {
        val text = """
            Chapter 1 The Night
            The night was dark.

            第一章 开端
            正文。
        """.trimIndent()
        val english = ChapterSplitter.TEMPLATES.first { it.key == "english" }.pattern
        val core = ChapterSplitter.TEMPLATES.first { it.key == "core" }.pattern
        val combined = ChapterSplitter.combinePatterns(listOf(english, core))

        assertTrue("组合正则必须可编译", runCatching { Regex(combined) }.isSuccess)
        assertEquals(2, ChapterSplitter.countByPattern(text, combined, minGap = 1))
    }
}
