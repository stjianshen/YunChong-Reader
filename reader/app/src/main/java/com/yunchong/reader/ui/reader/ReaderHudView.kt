package com.yunchong.reader.ui.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * 亮度 / 字号调节时的浮层指示器：金色环形进度 + 中心数值。
 *
 * - 亮度：中心显示百分比，无上下限标注
 * - 字号：中心显示当前字号（sp），左右下方标注上下限
 */
class ReaderHudView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { NONE, BRIGHTNESS, FONT_SIZE }

    private var mode = Mode.NONE
    private var fraction = 0f
    private var centerText = ""
    private var title = ""
    private var minText = ""
    private var maxText = ""

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(6f)
        strokeCap = Paint.Cap.ROUND
        color = 0x33FFFFFF
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(6f)
        strokeCap = Paint.Cap.ROUND
        color = 0xFFE8C26A.toInt()
    }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB3FFFFFF.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val boundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(18, 18, 18)
    }
    private val arcRect = RectF()

    init {
        visibility = GONE
    }

    fun showBrightness(value: Float) {
        mode = Mode.BRIGHTNESS
        fraction = value.coerceIn(0f, 1f)
        centerText = "${(fraction * 100).toInt()}%"
        title = "亮度"
        minText = ""
        maxText = ""
        reveal()
    }

    fun showFontSize(sp: Int, minSp: Int, maxSp: Int) {
        mode = Mode.FONT_SIZE
        val span = (maxSp - minSp).coerceAtLeast(1)
        fraction = ((sp - minSp).toFloat() / span).coerceIn(0f, 1f)
        centerText = sp.toString()
        title = "字号"
        minText = "$minSp"
        maxText = "$maxSp"
        reveal()
    }

    private fun reveal() {
        visibility = VISIBLE
        invalidate()
    }

    fun dismiss() {
        mode = Mode.NONE
        visibility = GONE
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == Mode.NONE) return

        val size = minOf(width, height).toFloat()
        val pad = dp(14f)
        val rectSize = size - pad * 2
        val cx = width / 2f
        val cy = height / 2f

        // 背景圆
        canvas.drawCircle(cx, cy, size / 2f, bgPaint)

        val inset = strokeInset()
        arcRect.set(cx - rectSize / 2f + inset, cy - rectSize / 2f + inset, cx + rectSize / 2f - inset, cy + rectSize / 2f - inset)

        val startAngle = 135f
        val sweepTotal = 270f
        canvas.drawArc(arcRect, startAngle, sweepTotal, false, trackPaint)
        canvas.drawArc(arcRect, startAngle, sweepTotal * fraction, false, progressPaint)

        // 中心数值
        centerPaint.textSize = size * 0.23f
        canvas.drawText(centerText, cx, cy + centerPaint.textSize * 0.16f, centerPaint)

        // 标题
        titlePaint.textSize = size * 0.085f
        canvas.drawText(title, cx, cy + size * 0.30f, titlePaint)

        // 上下限（放在更下方，避免与标题同一行）
        if (mode == Mode.FONT_SIZE && minText.isNotEmpty()) {
            boundPaint.textSize = size * 0.078f
            canvas.drawText(minText, cx - size * 0.26f, cy + size * 0.40f, boundPaint)
            canvas.drawText(maxText, cx + size * 0.26f, cy + size * 0.40f, boundPaint)
        }
    }

    private fun strokeInset(): Float = trackPaint.strokeWidth / 2f
}
