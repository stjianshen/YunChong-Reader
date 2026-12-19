package com.yunchong.reader.ui.reader

import android.text.StaticLayout
import android.text.TextPaint
import com.yunchong.reader.core.chapter.Chapter

/**
 * TXT 分页：按章构建 [StaticLayout]（超过 64K 字的章按窗口切分），
 * 再按内容区高度把行分组为页，产出**全局字符区间**。
 *
 * 若 [chapterTitleInsetPx] > 0，则每章**首页**可用高度要减去它（给页面内的章节标题让位）。
 */
class TxtPager(
    private val text: String,
    private val chapters: List<Chapter>,
    private val paint: TextPaint,
    private val contentWidth: Int,
    private val contentHeight: Int,
    private val lineSpacingExtra: Int = 0,
    private val chapterTitleInsetPx: Int = 0,
    private val paragraphSpacingPx: Int = 0,
    private val overlapLines: Int = 0
) {

    data class Page(val chapterIndex: Int, val start: Int, val end: Int)

    /** 分页指定章节区间（用于分批加载：先出首屏，后台补全）。 */
    fun paginate(fromChapter: Int = 0, toChapter: Int = chapters.size): List<Page> {
        val pages = ArrayList<Page>()
        if (contentWidth <= 0 || contentHeight <= 0) return pages
        val start = fromChapter.coerceIn(0, chapters.size)
        val end = toChapter.coerceIn(start, chapters.size)

        for (index in start until end) {
            val chapter = chapters[index]
            val chapterLength = chapter.end - chapter.start
            if (chapterLength <= 0) {
                pages.add(Page(index, chapter.start, chapter.start))
                continue
            }
            var consumed = 0
            var firstWindow = true
            while (consumed < chapterLength) {
                val windowLength = minOf(WINDOW_CHARS, chapterLength - consumed)
                val windowStart = chapter.start + consumed
                val windowText = text.substring(windowStart, windowStart + windowLength)

                val firstPageHeight = if (firstWindow) {
                    (contentHeight - chapterTitleInsetPx).coerceAtLeast(1)
                } else {
                    contentHeight
                }
                paginateWindow(pages, index, windowStart, windowText, firstPageHeight, contentHeight)
                consumed += windowLength
                firstWindow = false
            }
        }
        return pages
    }

    private fun paginateWindow(
        pages: MutableList<Page>,
        chapterIndex: Int,
        globalStart: Int,
        windowText: String,
        firstPageHeight: Int,
        restHeight: Int
    ) {
        if (windowText.isEmpty()) return

        val layout = StaticLayout.Builder
            .obtain(windowText, 0, windowText.length, paint, contentWidth)
            // 段间距并入行距：span 方案在分页/渲染两次布局中高度不一致，会导致页底空白
            .setLineSpacing((lineSpacingExtra + paragraphSpacingPx).toFloat(), 1f)
            .setIncludePad(false)
            .build()

        var pageStartLine = 0
        var pageTop = 0
        var availableHeight = firstPageHeight

        var line = 0
        while (line < layout.lineCount) {
            val lineBottom = layout.getLineBottom(line)
            if (lineBottom - pageTop > availableHeight && line > pageStartLine) {
                pages.add(
                    Page(
                        chapterIndex = chapterIndex,
                        start = globalStart + layout.getLineStart(pageStartLine),
                        end = globalStart + layout.getLineStart(line)
                    )
                )
                // 衔接：新页从上一页末尾回退几行开始（最多回退到本页第 2 行，避免死循环）
                val maxOverlap = (line - pageStartLine - 1).coerceAtLeast(0)
                val overlap = overlapLines.coerceAtMost(maxOverlap)
                pageStartLine = line - overlap
                pageTop = layout.getLineTop(pageStartLine)
                availableHeight = restHeight
                line = pageStartLine
            }
            line++
        }

        pages.add(
            Page(
                chapterIndex = chapterIndex,
                start = globalStart + layout.getLineStart(pageStartLine),
                end = globalStart + windowText.length
            )
        )
    }

    private companion object {
        const val WINDOW_CHARS = 64 * 1024
    }
}
