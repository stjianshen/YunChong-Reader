package com.yunchong.reader.core.text

import com.yunchong.reader.core.chapter.ChapterSplitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 章节标题既不能被吞进上一段，也不能把正文并进自己。 */
class LineBreaksTitleTest {

    private val options = RepairOptions(
        minLineLength = 2,
        respectIndent = false,
        skipChapterTitles = true,
        isChapterTitle = ChapterSplitter.titleMatcher(com.yunchong.reader.core.chapter.ChapterMode.CORE)
    )

    @Test
    fun `chapter title is not merged into previous paragraph`() {
        val broken = "上一段还没结束的文字\n第一章 起风\n正文开始。"
        val result = LineBreaks.repair(broken, options)
        assertTrue("标题应保留在自己的行", result.text.contains("文字\n第一章 起风\n"))
    }

    @Test
    fun `chapter title does not swallow following text`() {
        val broken = "第一章 起风\n他推开门，看见院子里的老槐树。"
        val result = LineBreaks.repair(broken, options)
        assertEquals("第一章 起风\n他推开门，看见院子里的老槐树。", result.text)
    }

    @Test
    fun `normal sentences still merge`() {
        val broken = "他推开门，\n看见院子里的老槐树。"
        val result = LineBreaks.repair(broken, options)
        assertEquals("他推开门，看见院子里的老槐树。", result.text)
    }
}
