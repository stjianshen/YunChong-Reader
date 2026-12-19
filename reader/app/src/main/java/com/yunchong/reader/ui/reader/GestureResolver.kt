package com.yunchong.reader.ui.reader

/**
 * 点击/边缘手势的区域判定（纯逻辑，无 Android 依赖，便于单测）。
 *
 * 点击区按云虫的「互」字形划分：
 * - 中央方块 → 菜单
 * - 上方 / 左侧 → 上一页
 * - 下方 / 右侧 → 下一页（两者都是下一页，所以是「互」而不是三横条）
 *
 * 左右极窄边缘只用于**上下拖动**调亮度/字号，不吞掉单击 ——
 * 在边缘单击仍然按上面的分区翻页。
 */
enum class TapZone { PREVIOUS, MENU, NEXT }

enum class EdgeDrag { NONE, LEFT, RIGHT }

sealed interface GestureIntent {
    data class Tap(val zone: TapZone) : GestureIntent
    data object None : GestureIntent
    data object EdgeLeft : GestureIntent
    data object EdgeRight : GestureIntent
}

object GestureResolver {

    /** 中央菜单块占宽/高的比例（0.28 — 0.72）。 */
    private const val CENTER_START = 0.28f
    private const val CENTER_END = 0.72f

    fun resolveTap(
        x: Float,
        y: Float,
        width: Int,
        height: Int,
        edgeWidthPx: Float
    ): GestureIntent {
        if (width <= 0 || height <= 0) return GestureIntent.None

        val w = width.toFloat()
        val h = height.toFloat()
        val inCenterX = x >= w * CENTER_START && x <= w * CENTER_END
        val inCenterY = y >= h * CENTER_START && y <= h * CENTER_END

        if (inCenterX && inCenterY) return GestureIntent.Tap(TapZone.MENU)

        // 下方或右侧 → 下一页；其余（上方/左侧）→ 上一页
        return if (x > w * CENTER_END || y > h * CENTER_END) {
            GestureIntent.Tap(TapZone.NEXT)
        } else {
            GestureIntent.Tap(TapZone.PREVIOUS)
        }
    }

    /** 判断这次拖动是否属于左右边缘的亮度/字号手势。 */
    fun resolveEdgeDrag(
        x: Float,
        width: Int,
        edgeWidthPx: Float,
        dx: Float,
        dy: Float
    ): EdgeDrag {
        if (width <= 0) return EdgeDrag.NONE
        // 必须是竖向为主的拖动
        if (kotlin.math.abs(dy) <= kotlin.math.abs(dx)) return EdgeDrag.NONE
        return when {
            x <= edgeWidthPx -> EdgeDrag.LEFT
            x >= width - edgeWidthPx -> EdgeDrag.RIGHT
            else -> EdgeDrag.NONE
        }
    }
}
