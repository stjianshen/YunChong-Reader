package com.yunchong.reader.ui.shelf

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * 网格书架的「隔板」：每行底部画一条横线，分隔行与行（参考云虫书架）。
 * 只在该行最后一列上绘制，保证整行一条完整横线。
 */
class RowDividerDecoration(
    color: Int,
    private val thicknessPx: Int,
    private val insetPx: Int
) : RecyclerView.ItemDecoration() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
    }

    override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val layoutManager = parent.layoutManager as? GridLayoutManager ?: return
        val span = layoutManager.spanCount
        if (span <= 1) return

        for (i in 0 until parent.childCount) {
            val child: View = parent.getChildAt(i)
            val position = parent.getChildAdapterPosition(child)
            if (position == RecyclerView.NO_POSITION) continue
            if (position % span != span - 1) continue

            val bottom = (child.top + child.height).toFloat()
            c.drawRect(
                insetPx.toFloat(),
                bottom,
                (parent.width - insetPx).toFloat(),
                bottom + thicknessPx,
                paint
            )
        }
    }
}
