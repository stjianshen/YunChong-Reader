package com.yunchong.reader.ui.reader

import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.animation.DecelerateInterpolator
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/** 一页要画的内容：正文 + 可选的章节标题（仅章节首页非空）。 */
data class PageContent(val text: CharSequence, val title: CharSequence? = null)

/**
 * 自绘阅读页：**整屏**绘制背景（自定义图 + 遮罩）+ 正文；章节标题画在页面内部（可关闭），
 * 从而背景铺满、标题与正文同属一页，不出现独立控件的割裂感。
 *
 * 手势：点按上下三分 / 横向拖动翻页 / 纵向拖动翻页 / 左右边缘调亮度与字号。
 */
class PageSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    interface Listener {
        fun onTapZone(zone: TapZone)
        fun onPageTurn(direction: Int)
        fun onBrightnessDelta(delta: Float)
        fun onBrightnessSettled()
        fun onTextSizeDelta(delta: Float)
        fun onTextSizeSettled()
        /** 顶部下拉：加书签。 */
        fun onPullDown()
        /** 长按选字 / 拖动手柄 / 选区被收起：Activity 据此摆放或隐藏选字工具条。 */
        fun onTextSelectionChanged()
    }

    var listener: Listener? = null

    var textSizePx: Float = 46f
        set(value) {
            if (field != value) {
                field = value
                invalidateLayouts()
            }
        }
    var lineSpacingExtraPx: Int = 12
    /** 段后间距（像素），与分页时保持一致。 */
    var paragraphSpacingPx: Int = 0
        set(value) {
            if (field != value) {
                field = value
                invalidateLayouts()
            }
        }

    /** 正文内边距（已含系统栏/刘海安全区）。背景仍然铺满整屏。 */
    var paddingLeftPx: Int = 0
    var paddingRightPx: Int = 0
    var paddingTopPx: Int = 0
    var paddingBottomPx: Int = 0

    /** 章节标题占用的高度（0 = 不显示章节名）。 */
    var chapterTitleHeightPx: Int = 0
        set(value) {
            if (field != value) {
                field = value
                invalidateLayouts()
            }
        }

    /** 自定义字体；为 null 时用内置衬线。 */
    var typeface: android.graphics.Typeface? = null
        set(value) {
            field = value
            paint.typeface = value ?: android.graphics.Typeface.SERIF
            titlePaint.typeface = paint.typeface
            invalidateLayouts()
        }

    var backgroundBitmap: Bitmap? = null
        set(value) {
            field = value
            requestFrame()
        }
    var backgroundAlpha: Int = 255
    var scrimColor: Int = Color.argb(190, 0xFA, 0xF9, 0xF6)

    /** 背景图下层的基础底色：日间纸白，夜间墨黑。 */
    var baseColor: Int = Color.WHITE
        set(value) {
            if (field != value) {
                field = value
                requestFrame()
            }
        }
    var textColor: Int = 0xFF1A1A1A.toInt()
        set(value) {
            if (field != value) {
                field = value
                paint.color = value
                invalidateLayouts()
                requestFrame()
            }
        }
    var chapterTitleColor: Int = 0x99000000.toInt()
        set(value) {
            if (field != value) {
                field = value
                requestFrame()
            }
        }

    /** 当前页是否有书签：在右上角画一条书签带。 */
    var bookmarked: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                requestFrame()
            }
        }

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        typeface = android.graphics.Typeface.SERIF
        color = textColor
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        typeface = android.graphics.Typeface.SERIF
        isFakeBoldText = false
    }
    private val bgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint()
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8C6A4A.toInt() }
    private val ribbonPath = android.graphics.Path()

    private var prevPage: PageContent? = null
    private var currentPage: PageContent = PageContent("")
    private var nextPage: PageContent? = null

    private var prevLayout: StaticLayout? = null
    private var currentLayout: StaticLayout? = null
    private var nextLayout: StaticLayout? = null

    private var offsetX = 0f
    private var offsetY = 0f
    private var animator: ValueAnimator? = null

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var dragging = false
    private var dragAxis = 0

    private var downIntent: GestureIntent = GestureIntent.None
    private var edgeMode = 0
    private var pullDownMode = false
    private var downInTopBand = false
    private var lastEdgeY = 0f
    private var accumulatedTextDelta = 0f

    private val density = context.resources.displayMetrics.density
    private val touchSlop = density * 8

    /** 翻页所需的滑动距离（占屏宽/屏高的比例），可在外观里调节。 */
    var swipeThresholdRatio: Float = 0.16f

    /** 翻页动画：0=滑动 1=淡入淡出 2=无动画。 */
    var pageAnimMode: Int = 0

    /** 淡入淡出时整页的透明度。 */
    private var pageAlpha: Float = 1f
    private val edgeWidth = density * 24
    private var surfaceReady = false

    // ------------------------------------------------------------ 选字

    /** 当前页选区（相对 currentPage.text 的字符下标，end 不含）；-1 表示未选字。 */
    var selectionStart: Int = -1
        private set
    var selectionEnd: Int = -1
        private set
    val hasSelection: Boolean
        get() = selectionStart in 0 until selectionEnd && selectionEnd <= currentPage.text.length

    /** 选区底色与手柄颜色（跟随日/夜主题，由 Activity 设置）。 */
    var selectionColor: Int = 0x553E5C50
    var selectionHandleColor: Int = 0xFF3E5C50.toInt()

    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handleRadius = density * 9f
    private val handleHitSlop = density * 12f
    /** 0 = 无，1 = 起点手柄，2 = 终点手柄。 */
    private var activeHandle = 0
    private var longPressFired = false
    private var wordDragActive = false
    private var wordAnchorStart = 0
    private var wordAnchorEnd = 0
    private var downOnText = false
    private val longPressRunnable = Runnable {
        if (downOnText && !dragging && !pullDownMode && edgeMode == 0 && !hasSelection) {
            longPressFired = true
            beginWordSelection(downX, downY)
        }
    }

    init {
        holder.addCallback(this)
        setWillNotDraw(true)
        selectionPaint.color = selectionColor
        handlePaint.color = selectionHandleColor
    }

    // ------------------------------------------------------------ 外部接口

    fun setPage(prev: PageContent?, current: PageContent, next: PageContent?) {
        if (selectionStart >= 0) {
            resetSelection()
            listener?.onTextSelectionChanged()
        }
        prevPage = prev
        currentPage = current
        nextPage = next
        prevLayout = null
        currentLayout = null
        nextLayout = null
        offsetX = 0f
        offsetY = 0f
        requestFrame()
    }

    /** 选区在视图坐标中的范围（不含手柄）；无选区时为 null。 */
    fun selectionBounds(): RectF? {
        if (!hasSelection) return null
        val layout = ensureCurrentLayout() ?: return null
        val startLine = layout.getLineForOffset(selectionStart)
        val endLine = layout.getLineForOffset((selectionEnd - 1).coerceAtLeast(selectionStart))
        val textTop = paddingTopPx + bodyTopOffset()
        return RectF(
            paddingLeftPx.toFloat(),
            (textTop + layout.getLineTop(startLine)).toFloat(),
            (paddingLeftPx + contentWidth()).toFloat(),
            (textTop + layout.getLineBottom(endLine)).toFloat()
        )
    }

    fun selectedText(): String =
        if (hasSelection) currentPage.text.subSequence(selectionStart, selectionEnd).toString() else ""

    fun clearSelection() {
        if (selectionStart < 0 && selectionEnd < 0) return
        resetSelection()
        requestFrame()
        listener?.onTextSelectionChanged()
    }

    /** 选中当前页全部正文（工具条「全选」）。 */
    fun selectAllPage() {
        val total = currentPage.text.length
        if (total == 0) return
        selectionStart = 0
        selectionEnd = total
        activeHandle = 0
        requestFrame()
        listener?.onTextSelectionChanged()
    }

    private fun resetSelection() {
        selectionStart = -1
        selectionEnd = -1
        activeHandle = 0
        longPressFired = false
        wordDragActive = false
    }

    fun contentWidth(): Int = (width - paddingLeftPx - paddingRightPx).coerceAtLeast(0)

    /** 调试用：当前页排版高度与内容区高度。 */
    fun debugInfo(): String {
        val l = currentLayout
        val lines = l?.lineCount ?: -1
        val lastBottom = if (l != null && lines > 0) l.getLineBottom(lines - 1) else -1
        val firstBottom = if (l != null && lines > 0) l.getLineBottom(0) else -1
        return "layoutH=${l?.height ?: -1} contentH=${contentHeight()} textLen=${currentPage.text.length} " +
            "lines=$lines firstLineBottom=$firstBottom lastLineBottom=$lastBottom " +
            "lineSp=${lineSpacingExtraPx} paraSp=${paragraphSpacingPx} size=${textSizePx} paintSize=${paint.textSize}"
    }

    fun contentHeight(): Int =
        (height - paddingTopPx - paddingBottomPx).coerceAtLeast(0)

    fun paginationPaint(): TextPaint {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = typeface ?: android.graphics.Typeface.SERIF
        p.textSize = textSizePx
        return p
    }

    fun requestFrame() {
        if (!surfaceReady) return
        val canvas = try {
            holder.lockCanvas()
        } catch (t: Throwable) {
            null
        } ?: return
        try {
            drawFrame(canvas)
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }

    // ------------------------------------------------------------ 绘制

    private fun buildLayout(text: CharSequence?): StaticLayout? {
        if (text == null || text.isEmpty()) return null
        val width = contentWidth()
        if (width <= 0) return null
        paint.textSize = textSizePx
        paint.color = textColor
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, width)
            .setLineSpacing((lineSpacingExtraPx + paragraphSpacingPx).toFloat(), 1f)
            .setIncludePad(false)
            .build()
    }

    private fun invalidateLayouts() {
        prevLayout = null
        currentLayout = null
        nextLayout = null
    }

    private fun drawFrame(canvas: Canvas) {
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        // 淡入淡出模式：整页（含背景）一起变透明
        val useAlpha = pageAlpha < 0.999f
        if (useAlpha) {
            canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (pageAlpha * 255).toInt())
        }
        drawBackground(canvas)

        val current = currentLayout ?: buildLayout(currentPage.text)?.also { currentLayout = it }

        when {
            offsetX < 0f -> {
                val next = nextLayout ?: buildLayout(nextPage?.text)?.also { nextLayout = it }
                drawPage(canvas, current, currentPage.title, offsetX, 0f)
                drawPage(canvas, next, nextPage?.title, offsetX + width, 0f)
            }
            offsetX > 0f -> {
                val prev = prevLayout ?: buildLayout(prevPage?.text)?.also { prevLayout = it }
                drawPage(canvas, current, currentPage.title, offsetX, 0f)
                drawPage(canvas, prev, prevPage?.title, offsetX - width, 0f)
            }
            offsetY < 0f -> {
                val next = nextLayout ?: buildLayout(nextPage?.text)?.also { nextLayout = it }
                drawPage(canvas, current, currentPage.title, 0f, offsetY)
                drawPage(canvas, next, nextPage?.title, 0f, offsetY + height)
            }
            offsetY > 0f -> {
                val prev = prevLayout ?: buildLayout(prevPage?.text)?.also { prevLayout = it }
                drawPage(canvas, current, currentPage.title, 0f, offsetY)
                drawPage(canvas, prev, prevPage?.title, 0f, offsetY - height)
            }
            else -> drawPage(canvas, current, currentPage.title, 0f, 0f)
        }

        if (hasSelection && offsetX == 0f && offsetY == 0f) {
            drawSelection(canvas)
        }
        drawBookmarkRibbon(canvas)
        if (useAlpha) canvas.restore()
    }

    /** 选区底色 + 两个圆形手柄（画在正文之上、书签带之下）。 */
    private fun drawSelection(canvas: Canvas) {
        if (!hasSelection) return
        val layout = currentLayout ?: return
        selectionPaint.color = selectionColor
        val path = android.graphics.Path()
        layout.getSelectionPath(selectionStart, selectionEnd, path)
        canvas.save()
        canvas.translate(paddingLeftPx.toFloat(), (paddingTopPx + bodyTopOffset()).toFloat())
        canvas.drawPath(path, selectionPaint)
        canvas.restore()

        handlePaint.color = selectionHandleColor
        val start = handleCenter(layout, selectionStart, true)
        val end = handleCenter(layout, selectionEnd, false)
        canvas.drawCircle(start.x, start.y, handleRadius, handlePaint)
        canvas.drawCircle(end.x, end.y, handleRadius, handlePaint)
    }

    /** 右上角的书签带（页内浮层，不随翻页动画移动）。 */
    private fun drawBookmarkRibbon(canvas: Canvas) {
        if (!bookmarked) return
        val right = (width - paddingRightPx).toFloat()
        val w = 12f * density
        val h = 30f * density
        val top = paddingTopPx.toFloat()
        ribbonPath.reset()
        ribbonPath.moveTo(right - w, top)
        ribbonPath.lineTo(right, top)
        ribbonPath.lineTo(right, top + h)
        ribbonPath.lineTo(right - w / 2f, top + h - w / 2f)
        ribbonPath.lineTo(right - w, top + h)
        ribbonPath.close()
        canvas.drawPath(ribbonPath, ribbonPaint)
    }

    /** 画一页：标题（若有）+ 正文。标题占据 [chapterTitleHeightPx]，正文整体下移。 */
    private fun drawPage(
        canvas: Canvas,
        layout: StaticLayout?,
        title: CharSequence?,
        dx: Float,
        dy: Float
    ) {
        if (layout == null && title == null) return

        val hasTitle = title != null && chapterTitleHeightPx > 0
        if (hasTitle) {
            drawChapterTitle(canvas, title, dx)
        }
        if (layout != null) {
            val textOffset = if (hasTitle) chapterTitleHeightPx.toFloat() else 0f
            canvas.save()
            canvas.translate(paddingLeftPx + dx, paddingTopPx + dy + textOffset)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun drawChapterTitle(canvas: Canvas, title: CharSequence, dx: Float) {
        val width = contentWidth()
        if (width <= 0) return

        val titleSize = textSizePx * 1.25f
        titlePaint.textSize = titleSize
        titlePaint.color = chapterTitleColor

        val text = title.toString()
        val measured = titlePaint.measureText(text)
        val x = paddingLeftPx + (width - measured) / 2f + dx
        // 标题基线靠近区块顶部，把大部分空间留给与正文的间距
        val baseline = paddingTopPx + titleSize * 1.05f
        canvas.drawText(text, 0, text.length, x, baseline, titlePaint)
    }

    private fun drawBackground(canvas: Canvas) {
        canvas.drawColor(baseColor)
        val bitmap = backgroundBitmap
        if (bitmap != null && !bitmap.isRecycled) {
            val scale = maxOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
            val drawW = bitmap.width * scale
            val drawH = bitmap.height * scale
            val left = (width - drawW) / 2f
            val top = (height - drawH) / 2f
            bgPaint.alpha = backgroundAlpha
            canvas.drawBitmap(
                bitmap,
                Rect(0, 0, bitmap.width, bitmap.height),
                RectF(left, top, left + drawW, top + drawH),
                bgPaint
            )
        }
        scrimPaint.color = scrimColor
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
    }


    // ------------------------------------------------------------ 触摸

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            removeCallbacks(longPressRunnable)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                downX = event.x
                downY = event.y
                downTime = System.currentTimeMillis()
                dragging = false
                dragAxis = 0
                pullDownMode = false
                offsetX = 0f
                offsetY = 0f
                accumulatedTextDelta = 0f
                removeCallbacks(longPressRunnable)
                longPressFired = false
                wordDragActive = false
                activeHandle = 0
                downOnText = false
                downInTopBand = event.y >= topPullBandStart() &&
                    event.y <= topPullBandStart() + height * TOP_PULL_BAND
                downIntent = GestureResolver.resolveTap(event.x, event.y, width, height, edgeWidth)
                // 边缘手势改为「拖动时才判定」，这样边缘单击仍按分区翻页，不会变成死区
                edgeMode = 0
                lastEdgeY = event.y
                if (hasSelection) {
                    val handle = hitHandle(event.x, event.y)
                    if (handle != 0) {
                        activeHandle = handle
                    } else {
                        // 点选区外只收起选区，不触发翻页 / 菜单
                        clearSelection()
                        downIntent = GestureIntent.None
                    }
                    return true
                }
                downOnText = isInsideText(event.x, event.y)
                if (downOnText) postDelayed(longPressRunnable, LONG_PRESS_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeHandle != 0) {
                    dragSelectionHandle(event.x, event.y)
                    return true
                }
                if (longPressFired) {
                    if (wordDragActive) dragWordSelection(event.x, event.y)
                    return true
                }
                val dx = event.x - downX
                val dy = event.y - downY
                if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                    removeCallbacks(longPressRunnable)
                }
                when (edgeMode) {
                    1 -> {
                        val delta = lastEdgeY - event.y
                        lastEdgeY = event.y
                        if (delta != 0f) listener?.onBrightnessDelta(delta / height * 1.15f)
                    }
                    2 -> {
                        val delta = lastEdgeY - event.y
                        lastEdgeY = event.y
                        if (delta != 0f) {
                            accumulatedTextDelta += delta / height * 120f
                            listener?.onTextSizeDelta(delta / height * 120f)
                        }
                    }
                    else -> {
                        if (!dragging && !pullDownMode) {
                            // 先判下拉加书签（仅顶部区域，且竖向下拖）
                            if (downInTopBand && dy > touchSlop && dy > abs(dx)) {
                                pullDownMode = true
                            } else {
                                // 再判左右边缘的亮度/字号拖动
                                val edgeDrag = GestureResolver.resolveEdgeDrag(downX, width, edgeWidth, dx, dy)
                                if (edgeDrag != EdgeDrag.NONE && abs(dy) > touchSlop) {
                                    edgeMode = if (edgeDrag == EdgeDrag.LEFT) 1 else 2
                                    lastEdgeY = downY
                                    return true
                                }
                            }
                        }
                        if (pullDownMode) {
                            requestFrame()
                            return true
                        }
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            dragging = true
                            dragAxis = if (abs(dx) >= abs(dy)) 1 else 2
                        }
                        if (dragging) {
                            if (dragAxis == 1) {
                                offsetX = clampHorizontal(dx)
                                offsetY = 0f
                            } else {
                                offsetY = clampVertical(dy)
                                offsetX = 0f
                            }
                            requestFrame()
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (longPressFired || activeHandle != 0) {
                    activeHandle = 0
                    longPressFired = false
                    wordDragActive = false
                    return true
                }
                val dx = event.x - downX
                val dy = event.y - downY
                val moved = abs(dx) > touchSlop || abs(dy) > touchSlop
                val elapsed = System.currentTimeMillis() - downTime

                when {
                    pullDownMode -> {
                        if (dy > height * TOP_PULL_TRIGGER) listener?.onPullDown()
                    }
                    edgeMode != 0 -> {
                        if (edgeMode == 1) listener?.onBrightnessSettled()
                        if (edgeMode == 2 && accumulatedTextDelta != 0f) listener?.onTextSizeSettled()
                    }
                    dragging && dragAxis == 1 -> settleHorizontal(dx)
                    dragging && dragAxis == 2 -> settleVertical(dy)
                    !moved && elapsed < 500 -> {
                        val intent = downIntent
                        if (intent is GestureIntent.Tap) listener?.onTapZone(intent.zone)
                    }
                    else -> animateTo(0f, 0f, 0)
                }
                edgeMode = 0
                dragging = false
                dragAxis = 0
                pullDownMode = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                activeHandle = 0
                longPressFired = false
                wordDragActive = false
                edgeMode = 0
                dragging = false
                dragAxis = 0
                pullDownMode = false
                animateTo(0f, 0f, 0)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    // ------------------------------------------------------------ 选字命中 / 拖动

    private fun bodyTopOffset(): Int =
        if (currentPage.title != null && chapterTitleHeightPx > 0) chapterTitleHeightPx else 0

    private fun ensureCurrentLayout(): StaticLayout? =
        currentLayout ?: buildLayout(currentPage.text)?.also { currentLayout = it }

    private fun isInsideText(x: Float, y: Float): Boolean {
        val layout = ensureCurrentLayout() ?: return false
        if (x < paddingLeftPx || x > paddingLeftPx + contentWidth()) return false
        val localY = y - paddingTopPx - bodyTopOffset()
        return localY >= 0f && localY <= layout.height
    }

    /** 视图坐标 → 当前页 text 内的字符下标（按行、按字宽就近吸附）。 */
    private fun offsetForPoint(layout: StaticLayout, x: Float, y: Float): Int {
        val localY = (y - paddingTopPx - bodyTopOffset()).toInt()
            .coerceIn(0, maxOf(0, layout.height - 1))
        val line = layout.getLineForVertical(localY)
        val localX = (x - paddingLeftPx).coerceIn(0f, contentWidth().toFloat())
        return layout.getOffsetForHorizontal(line, localX).coerceIn(0, currentPage.text.length)
    }

    private fun beginWordSelection(x: Float, y: Float) {
        val layout = ensureCurrentLayout() ?: return
        val text = currentPage.text
        if (text.isEmpty()) return
        val offset = offsetForPoint(layout, x, y)
        val range = wordRangeAt(text, offset)
        if (range.isEmpty()) return
        selectionStart = range.first
        selectionEnd = range.last + 1
        wordAnchorStart = selectionStart
        wordAnchorEnd = selectionEnd
        wordDragActive = true
        activeHandle = 0
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        requestFrame()
        listener?.onTextSelectionChanged()
    }

    /**
     * 长按位置的初始选区：按系统词边界（中文用 ICU 分词）选词，落点在空白上时吸到最近的字。
     * 词边界不可用（整段连成一大块等）时退化为单字，并限制在 [MAX_WORD_CHARS] 字内。
     */
    private fun wordRangeAt(text: CharSequence, offset: Int): IntRange {
        val n = text.length
        if (n == 0) return IntRange.EMPTY
        var i = offset.coerceIn(0, n - 1)
        if (isBlankChar(text[i])) {
            var l = i
            var r = i
            while (l > 0 && isBlankChar(text[l])) l--
            while (r < n - 1 && isBlankChar(text[r])) r++
            i = when {
                !isBlankChar(text[l]) -> l
                !isBlankChar(text[r]) -> r
                else -> i
            }
        }
        var start = i
        var end = i + 1
        try {
            val iterator = BreakIterator.getWordInstance(Locale.getDefault())
            iterator.setText(text.toString())
            val boundary = iterator.following(i)
            val s = iterator.previous()
            if (boundary != BreakIterator.DONE && s != BreakIterator.DONE && s <= i && boundary > i) {
                start = s
                end = boundary
            }
        } catch (_: Throwable) {
            start = i
            end = i + 1
        }
        start = start.coerceIn(0, n - 1)
        end = end.coerceIn(start + 1, n)
        if ((start until end).all { isBlankChar(text[it]) }) {
            start = i
            end = i + 1
        }
        if (end - start > MAX_WORD_CHARS) {
            start = maxOf(start, i - MAX_WORD_CHARS / 2)
            end = minOf(end, start + MAX_WORD_CHARS)
        }
        return start..(end - 1)
    }

    private fun isBlankChar(c: Char): Boolean = c.isWhitespace() || Character.isSpaceChar(c)

    private fun handleCenter(layout: StaticLayout, offset: Int, isStart: Boolean): PointF {
        val top = paddingTopPx + bodyTopOffset()
        if (isStart) {
            val line = layout.getLineForOffset(offset.coerceIn(0, currentPage.text.length))
            val x = if (offset <= layout.getLineStart(line)) {
                layout.getLineLeft(line).toFloat()
            } else {
                layout.getPrimaryHorizontal(offset)
            }
            return PointF(paddingLeftPx + x, top + layout.getLineBottom(line) + handleRadius * 0.5f)
        }
        val index = (offset - 1).coerceIn(0, maxOf(0, currentPage.text.length - 1))
        val line = layout.getLineForOffset(index)
        val lineEnd = layout.getLineEnd(line)
        val x = if (offset >= lineEnd) {
            layout.getLineRight(line).toFloat()
        } else {
            layout.getPrimaryHorizontal(offset)
        }
        return PointF(paddingLeftPx + x, top + layout.getLineBottom(line) + handleRadius * 0.5f)
    }

    private fun hitHandle(x: Float, y: Float): Int {
        if (!hasSelection) return 0
        val layout = currentLayout ?: return 0
        val start = handleCenter(layout, selectionStart, true)
        val end = handleCenter(layout, selectionEnd, false)
        val ds = hypot(x - start.x, y - start.y)
        val de = hypot(x - end.x, y - end.y)
        val limit = handleRadius + handleHitSlop
        return when {
            ds <= limit && ds <= de -> 1
            de <= limit -> 2
            else -> 0
        }
    }

    private fun applySelection(newStart: Int, newEnd: Int) {
        val total = currentPage.text.length
        val s = newStart.coerceIn(0, total)
        val e = newEnd.coerceIn(0, total)
        if (e <= s) return
        if (s == selectionStart && e == selectionEnd) return
        selectionStart = s
        selectionEnd = e
        requestFrame()
        listener?.onTextSelectionChanged()
    }

    /** 拖动手柄调整选区（至少保留一个字）。 */
    private fun dragSelectionHandle(x: Float, y: Float) {
        val layout = currentLayout ?: return
        // 手柄圆心画在行底下方半个半径处：映射回文字时扣掉这段，
        // 否则手指停在手柄圆心位置上水平拖动也会被算成下一行。
        val offset = offsetForPoint(layout, x, y - handleRadius * 0.5f - 1f)
        when (activeHandle) {
            1 -> applySelection(offset.coerceAtMost(selectionEnd - 1), selectionEnd)
            2 -> applySelection(selectionStart, offset.coerceAtLeast(selectionStart + 1))
        }
    }

    /** 长按后不松手直接拖动：从长按词向两侧扩展选区。 */
    private fun dragWordSelection(x: Float, y: Float) {
        val layout = currentLayout ?: return
        val offset = offsetForPoint(layout, x, y)
        when {
            offset < wordAnchorStart -> applySelection(offset, wordAnchorEnd)
            offset >= wordAnchorEnd -> applySelection(wordAnchorStart, offset)
            else -> applySelection(wordAnchorStart, wordAnchorEnd)
        }
    }

    private fun clampHorizontal(dx: Float): Float = when {
        dx < 0 && nextPage != null -> dx.coerceAtLeast(-width.toFloat())
        dx > 0 && prevPage != null -> dx.coerceAtMost(width.toFloat())
        else -> 0f
    }

    private fun clampVertical(dy: Float): Float = when {
        dy < 0 && nextPage != null -> dy.coerceAtLeast(-height.toFloat())
        dy > 0 && prevPage != null -> dy.coerceAtMost(height.toFloat())
        else -> 0f
    }

    private fun settleHorizontal(dx: Float) {
        val threshold = width * swipeThresholdRatio
        val direction = when {
            dx <= -threshold && nextPage != null -> 1
            dx >= threshold && prevPage != null -> -1
            else -> 0
        }
        turnPage(direction) { dir -> animateTo(-width.toFloat() * dir, 0f, dir) }
    }

    private fun settleVertical(dy: Float) {
        val threshold = height * (swipeThresholdRatio * 0.8f)
        val direction = when {
            dy <= -threshold && nextPage != null -> 1
            dy >= threshold && prevPage != null -> -1
            else -> 0
        }
        turnPage(direction) { dir -> animateTo(0f, -height.toFloat() * dir, dir) }
    }

    /** 按当前动画模式执行翻页；[slide] 是滑动模式下的具体动画。 */
    private inline fun turnPage(direction: Int, slide: (Int) -> Unit) {
        when {
            direction == 0 -> animateTo(0f, 0f, 0)
            pageAnimMode == 2 -> {
                offsetX = 0f
                offsetY = 0f
                listener?.onPageTurn(direction)
                requestFrame()
            }
            pageAnimMode == 1 -> fadeTurn(direction)
            else -> slide(direction)
        }
    }

    /** 淡出 → 换页 → 淡入。 */
    private fun fadeTurn(direction: Int) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 130
            addUpdateListener { animation ->
                pageAlpha = animation.animatedValue as Float
                requestFrame()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    offsetX = 0f
                    offsetY = 0f
                    listener?.onPageTurn(direction)
                    val fadeIn = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 170
                        addUpdateListener { a ->
                            pageAlpha = a.animatedValue as Float
                            requestFrame()
                        }
                        start()
                    }
                    animator = fadeIn
                }
            })
            start()
        }
    }

    private fun animateTo(targetX: Float, targetY: Float, direction: Int) {
        val startX = offsetX
        val startY = offsetY
        if (startX == targetX && startY == targetY) {
            requestFrame()
            return
        }
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { animation ->
                val fraction = animation.animatedValue as Float
                offsetX = startX + (targetX - startX) * fraction
                offsetY = startY + (targetY - startY) * fraction
                requestFrame()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    offsetX = 0f
                    offsetY = 0f
                    if (direction != 0) {
                        listener?.onPageTurn(direction)
                    } else {
                        requestFrame()
                    }
                }
            })
            start()
        }
    }

    // ------------------------------------------------------------ Surface

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        requestFrame()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        invalidateLayouts()
        requestFrame()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        animator?.cancel()
    }

    /** 下拉书签热区的起点：避开状态栏与系统「下拉通知栏」手势区。 */
    private fun topPullBandStart(): Float = paddingTopPx + 44f * density

    /** 顶部下拉热区：屏幕高度的 12%。 */
    private fun topPullBandHeight(): Float = height * TOP_PULL_BAND

    private companion object {
        /** 顶部下拉热区：屏幕高度的 12%。 */
        const val TOP_PULL_BAND = 0.12f

        /** 下拉超过屏幕高度的 8% 才算触发。 */
        const val TOP_PULL_TRIGGER = 0.08f

        /** 长按进入选字的时长。 */
        const val LONG_PRESS_MS = 450L

        /** 初始「词」选区最多取多少个字（中文词边界可能把整段连成一块）。 */
        const val MAX_WORD_CHARS = 32
    }
}
