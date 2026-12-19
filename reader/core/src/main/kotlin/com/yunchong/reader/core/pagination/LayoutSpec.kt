package com.yunchong.reader.core.pagination

import java.security.MessageDigest

/**
 * 影响分页结果的排版参数。任一字段变化都会改变 [layoutHash]，从而让页表缓存失效。
 *
 * 单位统一为 px（与 docs/DESIGN.md §7.4 一致，不做 dp/sp 换算）。
 */
data class LayoutSpec(
    val fontSizePx: Int,
    val lineSpacingExtraPx: Int,
    val paragraphSpacingPx: Int,
    val horizontalPaddingPx: Int,
    val verticalPaddingPx: Int,
    val letterSpacingPx: Float = 0f,
    val typefaceKey: String = "default",
    val contentWidthPx: Int,
    val contentHeightPx: Int,
    /** 章节首页为章节标题预留的高度（0 = 不显示章节名）。 */
    val chapterTitleHeightPx: Int = 0,
    /** 上下页衔接行数：新一页顶部重复上一页末尾的几行，避免断句太突兀。 */
    val overlapLines: Int = 0
) {

    /** 稳定的 SHA-256 十六进制串，用作页表缓存键的一半。 */
    fun layoutHash(): String {
        val canonical = buildString {
            append("font=").append(fontSizePx)
            append("|line=").append(lineSpacingExtraPx)
            append("|para=").append(paragraphSpacingPx)
            append("|hpad=").append(horizontalPaddingPx)
            append("|vpad=").append(verticalPaddingPx)
            append("|letter=").append(String.format(java.util.Locale.ROOT, "%.3f", letterSpacingPx))
            append("|typeface=").append(typefaceKey)
            append("|w=").append(contentWidthPx)
            append("|h=").append(contentHeightPx)
            append("|title=").append(chapterTitleHeightPx)
            append("|overlap=").append(overlapLines)
            // 排版算法版本：算法变更时递增，强制旧页表失效
            append("|v=").append(FORMAT_VERSION)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            hex.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return hex.toString()
    }

    private companion object {
        /** 分页算法版本；改动分页/行高计算时 +1，让旧缓存失效。 */
        const val FORMAT_VERSION = 2

        val HEX = "0123456789abcdef".toCharArray()
    }
}
