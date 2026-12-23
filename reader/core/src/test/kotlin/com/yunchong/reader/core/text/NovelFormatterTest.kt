package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelFormatterTest {

    private val chapterHeading: (String) -> Boolean = { line ->
        line.startsWith("第") && line.contains("章") && line.length < 30
    }

    @Test
    fun `adds two full width spaces to every paragraph`() {
        val result = NovelFormatter.format("第一段。\n第二段。")
        assertEquals("\u3000\u3000第一段。\n\u3000\u3000第二段。", result.text)
        assertEquals(2, result.paragraphs)
        assertEquals(0, result.headings)
        assertEquals(2, result.changedLines)
        assertEquals(0, result.trimmedChars)
        assertEquals(2, result.samples.size)
        assertEquals("第一段。", result.samples[0].before)
        assertEquals("\u3000\u3000第一段。", result.samples[0].after)
    }

    @Test
    fun `normalizes mixed existing indentation instead of stacking it`() {
        val source = "\u3000\u3000\u3000\u3000第一段 \n\t第二段\u3000\n   第三段\n\u3000\u3000第四段\t"
        val result = NovelFormatter.format(source)
        assertEquals(
            "\u3000\u3000第一段\n\u3000\u3000第二段\n\u3000\u3000第三段\n\u3000\u3000第四段",
            result.text
        )
        assertEquals(4, result.paragraphs)
        assertEquals(4, result.changedLines)
        assertTrue(result.trimmedChars > 0)
    }

    @Test
    fun `chapter titles and dividers are not indented`() {
        val source = "\u3000\u3000第一章 起风\n\u3000\u3000正文内容。\n\n＊＊＊\n第二章 落雨\n正文二。"
        val result = NovelFormatter.format(source) { line ->
            chapterHeading(line) || NovelFormatter.looksLikeDivider(line)
        }
        assertEquals(
            "第一章 起风\n\u3000\u3000正文内容。\n＊＊＊\n第二章 落雨\n\u3000\u3000正文二。",
            result.text
        )
        assertEquals(3, result.headings)
        assertEquals(2, result.paragraphs)
    }

    @Test
    fun `headings can still be indented when skipping is off`() {
        val result = NovelFormatter.format("第一章 起风\n正文。", NovelFormatOptions(skipHeadings = false)) {
            chapterHeading(it)
        }
        assertEquals("\u3000\u3000第一章 起风\n\u3000\u3000正文。", result.text)
        assertEquals(0, result.headings)
        assertEquals(2, result.paragraphs)
    }

    @Test
    fun `blank lines are collapsed by default and preserved when asked`() {
        val source = "第一段。\n\n\u3000\u3000\n第二段。"
        val collapsed = NovelFormatter.format(source)
        assertEquals("\u3000\u3000第一段。\n\u3000\u3000第二段。", collapsed.text)

        val kept = NovelFormatter.format(source, NovelFormatOptions(collapseBlankLines = false))
        assertEquals("\u3000\u3000第一段。\n\n\n\u3000\u3000第二段。", kept.text)
        assertEquals(2, kept.paragraphs)
    }

    @Test
    fun `empty indent only cleans whitespace and leaves clean text untouched`() {
        val source = "\u3000\u3000第一段。\n\u3000第二段。 "
        val result = NovelFormatter.format(source, NovelFormatOptions(indent = ""))
        assertEquals("第一段。\n第二段。", result.text)
        assertEquals(2, result.changedLines)

        val clean = NovelFormatter.format("第一段。\n第二段。", NovelFormatOptions(indent = ""))
        assertEquals("第一段。\n第二段。", clean.text)
        assertEquals(0, clean.changedLines)
        assertFalse(clean.changed)
    }

    @Test
    fun `windows line endings are normalized and a trailing newline is preserved`() {
        val result = NovelFormatter.format("第一段。\r\n第二段。\r\n")
        assertEquals("\u3000\u3000第一段。\n\u3000\u3000第二段。\n", result.text)
        assertEquals(2, result.paragraphs)
    }

    @Test
    fun `formatting is idempotent`() {
        val source = "　　　　第一段。\n\n　　第一章 起风\n　　正文 二。 \n\t正文三。"
        val first = NovelFormatter.format(source) { chapterHeading(it) || NovelFormatter.looksLikeDivider(it) }
        val second = NovelFormatter.format(first.text) { chapterHeading(it) || NovelFormatter.looksLikeDivider(it) }
        assertEquals(first.text, second.text)
        assertEquals(0, second.changedLines)
        assertEquals(0, second.trimmedChars)
    }

    @Test
    fun `does not touch text inside a paragraph`() {
        val source = "你 好，　世界。\t还有 A  B。"
        val result = NovelFormatter.format(source)
        assertEquals("\u3000\u3000" + source, result.text)
    }

    @Test
    fun `samples are capped and only include changed lines`() {
        val source = "第一段。\n第二段。\n第三段。\n第四段。"
        val result = NovelFormatter.format(source, maxSamples = 2)
        assertEquals(2, result.samples.size)
        assertEquals(4, result.changedLines)
    }

    @Test
    fun `divider detection is conservative`() {
        assertTrue(NovelFormatter.looksLikeDivider("***"))
        assertTrue(NovelFormatter.looksLikeDivider("＊ ＊ ＊"))
        assertTrue(NovelFormatter.looksLikeDivider("————"))
        assertTrue(NovelFormatter.looksLikeDivider("……"))
        assertFalse(NovelFormatter.looksLikeDivider("——正文——"))
        assertFalse(NovelFormatter.looksLikeDivider("abc---def"))
        assertFalse(NovelFormatter.looksLikeDivider("。"))
        assertFalse(NovelFormatter.looksLikeDivider(""))
    }

    @Test
    fun `empty input stays empty`() {
        val result = NovelFormatter.format("")
        assertEquals("", result.text)
        assertFalse(result.changed)
        assertEquals(0, result.paragraphs)
    }
}
