package com.yunchong.reader.core.pagination

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 上下页衔接：页结束偏移必须独立于下一页起点（内容重叠）。 */
class PageTableOverlapTest {

    @Test
    fun `page ends can exceed next page start`() {
        // 3 页：起点 0/100/200，结束故意多出 20 字（衔接行）
        val table = PageTable.of(
            listOf(intArrayOf(0, 100, 200)),
            listOf(intArrayOf(120, 220, 300)),
            300
        )
        assertEquals(3, table.pageCount)
        assertEquals(0 until 120, table.charRangeOfPage(0))
        assertEquals(100 until 220, table.charRangeOfPage(1))
        // 第一页的结束 > 第二页的起点 = 内容重叠
        assertTrue(table.charRangeOfPage(0).last >= table.charRangeOfPage(1).first)
    }

    @Test
    fun `without explicit ends ranges are contiguous`() {
        val table = PageTable.of(listOf(intArrayOf(0, 100)), 250)
        assertEquals(0 until 100, table.charRangeOfPage(0))
        assertEquals(100 until 250, table.charRangeOfPage(1))
    }

    @Test
    fun `codec round trip keeps ends`() {
        val table = PageTable.of(
            listOf(intArrayOf(0, 50)),
            listOf(intArrayOf(70, 120)),
            120
        )
        val restored = PageTableCodec.decode(PageTableCodec.encode(table))
        assertEquals(69, restored.charRangeOfPage(0).last)
        assertEquals(50, restored.charRangeOfPage(1).first)
        assertEquals(119, restored.charRangeOfPage(1).last)
    }
}
