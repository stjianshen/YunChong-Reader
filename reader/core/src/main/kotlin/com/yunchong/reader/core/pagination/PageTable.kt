package com.yunchong.reader.core.pagination

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 全书页表（docs/DESIGN.md §7.6）。
 *
 * - [pageStarts]：长度为 `页数 + 1`，元素是该页起始的**全局字符偏移**，末位 = 总字数。
 * - [chapterFirstPage]：长度为 `章数 + 1`，元素是每章首页序号，末位 = 总页数。
 *
 * 只存 int，一部 10 MB 的 TXT 通常 6k–12k 页，约 24–48 KB。
 */
class PageTable(
    val pageStarts: IntArray,
    val chapterFirstPage: IntArray,
    /**
     * 每页的结束偏移（长度与 [pageStarts] 相同）。
     * 开启「上下页衔接」时，上一页的结束会**跨过**下一页的起点（内容重叠），
     * 因此不能再用 pageStarts 推算结束，必须单独存。
     */
    val pageEnds: IntArray = IntArray(pageStarts.size) {
        if (it + 1 < pageStarts.size) pageStarts[it + 1] else pageStarts.last()
    }
) {

    init {
        require(pageStarts.size >= 1) { "pageStarts 不能为空" }
        require(chapterFirstPage.size >= 1) { "chapterFirstPage 不能为空" }
        require(pageEnds.size == pageStarts.size) { "pageEnds 长度必须与 pageStarts 一致" }
    }

    val pageCount: Int get() = pageStarts.size - 1

    val chapterCount: Int get() = chapterFirstPage.size - 1

    val totalChars: Int get() = pageStarts[pageStarts.size - 1]

    /** 全局字符偏移 → 页码（二分；越界钳到首/末页）。 */
    fun pageOfOffset(offset: Int): Int {
        if (pageCount == 0) return 0
        if (offset <= pageStarts[0]) return 0
        if (offset >= totalChars) return pageCount - 1

        var lo = 0
        var hi = pageCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (pageStarts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** 页码 → 所属章节。 */
    fun chapterOfPage(page: Int): Int {
        if (chapterCount == 0) return 0
        val p = page.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        var lo = 0
        var hi = chapterCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (chapterFirstPage[mid] <= p) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** 某章的页区间 `[first, last)`。 */
    fun pageRangeOfChapter(chapterIndex: Int): IntRange {
        if (chapterCount == 0) return IntRange.EMPTY
        val index = chapterIndex.coerceIn(0, chapterCount - 1)
        val first = chapterFirstPage[index]
        val end = chapterFirstPage[index + 1]
        return first until end
    }

    /** 某页的全局字符区间 `[start, end)`。 */
    fun charRangeOfPage(page: Int): IntRange {
        if (pageCount == 0) return IntRange.EMPTY
        val p = page.coerceIn(0, pageCount - 1)
        return pageStarts[p] until pageEnds[p]
    }

    fun encode(): ByteArray = PageTableCodec.encode(this)

    companion object {
        /** 空表（尚未分页）。 */
        fun empty(totalChars: Int = 0): PageTable =
            PageTable(intArrayOf(totalChars), intArrayOf(0))

        /**
         * 由「每章各页的全局起始偏移」构建。
         * 每章的 [chapterPageStarts] 必须非空且升序；末页的结束偏移由下一章首页或 [totalChars] 推出。
         */
        fun of(
            chapterPageStarts: List<IntArray>,
            chapterPageEnds: List<IntArray>,
            totalChars: Int
        ): PageTable {
            val table = ofInternal(chapterPageStarts, totalChars)
            val ends = IntArray(table.pageStarts.size)
            var index = 0
            for (list in chapterPageEnds) {
                for (value in list) {
                    if (index < ends.size) ends[index++] = value
                }
            }
            while (index < ends.size) ends[index] = table.pageStarts[index++]
            return PageTable(table.pageStarts, table.chapterFirstPage, ends)
        }

        /** 仅由起点推导结束（无衔接时的兼容入口）。 */
        fun of(chapterPageStarts: List<IntArray>, totalChars: Int): PageTable =
            ofInternal(chapterPageStarts, totalChars)

        private fun ofInternal(chapterPageStarts: List<IntArray>, totalChars: Int): PageTable {
            require(chapterPageStarts.isNotEmpty()) { "至少一章" }

            var pages = 0
            for (starts in chapterPageStarts) {
                require(starts.isNotEmpty()) { "每章至少要有一页" }
                pages += starts.size
            }

            val pageStarts = IntArray(pages + 1)
            val chapterFirstPage = IntArray(chapterPageStarts.size + 1)

            var pageIndex = 0
            for ((chapter, starts) in chapterPageStarts.withIndex()) {
                chapterFirstPage[chapter] = pageIndex
                for (value in starts) {
                    pageStarts[pageIndex++] = value
                }
            }
            chapterFirstPage[chapterPageStarts.size] = pages
            pageStarts[pages] = totalChars

            return PageTable(pageStarts, chapterFirstPage)
        }
    }
}

/** 页表的定长二进制编解码（存 SQLite BLOB）。 */
object PageTableCodec {

    private const val MAGIC = 0x50544C31 // "PTL1"
    private const val VERSION = 2

    fun encode(table: PageTable): ByteArray {
        val buffer = ByteBuffer.allocate(
            16 + table.pageStarts.size * 8 + table.chapterFirstPage.size * 4
        )
        buffer.order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(MAGIC)
        buffer.putInt(VERSION)
        buffer.putInt(table.pageStarts.size)
        buffer.putInt(table.chapterFirstPage.size)
        for (value in table.pageStarts) buffer.putInt(value)
        for (value in table.pageEnds) buffer.putInt(value)
        for (value in table.chapterFirstPage) buffer.putInt(value)
        return buffer.array()
    }

    fun decode(bytes: ByteArray): PageTable {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == MAGIC) { "页表数据损坏：magic 不匹配" }
        require(buffer.int == VERSION) { "页表版本不支持" }

        val pageStartsSize = buffer.int
        val chapterSize = buffer.int
        require(pageStartsSize >= 1 && chapterSize >= 1) { "页表数据损坏：长度非法" }
        require(bytes.size == 16 + pageStartsSize * 8 + chapterSize * 4) { "页表数据损坏：长度不匹配" }

        val pageStarts = IntArray(pageStartsSize) { buffer.int }
        val pageEnds = IntArray(pageStartsSize) { buffer.int }
        val chapterFirstPage = IntArray(chapterSize) { buffer.int }
        return PageTable(pageStarts, chapterFirstPage, pageEnds)
    }
}
