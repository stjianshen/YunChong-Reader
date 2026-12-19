package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineBreaksTest {

    @Test
    fun `hard wrapped lines are merged`() {
        val broken = """
            第一章 起风

            风从山谷里吹过来，带着一
            点潮湿的土腥气，他拢了拢
            衣领，转身回屋。

            第二章 落雨

            雨点打在青石板上。
        """.trimIndent()

        val result = LineBreaks.repair(broken)
        assertTrue("应至少合并两处，实际 ${result.mergedCount}", result.mergedCount >= 2)
        assertTrue(
            "合并后应拼成完整句子",
            result.text.contains("风从山谷里吹过来，带着一点潮湿的土腥气，他拢了拢衣领，转身回屋。")
        )
        assertTrue("章节标题不应被并入正文", result.text.contains("第一章 起风\n"))
    }

    @Test
    fun `proper paragraphs are untouched`() {
        val text = "第一段结束。\n\n第二段也结束！\n\n第三段。"
        val result = LineBreaks.repair(text)
        assertEquals(0, result.mergedCount)
        assertEquals(text, result.text)
    }

    @Test
    fun `indented lines are not merged`() {
        val text = "句子没写完\n　　缩进的新段落开始。"
        val result = LineBreaks.repair(text)
        assertEquals(0, result.mergedCount)
    }
}
