package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 逗号/顿号后断行属于典型「错误换行」，必须能合并。 */
class LineBreaksCommaTest {

    // 手动修复（工具）用宽松参数：短行也要能合
    private val options = RepairOptions(minLineLength = 2, respectIndent = false)

    @Test
    fun `line ending with comma is merged`() {
        val broken = "他推开门，\n看见院子里那棵老槐树抖了抖。"
        val result = LineBreaks.repair(broken, options)
        assertEquals(1, result.mergedCount)
        assertEquals("他推开门，看见院子里那棵老槐树抖了抖。", result.text)
    }

    @Test
    fun `line ending with enumeration comma is merged`() {
        val broken = "他买了苹果、\n香蕉和梨，一共三样。"
        val result = LineBreaks.repair(broken, options)
        assertEquals("他买了苹果、香蕉和梨，一共三样。", result.text)
    }

    @Test
    fun `line ending with colon is merged`() {
        val broken = "他停下脚步说道：\n“你先走吧。”"
        val result = LineBreaks.repair(broken, options)
        assertEquals("他停下脚步说道：“你先走吧。”", result.text)
    }

    @Test
    fun `sentence ending with period is not merged`() {
        val broken = "他推开门。\n看见院子里那棵老槐树。"
        val result = LineBreaks.repair(broken, options)
        assertEquals(0, result.mergedCount)
    }

    @Test
    fun `comma split inside indented paragraphs`() {
        // 段落首行有缩进、续行顶格：这是最常见的「错误换行」
        val broken = "　　他推开门，\n看见院子里那棵老槐树抖了抖，叶子落了满地。"
        val result = LineBreaks.repair(broken, options)
        assertTrue("应合并，实际 ${result.mergedCount}", result.mergedCount == 1)
        assertEquals("　　他推开门，看见院子里那棵老槐树抖了抖，叶子落了满地。", result.text)
    }
}
