package com.yunchong.reader.core.pagination

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTableTest {

    private fun sample(): PageTable = PageTable.of(
        listOf(
            intArrayOf(0, 100, 200),
            intArrayOf(300, 400)
        ),
        totalChars = 500
    )

    @Test
    fun `builds counts and ranges`() {
        val table = sample()
        assertEquals(5, table.pageCount)
        assertEquals(2, table.chapterCount)
        assertEquals(500, table.totalChars)
    }

    @Test
    fun `maps offset to page`() {
        val table = sample()
        assertEquals(0, table.pageOfOffset(0))
        assertEquals(0, table.pageOfOffset(99))
        assertEquals(1, table.pageOfOffset(100))
        assertEquals(2, table.pageOfOffset(200))
        assertEquals(3, table.pageOfOffset(300))
        assertEquals(4, table.pageOfOffset(499))
        assertEquals(4, table.pageOfOffset(500))
    }

    @Test
    fun `maps page to chapter`() {
        val table = sample()
        assertEquals(0, table.chapterOfPage(0))
        assertEquals(0, table.chapterOfPage(2))
        assertEquals(1, table.chapterOfPage(3))
        assertEquals(1, table.chapterOfPage(4))
    }

    @Test
    fun `returns chapter page range`() {
        val table = sample()
        assertEquals(0 until 3, table.pageRangeOfChapter(0))
        assertEquals(3 until 5, table.pageRangeOfChapter(1))
    }

    @Test
    fun `returns page char range`() {
        val table = sample()
        assertEquals(0 until 100, table.charRangeOfPage(0))
        assertEquals(400 until 500, table.charRangeOfPage(4))
    }

    @Test
    fun `codec round trip`() {
        val table = sample()
        val decoded = PageTableCodec.decode(table.encode())
        assertEquals(table.pageCount, decoded.pageCount)
        assertEquals(table.chapterCount, decoded.chapterCount)
        assertEquals(table.totalChars, decoded.totalChars)
        assertTrue(table.pageStarts.contentEquals(decoded.pageStarts))
        assertTrue(table.chapterFirstPage.contentEquals(decoded.chapterFirstPage))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `codec rejects corrupt data`() {
        PageTableCodec.decode(ByteArray(32))
    }

    @Test
    fun `empty table behaves safely`() {
        val table = PageTable.empty(0)
        assertEquals(0, table.pageCount)
        assertEquals(0, table.pageOfOffset(0))
        assertEquals(0, table.chapterOfPage(0))
        assertTrue(table.pageRangeOfChapter(0).isEmpty())
    }

    @Test
    fun `layout spec hash is stable and sensitive`() {
        val base = LayoutSpec(
            fontSizePx = 46,
            lineSpacingExtraPx = 15,
            paragraphSpacingPx = 27,
            horizontalPaddingPx = 12,
            verticalPaddingPx = 6,
            contentWidthPx = 1000,
            contentHeightPx = 1800
        )
        val same = base.copy()
        val differentSize = base.copy(fontSizePx = 48)

        assertEquals(base.layoutHash(), same.layoutHash())
        assertNotEquals(base.layoutHash(), differentSize.layoutHash())
        assertEquals(64, base.layoutHash().length)
    }
}
