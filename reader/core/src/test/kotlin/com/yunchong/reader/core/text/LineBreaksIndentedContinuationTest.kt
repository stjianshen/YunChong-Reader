package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 续行带缩进时是否合并：靠「上一行是否接近整行宽」判断。
 * 硬换行的行接近满宽；段落末行通常较短。
 */
class LineBreaksIndentedContinuationTest {

    private val options = RepairOptions(minLineLength = 10, respectIndent = true)

    @Test
    fun `indented continuation after a near-full-width line is merged`() {
        // 前几行都是满宽硬换行，续行带 4 空格缩进
        val long = "他推开门，看见院子里那棵老槐树抖了抖，叶子落了满地，风从山谷里吹过来"
        val broken = buildString {
            append(long).append('\n')
            append("    ").append("带着一点潮湿的土腥气，他拢了拢衣领。").append('\n')
            append(long).append('\n')
            append("    ").append("转身回屋。")
        }
        val result = LineBreaks.repair(broken, options)
        assertTrue("应发生合并，实际 ${result.mergedCount}", result.mergedCount >= 1)
        assertTrue(
            "缩进应被吃掉，句子连成一句",
            result.text.contains("风从山谷里吹过来带着一点潮湿的土腥气")
        )
    }

    @Test
    fun `short paragraph-ending line keeps next indented paragraph separate`() {
        val broken = "结尾。\n　　新段落的第一句话。"
        val result = LineBreaks.repair(broken, options)
        assertEquals(0, result.mergedCount)
    }

    @Test
    fun `terminator still blocks merging even when near full width`() {
        val long = "他推开门，看见院子里那棵老槐树抖了抖，叶子落了满地，风从山谷里吹过来。"
        val broken = long + "\n　　新段落。"
        val result = LineBreaks.repair(broken, options)
        assertEquals(0, result.mergedCount)
    }
}
