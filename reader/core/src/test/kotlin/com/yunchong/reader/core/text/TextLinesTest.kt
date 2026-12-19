package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class TextLinesTest {

    @Test
    fun `splits simple lines`() {
        val lines = TextLines("a\nb\nc")
        assertEquals(3, lines.count)
        assertEquals("a", lines.line(0))
        assertEquals("b", lines.line(1))
        assertEquals("c", lines.line(2))
    }

    @Test
    fun `handles crlf without leaving carriage return`() {
        val lines = TextLines("ab\r\ncd")
        assertEquals(2, lines.count)
        assertEquals("ab", lines.line(0))
        assertEquals("cd", lines.line(1))
        assertEquals(2, lines.end(0))
    }

    @Test
    fun `trailing newline yields empty last line`() {
        val lines = TextLines("a\n")
        assertEquals(2, lines.count)
        assertEquals("", lines.line(1))
    }

    @Test
    fun `lineOf resolves offsets`() {
        val lines = TextLines("aaa\nbbb\nccc")
        assertEquals(0, lines.lineOf(0))
        assertEquals(0, lines.lineOf(2))
        assertEquals(1, lines.lineOf(4))
        assertEquals(2, lines.lineOf(8))
        assertEquals(2, lines.lineOf(11))
    }

    @Test
    fun `empty text is one empty line`() {
        val lines = TextLines("")
        assertEquals(1, lines.count)
        assertEquals(0, lines.end(0))
    }
}
