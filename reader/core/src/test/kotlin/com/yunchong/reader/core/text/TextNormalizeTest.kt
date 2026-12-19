package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class TextNormalizeTest {

    @Test
    fun `blank lines between paragraphs collapse to single newline`() {
        val text = "第一段。\n\n第二段。\n\n\n第三段。"
        assertEquals("第一段。\n第二段。\n第三段。", TextNormalize.collapseParagraphGaps(text))
    }

    @Test
    fun `crlf blank lines collapse too`() {
        val text = "第一段。\r\n\r\n第二段。"
        assertEquals("第一段。\n第二段。", TextNormalize.collapseParagraphGaps(text))
    }

    @Test
    fun `single newlines untouched`() {
        val text = "第一行\n第二行\n第三行"
        assertEquals(text, TextNormalize.collapseParagraphGaps(text))
    }

    @Test
    fun `leading blank lines removed`() {
        val text = "\n\n第一章 起风\n正文。"
        assertEquals("第一章 起风\n正文。", TextNormalize.collapseParagraphGaps(text))
    }

    @Test
    fun `empty text stays empty`() {
        assertEquals("", TextNormalize.collapseParagraphGaps(""))
    }
}
