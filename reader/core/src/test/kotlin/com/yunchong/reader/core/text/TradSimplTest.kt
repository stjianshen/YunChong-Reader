package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TradSimplTest {

    @Test
    fun `traditional to simplified`() {
        assertEquals("繁体转换", TradSimpl.toSimplified("繁體轉換"))
        assertEquals("汉语", TradSimpl.toSimplified("漢語"))
    }

    @Test
    fun `simplified to traditional`() {
        assertEquals("繁體轉換", TradSimpl.toTraditional("繁体转换"))
        assertEquals("漢語", TradSimpl.toTraditional("汉语"))
    }

    @Test
    fun `plain text unchanged`() {
        val text = "他推开门，看见院子里那棵老槐树抖了抖，123 ABC"
        assertEquals("简体文本转简体应不变", text, TradSimpl.toSimplified(text))
        assertEquals("数字与英文不转换", "123 ABC", TradSimpl.toTraditional("123 ABC"))
        assertEquals("已经是繁体的文本转繁体应不变", "開門看見樹", TradSimpl.toTraditional("開門看見樹"))
    }

    @Test
    fun `mixed script converts only convertible chars`() {
        val mixed = "这是一段繁體與简体混合的文本，共 10 个字。"
        val simplified = TradSimpl.toSimplified(mixed)
        assertTrue("繁体字应被转成简体", simplified.contains("繁体"))
        assertTrue("原有简体应保留", simplified.contains("这是一段"))
        val traditional = TradSimpl.toTraditional("这只是一段测试文本")
        assertTrue("简体应转成繁体", traditional.contains("這"))
    }

    @Test
    fun `count changes roughly matches conversion`() {
        val text = "繁體轉換測試"
        val changed = TradSimpl.countChanges(text, toSimplified = true)
        assertTrue("应统计到改动", changed >= 4)
        assertEquals("繁体转换测试", TradSimpl.toSimplified(text))
    }

    @Test
    fun `empty text is safe`() {
        assertEquals("", TradSimpl.toSimplified(""))
        assertEquals("", TradSimpl.toTraditional(""))
        assertEquals(0, TradSimpl.countChanges("", true))
    }
}
