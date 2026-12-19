package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 合并「被硬换行截断的句子」时，换行符前后的空白字符必须一并删掉，
 * 否则句子中间会留下空洞。
 *
 * 注意：默认 respectIndent = true，**下一行有缩进时视为新段落、不合并**，
 * 所以这里大多用「续行顶格」的真实硬换行样本；缩进场景单独用 respectIndent = false 验证。
 */
class LineBreaksWhitespaceTest {

    private val options = RepairOptions(minLineLength = 1, respectIndent = true)

    @Test
    fun `trailing spaces before newline are removed`() {
        val broken = "他推开门，看见院子    \n那里站着一个人。"
        val result = LineBreaks.repair(broken, options)
        assertEquals(1, result.mergedCount)
        assertEquals("他推开门，看见院子那里站着一个人。", result.text)
    }

    @Test
    fun `full-width trailing space is removed`() {
        val broken = "他推开门，看见院子\u3000\n那里站着一个人。"
        val result = LineBreaks.repair(broken, options)
        assertEquals("他推开门，看见院子那里站着一个人。", result.text)
    }

    @Test
    fun `crlf with trailing tab`() {
        val broken = "句子还没结束\t\r\n后半句在这里。"
        val result = LineBreaks.repair(broken, options)
        assertEquals("句子还没结束后半句在这里。", result.text)
    }

    @Test
    fun `leading indent of continuation is removed when merging allowed`() {
        val noIndentRule = RepairOptions(minLineLength = 1, respectIndent = false)
        val broken = "句子还没结束\n   后半句在这里。"
        val result = LineBreaks.repair(broken, noIndentRule)
        assertEquals("句子还没结束后半句在这里。", result.text)
    }

    @Test
    fun `mapping stays consistent after whitespace removal`() {
        val broken = "前半句  \n后半句。"
        val result = LineBreaks.repair(broken, options)
        assertEquals("前半句后半句。", result.text)
        var last = -1
        for (p in broken.indices) {
            val mapped = result.mapForward(p)
            assertTrue("映射应单调：$p -> $mapped", mapped >= last)
            last = mapped
        }
        for (q in result.text.indices) {
            val original = result.mapBackward(q)
            assertTrue("反查越界：$q -> $original", original in 0..broken.length)
        }
    }

    @Test
    fun `indented next line still treated as new paragraph`() {
        val broken = "这一行没有结束符\n　　缩进的新段落从这里开始。"
        val result = LineBreaks.repair(broken, options)
        assertEquals(0, result.mergedCount)
    }
}
