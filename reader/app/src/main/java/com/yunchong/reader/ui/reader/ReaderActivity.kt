package com.yunchong.reader.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextPaint
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.yunchong.reader.R
import com.yunchong.reader.core.chapter.Chapter
import com.yunchong.reader.core.chapter.ChapterMode
import com.yunchong.reader.core.chapter.ChapterSplitter
import com.yunchong.reader.core.pagination.LayoutSpec
import com.yunchong.reader.core.pagination.PageTable
import com.yunchong.reader.core.pagination.PageTableCodec
import com.yunchong.reader.core.search.ProximitySearch
import com.yunchong.reader.core.search.SearchOptions
import com.yunchong.reader.core.text.LineBreaks
import com.yunchong.reader.core.text.NovelFormatOptions
import com.yunchong.reader.core.text.NovelFormatResult
import com.yunchong.reader.core.text.NovelFormatter
import com.yunchong.reader.core.text.SelectionQuery
import com.yunchong.reader.core.text.TextNormalize
import com.yunchong.reader.core.text.TradSimpl
import com.yunchong.reader.core.text.RepairOptions
import com.yunchong.reader.data.db.BookEntity
import com.yunchong.reader.data.db.BookmarkEntity
import com.yunchong.reader.data.db.PageIndexEntity
import com.yunchong.reader.data.db.ReaderDatabase
import com.yunchong.reader.data.db.ReadingProgressEntity
import com.yunchong.reader.data.db.SearchSessionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.charset.Charset
import java.security.MessageDigest
import kotlin.math.roundToInt

/**
 * 阅读页：解码 → 换行修复 → 分章 → 全书分页（`page_index` 缓存）→ 逐页渲染；
 * 进度落 `reading_progress`；目录与搜索都是**页内底部抽屉**，不跳页。
 *
 * 外观：支持自定义背景图 + 不透明度 + 模糊 + 文字遮罩（Win11 Mica 风格）。
 */
class ReaderActivity : AppCompatActivity() {

    private lateinit var db: ReaderDatabase
    private lateinit var appearance: ReaderAppearance

    private var bookId: Long = -1
    private var book: BookEntity? = null
    private var fullText: String = ""
    private var textSha: String = ""
    private var chapters: List<Chapter> = emptyList()
    private var table: PageTable = PageTable.empty()
    private var bookmarks: List<BookmarkEntity> = emptyList()
    /** 字号拖动时的 sp 累加器，保证按整数 sp 步进而不丢失小位移。 */
    private var textSizeSpAccum = 0f
    /** 首次渲染后展示书籍详情页。 */
    private var showDetailsOnOpen = true
    private var lastInsetLeft = 0
    private var lastInsetTop = 0
    private var lastInsetRight = 0
    private var lastInsetBottom = 0
    private lateinit var hud: ReaderHudView
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val repaginateRunnable = Runnable {
        currentLayoutHash = null
        preparePagination()
    }
    private val hudDismissRunnable = Runnable { hud.dismiss() }
    private var currentPage = 0

    private lateinit var content: PageSurfaceView
    /** 载入 / 分页失败等提示（顶部不再显示页码）。 */
    private lateinit var hintLabel: TextView
    /** 原始文本（未经断行修复），供「文本工具」反复处理。 */
    private var rawText: String = ""
    private lateinit var bottomBar: LinearLayout
    private lateinit var progressPanel: LinearLayout
    private lateinit var progressMetaRow: LinearLayout
    private lateinit var progressPercent: TextView
    private lateinit var progressBookmark: ImageView
    private lateinit var progressTheme: ImageView
    private lateinit var progressTrack: View
    private lateinit var progressLine: View
    private lateinit var seekProgress: SeekBar
    private lateinit var topRightBar: LinearLayout
    private lateinit var hudTime: TextView
    private lateinit var hudBattery: TextView
    private val statusTicker = android.os.Handler(android.os.Looper.getMainLooper())
    private val statusTick = object : Runnable {
        override fun run() {
            updateStatusHud()
            statusTicker.postDelayed(this, 30_000L)
        }
    }
    private var suppressProgressJump = false

    // 搜索状态（抽屉内共享）
    private var searchAdapter: SearchResultAdapter? = null
    private var searchTerms: List<String> = emptyList()
    private var searchInput: EditText? = null
    private var searchSeek: SeekBar? = null
    private var searchWindowLabel: TextView? = null
    private var searchCountLabel: TextView? = null
    private var searchCursor: Int = 0
    private lateinit var selectionBar: LinearLayout

    /** 当前页表对应的布局签名，用于避免重复分页。 */
    private var currentLayoutHash: String? = null
    private var paginating: Boolean = false
    private var progressRestored: Boolean = false

    private val pickBackground = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) copyBackground(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reader)
        db = ReaderDatabase.get(this)
        appearance = ReaderAppearance(this)

        applyImmersiveWithInsets()

        content = findViewById(R.id.content)
        hintLabel = findViewById(R.id.hint_label)
        bottomBar = findViewById(R.id.bottom_bar)
        progressTrack = findViewById(R.id.progress_track)
        progressLine = findViewById(R.id.reading_progress_line)
        seekProgress = findViewById(R.id.seek_reading_progress)
        progressPanel = findViewById(R.id.progress_panel)
        progressMetaRow = findViewById(R.id.progress_meta_row)
        progressPercent = findViewById(R.id.progress_percent)
        progressBookmark = findViewById(R.id.progress_bookmark)
        progressTheme = findViewById(R.id.progress_theme)
        topRightBar = findViewById(R.id.top_right_bar)
        hudTime = findViewById(R.id.hud_time)
        hudBattery = findViewById(R.id.hud_battery)
        updateStatusHud()
        bindReadingProgress()
        progressBookmark.setOnClickListener { toggleBookmarkAtCurrentPage() }
        progressTheme.setOnClickListener { toggleNightMode() }
        findViewById<TextView>(R.id.btn_prev_chapter).setOnClickListener { gotoAdjacentChapter(-1) }
        findViewById<TextView>(R.id.btn_next_chapter).setOnClickListener { gotoAdjacentChapter(1) }
        hud = findViewById(R.id.hud)
        selectionBar = findViewById(R.id.selection_bar)
        findViewById<TextView>(R.id.selection_copy).setOnClickListener { copySelectionText() }
        findViewById<TextView>(R.id.selection_search).setOnClickListener { searchSelectionText() }
        findViewById<TextView>(R.id.selection_select_all).setOnClickListener { content.selectAllPage() }
        findViewById<TextView>(R.id.selection_share).setOnClickListener { shareSelectionText() }

        configureContent()
        // 恢复上次的日间/夜间偏好，并按主题重刷整屏配色
        applyReaderTheme()
        updateProgressMeta()

        // 键盘弹出/收起、旋转、分屏都会改变正文区尺寸；尺寸变了必须重新分页，
        // 否则会出现「正文区高度为 0 时分页被跳过 → 白屏」。
            content.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val width = right - left
            val height = bottom - top
            val oldWidth = oldRight - oldLeft
            val oldHeight = oldBottom - oldTop
            if (chapters.isNotEmpty() && width > 0 && height > 0 &&
                (width != oldWidth || height != oldHeight || table.pageCount == 0)
            ) {
                preparePagination()
            }
        }

        findViewById<TextView>(R.id.btn_toc).setOnClickListener { showToc() }
        findViewById<TextView>(R.id.btn_bookmarks).apply {
            setOnClickListener { showBookmarks() }
            setOnLongClickListener {
                toggleBookmarkAtCurrentPage()
                true
            }
        }
        findViewById<TextView>(R.id.btn_settings).setOnClickListener { showSettingsMenu() }

        findViewById<TextView>(R.id.btn_details).setOnClickListener { showBookDetails() }
        findViewById<TextView>(R.id.btn_search).setOnClickListener { showSearch() }
        findViewById<TextView>(R.id.btn_tools).setOnClickListener { showTextTools() }

        bookId = intent.getLongExtra(EXTRA_BOOK_ID, -1L)
        if (bookId <= 0L) {
            finish()
            return
        }

        // 书签变化时刷新当前页的书签带与进度面板上的书签标志
        lifecycleScope.launch {
            db.bookmarkDao().observeByBook(bookId).collect { list ->
                bookmarks = list
                if (::content.isInitialized) content.bookmarked = isPageBookmarked(currentPage)
                updateProgressMeta()
            }
        }
        load()
    }

    // ---------------------------------------------------------------- 载入

    /** 配置自绘阅读页：排版参数、外观、手势回调。 */
    private val pickFont = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) importFont(uri)
    }

    private fun configureContent() {
        content.textSizePx = appearance.textSizePx
        content.lineSpacingExtraPx = appearance.lineSpacingExtraPx
        content.paragraphSpacingPx = appearance.paragraphSpacingPx
        content.swipeThresholdRatio = appearance.swipeThresholdPercent / 100f
        content.pageAnimMode = appearance.pageAnim
        content.typeface = currentTypeface()
        content.chapterTitleHeightPx = chapterTitleHeight()
        textSizeSpAccum = content.textSizePx / resources.displayMetrics.scaledDensity
        applyAppearanceToCanvas()
        applyContentInsets(0, 0, 0, 0)

        content.listener = object : PageSurfaceView.Listener {
            override fun onTapZone(zone: TapZone) {
                when (zone) {
                    TapZone.PREVIOUS -> turn(-1)
                    TapZone.NEXT -> turn(1)
                    TapZone.MENU -> toggleBottomBar()
                }
            }

            override fun onPageTurn(direction: Int) = turn(direction)

            override fun onPullDown() = toggleBookmarkAtCurrentPage()

            override fun onBrightnessDelta(delta: Float) {
                adjustBrightness(delta)
                hud.showBrightness(currentBrightnessFraction())
            }

            override fun onBrightnessSettled() {
                scheduleHudDismiss()
            }

            override fun onTextSizeDelta(delta: Float) {
                val scaledDensity = resources.displayMetrics.scaledDensity
                textSizeSpAccum += delta / scaledDensity
                val targetSp = textSizeSpAccum.roundToInt().coerceIn(MIN_TEXT_SIZE_SP, MAX_TEXT_SIZE_SP)
                val targetPx = targetSp * scaledDensity
                if (targetPx != content.textSizePx) {
                    content.textSizePx = targetPx
                    hud.showFontSize(targetSp, MIN_TEXT_SIZE_SP, MAX_TEXT_SIZE_SP)
                    // 拖动过程中就重排，做到「无极变速」的实时反馈
                    scheduleLiveRepaginate()
                }
            }

            override fun onTextSizeSettled() {
                appearance.textSizePx = content.textSizePx
                textSizeSpAccum = content.textSizePx / resources.displayMetrics.scaledDensity
                currentLayoutHash = null
                preparePagination()
                scheduleHudDismiss()
            }

            override fun onTextSelectionChanged() = updateSelectionToolbar()
        }
    }

    private fun applyAppearanceToCanvas() {
        content.backgroundBitmap = appearance.loadBackground()
        content.backgroundAlpha = appearance.backgroundAlpha
        val night = appearance.nightMode
        content.baseColor = if (night) {
            ContextCompat.getColor(this, R.color.reader_night_bg)
        } else {
            android.graphics.Color.WHITE
        }
        content.scrimColor = if (night) {
            // 夜间把文字遮罩压得更实（至少 216），避免自定义背景图把整页照得过亮
            android.graphics.Color.argb(maxOf(appearance.scrimAlpha, 216), 0x14, 0x14, 0x14)
        } else {
            android.graphics.Color.argb(appearance.scrimAlpha, 0xFA, 0xF9, 0xF6)
        }
        content.requestFrame()
    }

    /** 章节标题在页内占用的高度（关闭显示时为 0）。 */
    private fun chapterTitleHeight(): Int {
        if (!appearance.showChapterTitle) return 0
        val density = resources.displayMetrics.density
        val titleSize = content.textSizePx * 1.25f
        return (titleSize * 1.05f + 30 * density).toInt()
    }

    /** 左缘纵向滑动：只改当前窗口亮度，不动系统设置。 */
    private fun adjustBrightness(delta: Float) {
        val attrs = window.attributes
        val current = if (attrs.screenBrightness < 0f) 0.5f else attrs.screenBrightness
        attrs.screenBrightness = (current + delta).coerceIn(0.02f, 1f)
        window.attributes = attrs
    }

    private fun currentBrightnessFraction(): Float {
        val value = window.attributes.screenBrightness
        return if (value < 0f) 0.5f else value
    }

    /** 拖动字号时每隔一小段时间重排一次，避免等松手才刷新。 */
    private fun scheduleLiveRepaginate() {
        uiHandler.removeCallbacks(repaginateRunnable)
        uiHandler.postDelayed(repaginateRunnable, 140)
    }

    /** 松手后稍等再收起 HUD，方便看清最终数值。 */
    private fun scheduleHudDismiss() {
        uiHandler.removeCallbacks(hudDismissRunnable)
        uiHandler.postDelayed(hudDismissRunnable, 1500)
    }

    private fun applyImmersiveWithInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        val root = findViewById<View>(R.id.reader_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            applyContentInsets(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    /** 安全区只影响正文内边距，背景仍然铺满整屏。 */
    private fun applyContentInsets(left: Int, top: Int, right: Int, bottom: Int) {
        lastInsetLeft = left
        lastInsetTop = top
        lastInsetRight = right
        lastInsetBottom = bottom
        val density = resources.displayMetrics.density
        // 侧边留白：以设置为准，右侧补偿掉中文避头尾留下的字距空档
        val sideBase = (appearance.sidePaddingDp * density).toInt() + maxOf(left, right)
        val rightCompensation = (content.textSizePx * 0.5f).toInt()
        content.paddingLeftPx = sideBase
        content.paddingRightPx = (sideBase - rightCompensation).coerceAtLeast((sideBase * 0.45f).toInt())
        // 顶部收紧约一行：正文起点上移，但不压到顶部状态行（时间 / 电量）
        val lineHeight = content.textSizePx * 1.2f + content.lineSpacingExtraPx + content.paragraphSpacingPx
        val hudBottom = (30 * density).toInt()
        content.paddingTopPx = ((20 * density).toInt() + top - lineHeight.toInt() - (8 * density).toInt())
            .coerceAtLeast(hudBottom + (6 * density).toInt())
        // 底部只留一点点呼吸空间（页码不再占用底部，也不再在顶部显示）
        content.paddingBottomPx = bottom

        currentLayoutHash = null
        preparePagination()
    }

    private fun load() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { db.bookDao().getById(bookId) }
            if (loaded == null) {
                finish()
                return@launch
            }
            book = loaded
            // 只有第一次打开才自动显示详情页；之后用右上角「详情」按钮
            showDetailsOnOpen = loaded.lastReadAt == null
            val t0 = System.currentTimeMillis()

            val raw = withContext(Dispatchers.IO) { readAll(loaded.fileUri, loaded.encoding) }
            if (raw.isEmpty()) {
                hintLabel.text = "文件为空或无法读取"
                hintLabel.visibility = View.VISIBLE
                return@launch
            }
            val tRead = System.currentTimeMillis()

            val repairEnabled = appearance.repairLineBreaks
            // 修复过的正文优先用隐藏缓存（下次打开不用重算）
            val cacheFile = repairedCacheFile()
            val cached = if (cacheFile.exists()) {
                withContext(Dispatchers.IO) { runCatching { cacheFile.readText() }.getOrNull() }
            } else {
                null
            }
            rawText = cached ?: raw
            val repaired = withContext(Dispatchers.Default) {
                if (cached != null) {
                    null
                } else if (repairEnabled) {
                    val options = RepairOptions(
                        isChapterTitle = ChapterSplitter.titleMatcher(ChapterMode.CORE)
                    )
                    LineBreaks.repair(raw, options)
                } else {
                    null
                }
            }
            // 段落之间用于撑开空白的空行统一压成单换行，段间距完全由排版参数控制
            fullText = TextNormalize.collapseParagraphGaps(repaired?.text ?: (cached ?: raw))
            if (repairEnabled && (repaired?.mergedCount ?: 0) > 0) {
                val merged = repaired!!.mergedCount
                content.post { toast("已合并 $merged 处错误换行") }
            }
            val tRepair = System.currentTimeMillis()
            textSha = withContext(Dispatchers.Default) { sha256(fullText) }
            chapters = withContext(Dispatchers.Default) {
                val pattern = savedTocPattern()
                splitWithRule(pattern).ifEmpty { listOf(Chapter("正文", 0, fullText.length)) }
            }
            val tSplit = System.currentTimeMillis()
            android.util.Log.e(
                "ReaderPerf",
                "read=${tRead - t0}ms repair=${tRepair - tRead}ms split=${tSplit - tRepair}ms chars=${fullText.length} chapters=${chapters.size}"
            )

            currentLayoutHash = null
            progressRestored = false
            content.post { preparePagination() }
        }
    }

    private fun preparePagination() {
        if (paginating) return
        // 布局回调可能早于文本载入触发，此时还没有章节，必须跳过
        if (fullText.isEmpty() || chapters.isEmpty()) return
        val contentWidth = content.contentWidth()
        val contentHeight = content.contentHeight()
        android.util.Log.e(
            "ReaderLayout",
            "viewW=${content.width} viewH=${content.height} padL=${content.paddingLeftPx} padR=${
                content.paddingRightPx
            } padTop=${content.paddingTopPx} padBottom=${content.paddingBottomPx} contentW=$contentWidth contentH=$contentHeight"
        )
        if (contentWidth <= 0 || contentHeight <= 0) return

        val spec = LayoutSpec(
            fontSizePx = content.textSizePx.toInt(),
            lineSpacingExtraPx = content.lineSpacingExtraPx,
            paragraphSpacingPx = content.paragraphSpacingPx,
            horizontalPaddingPx = content.paddingLeftPx + content.paddingRightPx,
            verticalPaddingPx = content.paddingTopPx + content.paddingBottomPx,
            letterSpacingPx = 0f,
            typefaceKey = appearance.fontKey,
            contentWidthPx = contentWidth,
            contentHeightPx = contentHeight,
            chapterTitleHeightPx = content.chapterTitleHeightPx,
            overlapLines = appearance.overlapLines
        )
        val layoutHash = spec.layoutHash()

        // 同一布局参数下不重复分页（键盘/菜单引起的重复回调会被这里吃掉）
        if (layoutHash == currentLayoutHash && table.pageCount > 0) {
            render()
            return
        }
        currentLayoutHash = layoutHash
        paginating = true
        val anchorOffset = if (table.pageCount > 0) {
            table.pageStarts[currentPage.coerceIn(0, table.pageCount - 1)]
        } else {
            -1
        }

        lifecycleScope.launch {
            try {
                val cached = withContext(Dispatchers.IO) { db.pageIndexDao().get(bookId, layoutHash) }
                val cachedTable = if (cached != null &&
                    cached.textSha256 == textSha &&
                    cached.chapterCount == chapters.size
                ) {
                    withContext(Dispatchers.Default) {
                        runCatching { PageTableCodec.decode(cached.data) }.getOrNull()
                    }
                } else {
                    null
                }
                // 缓存解不开（例如页表格式升级过）：删掉旧缓存，走重新分页
                if (cached != null && cachedTable == null) {
                    withContext(Dispatchers.IO) { db.pageIndexDao().deleteForBook(bookId) }
                }

                if (cachedTable != null) {
                    table = cachedTable
                    applyReadingPosition(anchorOffset)
                    render()
                } else {
                    // 阶段一：只分页「开头几章 + 当前进度所在章」，先把首屏显示出来
                    val progress = withContext(Dispatchers.IO) { db.readingProgressDao().get(bookId) }
                    val target = (progress?.chapterIndex ?: 0).coerceIn(0, chapters.size - 1)
                    val headCount = minOf(FIRST_BATCH_CHAPTERS, chapters.size)
                    val firstRanges = ArrayList<IntRange>()
                    firstRanges.add(0 until headCount)
                    if (target >= headCount) {
                        firstRanges.add(target until minOf(target + 2, chapters.size))
                    }
                    val partial = withContext(Dispatchers.Default) { buildTable(spec, firstRanges) }
                    table = partial
                    applyReadingPosition(anchorOffset)
                    render()
                    if (chapters.size > headCount) {
                        hintLabel.text = "正在载入…"
                        hintLabel.visibility = View.VISIBLE
                    }
                    android.util.Log.e("ReaderPerf", "firstPaint chapters=$headCount pages=${partial.pageCount}")

                    // 阶段二：后台把剩余章节补齐，完成后替换页表并保持阅读位置
                    val full = withContext(Dispatchers.Default) { buildTable(spec, null) }
                    val anchorNow = if (table.pageCount > 0) {
                        table.pageStarts[currentPage.coerceIn(0, table.pageCount - 1)]
                    } else {
                        0
                    }
                    table = full
                    applyReadingPosition(anchorNow)
                    render()
                    withContext(Dispatchers.IO) {
                        db.pageIndexDao().upsert(
                            PageIndexEntity(
                                bookId = bookId,
                                layoutHash = layoutHash,
                                textSha256 = textSha,
                                data = full.encode(),
                                pageCount = full.pageCount,
                                chapterCount = full.chapterCount,
                                createdAt = System.currentTimeMillis()
                            )
                        )
                        db.pageIndexDao().deleteOtherLayouts(bookId, layoutHash)
                    }
                    android.util.Log.e("ReaderPerf", "fullReady pages=${full.pageCount}")
                }

                withContext(Dispatchers.IO) {
                    db.bookDao().updateLastRead(bookId, System.currentTimeMillis())
                }
            } finally {
                paginating = false
            }
        }
    }

    /** 首次进入按进度跳转；之后按全局字符偏移保持位置。 */
    private suspend fun applyReadingPosition(anchorOffset: Int) {
        if (!progressRestored) {
            restoreProgress()
            progressRestored = true
        } else if (anchorOffset >= 0 && table.pageCount > 0) {
            currentPage = table.pageOfOffset(anchorOffset)
        }
    }

    /**
     * 构建页表。[ranges] 为空表示全部分章；否则只分页给定章节，
     * 其余章节用「章首占位页」填充（用于分批加载时先出首屏）。
     */
    private fun buildTable(spec: LayoutSpec, ranges: List<IntRange>? = null): PageTable {
        val paint = content.paginationPaint()

        val pager = TxtPager(
            text = fullText,
            chapters = chapters,
            paint = paint,
            contentWidth = spec.contentWidthPx,
            contentHeight = spec.contentHeightPx,
            lineSpacingExtra = spec.lineSpacingExtraPx,
            chapterTitleInsetPx = spec.chapterTitleHeightPx,
            paragraphSpacingPx = spec.paragraphSpacingPx,
            overlapLines = spec.overlapLines
        )

        val grouped = ArrayList<MutableList<Int>>(chapters.size)
        val endsGrouped = ArrayList<MutableList<Int>>(chapters.size)
        repeat(chapters.size) {
            grouped.add(ArrayList())
            endsGrouped.add(ArrayList())
        }

        val tPaginateStart = System.currentTimeMillis()
        if (ranges == null) {
            for (page in pager.paginate()) {
                val index = page.chapterIndex.coerceIn(0, chapters.size - 1)
                grouped[index].add(page.start)
                endsGrouped[index].add(page.end)
            }
        } else {
            for (range in ranges) {
                if (range.isEmpty()) continue
                for (page in pager.paginate(range.first, range.last + 1)) {
                    val index = page.chapterIndex.coerceIn(0, chapters.size - 1)
                    grouped[index].add(page.start)
                    endsGrouped[index].add(page.end)
                }
            }
        }
        android.util.Log.e(
            "ReaderPerf",
            "paginate=${System.currentTimeMillis() - tPaginateStart}ms ranges=${ranges?.size ?: "all"}"
        )

        // 兜底：某些章可能一页都没有（例如内容为空白或尚未分页），补一个起点
        for (index in grouped.indices) {
            if (grouped[index].isEmpty()) {
                grouped[index].add(chapters[index].start)
                endsGrouped[index].add(chapters[index].end)
            }
        }
        return PageTable.of(
            grouped.map { it.toIntArray() },
            endsGrouped.map { it.toIntArray() },
            fullText.length
        )
    }

    // ------------------------------------------------------------ 进度与渲染

    private suspend fun restoreProgress() {
        if (table.pageCount == 0) return
        val progress = db.readingProgressDao().get(bookId)
        if (progress == null) {
            currentPage = 0
            return
        }
        val chapter = chapters.getOrNull(progress.chapterIndex)
        if (chapter == null) {
            currentPage = 0
            return
        }
        val global = (chapter.start + progress.charOffset).coerceIn(0, (fullText.length - 1).coerceAtLeast(0))
        currentPage = table.pageOfOffset(global)
    }

    private fun render() {
        if (table.pageCount == 0) {
            content.setPage(null, PageContent(""), null)
            hintLabel.text = "无法分页"
            hintLabel.visibility = View.VISIBLE
            return
        }
        currentPage = currentPage.coerceIn(0, table.pageCount - 1)
        hintLabel.visibility = View.GONE

        // 上一页 / 下一页都要传：只传一侧会导致那一侧的手势直接失效
        content.setPage(
            pageContentAt(currentPage - 1),
            pageContentAt(currentPage) ?: PageContent(""),
            pageContentAt(currentPage + 1)
        )
        content.bookmarked = isPageBookmarked(currentPage)
        android.util.Log.e(
            "ReaderPage",
            "p=$currentPage ch=${table.chapterOfPage(currentPage)} chStart=${table.chapterFirstPage.getOrNull(table.chapterOfPage(currentPage))} " +
                "range=${table.charRangeOfPage(currentPage)} " + content.debugInfo()
        )
        updateReadingProgress()
        if (showDetailsOnOpen) {
            showDetailsOnOpen = false
            showBookDetails()
        } else {
            maybeShowTouchGuide()
        }
    }

    /** 该页是否已有书签（用于右上角书签带）。 */
    private fun isPageBookmarked(page: Int): Boolean = bookmarkOnPage(page) != null

    /** 组装某页内容；章节首页且开启「显示章节名」时带上标题。 */
    private fun pageContentAt(page: Int): PageContent? {
        if (page < 0 || page >= table.pageCount) return null
        // 用 charRangeOfPage（起点..结束），不能再用「下一页起点」：
        // 开启上下页衔接后，本页结束会跨过下一页起点，用 next start 会把末尾几行截掉。
        val range = table.charRangeOfPage(page)
        if (range.isEmpty()) return PageContent("", null)
        val start = range.first
        val end = range.last + 1
        val chapterIndex = table.chapterOfPage(page)
        val isChapterStart = table.chapterFirstPage.getOrNull(chapterIndex) == page
        val title = if (appearance.showChapterTitle && isChapterStart) {
            chapters.getOrNull(chapterIndex)?.title
        } else {
            null
        }
        var text: CharSequence = fullText.substring(start, end)
        // 源文件里正文开头往往就有一行「第X章 ...」，画了标题后要去掉这行，否则会重复
        if (title != null) text = dropLeadingHeading(text, title)
        // 去掉页尾空行，避免最后一行空白把页面撑出空隙
        text = text.trimEnd('\n', '\r')
        return PageContent(text, title)
    }

    /** 去掉页首与章节标题重复的那一行。 */
    private fun dropLeadingHeading(text: CharSequence, title: CharSequence): CharSequence {
        val newline = text.indexOf('\n')
        if (newline <= 0 || newline > 80) return text
        val head = text.substring(0, newline).trim()
        if (head.isEmpty()) return text
        val looksLikeHeading = head == title.toString().trim() ||
            head.length <= title.length + 10
        if (!looksLikeHeading) return text
        return text.substring(newline + 1).trimStart('\n')
    }

    private fun turn(delta: Int) {
        val next = currentPage + delta
        if (table.pageCount == 0 || next < 0 || next >= table.pageCount) return
        currentPage = next
        render()
        saveProgress()
    }

    private fun toggleBottomBar() {
        val show = bottomBar.visibility != View.VISIBLE
        // 打开底栏时收起选区，避免两个工具层同时叠在正文上
        if (show) content.clearSelection()
        bottomBar.visibility = if (show) View.VISIBLE else View.GONE
        progressPanel.visibility = if (show) View.VISIBLE else View.GONE
        topRightBar.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            updateReadingProgress()
            updateProgressMeta()
        }
    }

    /**
     * 进度面板上方的信息条：全书百分比 + 当前页书签标志 + 日间/夜间切换。
     * 参考云虫爱看：百分比显示「整体书籍进度」，书签标志表示当前位置是否已加书签。
     */
    private fun updateProgressMeta() {
        if (!::progressPercent.isInitialized) return
        progressPercent.text = progressPercentText()
        val marked = table.pageCount > 0 && isPageBookmarked(currentPage)
        progressBookmark.setImageResource(
            if (marked) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark_outline
        )
        progressBookmark.contentDescription = if (marked) "取消本页书签" else "给本页加书签"
        progressTheme.setImageResource(if (appearance.nightMode) R.drawable.ic_sun else R.drawable.ic_moon)
        progressTheme.contentDescription =
            if (appearance.nightMode) "切换到日间模式" else "切换到夜间模式"
    }

    /** 全书进度：按当前页起始字符占全文的比例，保留两位小数；最后一页固定 100%。 */
    private fun progressPercentText(): String {
        if (fullText.isEmpty() || table.pageCount == 0) return "0.00%"
        val tenThousandths = if (currentPage >= table.pageCount - 1) 10000 else readingPercent()
        return String.format(java.util.Locale.ROOT, "%.2f%%", tenThousandths / 100.0)
    }

    // ---------------------------------------------------------------- 日间 / 夜间

    private fun toggleNightMode() {
        appearance.nightMode = !appearance.nightMode
        applyReaderTheme()
        toast(if (appearance.nightMode) "已切换到夜间模式" else "已切换到日间模式")
    }

    /** 按当前日间/夜间偏好重刷整屏配色：正文画布、状态行、底栏、进度面板。 */
    private fun applyReaderTheme() {
        val night = appearance.nightMode
        val bg = ContextCompat.getColor(
            this, if (night) R.color.reader_night_bg else R.color.reader_paper_bg
        )
        val fg = ContextCompat.getColor(
            this, if (night) R.color.reader_night_fg else R.color.reader_paper_fg
        )
        val secondary = ContextCompat.getColor(
            this, if (night) R.color.reader_night_secondary else R.color.reader_paper_secondary
        )
        val accent = ContextCompat.getColor(
            this, if (night) R.color.reader_night_accent else R.color.brand_primary
        )
        val barBg = ContextCompat.getColor(
            this, if (night) R.color.reader_night_bar else R.color.reader_bar_bg
        )
        val hudColor = if (night) 0x66FFFFFF else 0x997A7A7A.toInt()

        findViewById<View>(R.id.reader_root).setBackgroundColor(bg)
        content.textColor = fg
        content.chapterTitleColor = if (night) 0x99FFFFFF.toInt() else 0x99000000.toInt()
        content.selectionColor = if (night) 0x559DB8AC else 0x553E5C50
        content.selectionHandleColor = accent
        applyAppearanceToCanvas()

        hudTime.setTextColor(hudColor)
        hudBattery.setTextColor(hudColor)
        hintLabel.setTextColor(secondary)

        bottomBar.setBackgroundColor(barBg)
        for (id in intArrayOf(R.id.btn_toc, R.id.btn_search, R.id.btn_bookmarks, R.id.btn_settings)) {
            findViewById<TextView>(id).setTextColor(fg)
        }
        for (id in intArrayOf(R.id.btn_details, R.id.btn_tools)) {
            findViewById<TextView>(id).apply {
                setTextColor(accent)
                // 与底栏同底色：原来用半透明胶囊，压在白纸 / 正文上几乎看不清
                backgroundTintList = ColorStateList.valueOf(barBg)
                // bg_settings_button 的原始颜色带 8% alpha；默认的 SRC_IN 会把 255 的 tint 也乘成半透明，
                // 必须用 SRC_OVER 才能得到和底栏一样的实色
                backgroundTintMode = android.graphics.PorterDuff.Mode.SRC_OVER
            }
        }
        if (::selectionBar.isInitialized) {
            selectionBar.backgroundTintList = ColorStateList.valueOf(barBg)
            for (id in intArrayOf(
                R.id.selection_copy, R.id.selection_search, R.id.selection_select_all, R.id.selection_share
            )) {
                findViewById<TextView>(id).setTextColor(accent)
            }
        }
        findViewById<TextView>(R.id.btn_prev_chapter).setTextColor(secondary)
        findViewById<TextView>(R.id.btn_next_chapter).setTextColor(secondary)

        seekProgress.progressDrawable = ContextCompat.getDrawable(
            this, if (night) R.drawable.reader_seek_track_night else R.drawable.reader_seek_track
        )
        seekProgress.thumb = ContextCompat.getDrawable(
            this, if (night) R.drawable.reader_seek_thumb_night else R.drawable.reader_seek_thumb
        )
        progressTrack.setBackgroundColor(if (night) 0x33FFFFFF else 0x1F000000)
        progressLine.setBackgroundColor(accent)

        progressMetaRow.backgroundTintList =
            if (night) ColorStateList.valueOf(0xF2202020.toInt()) else null
        progressPercent.setTextColor(accent)
        val iconTint = ColorStateList.valueOf(if (night) 0xFF9A968D.toInt() else 0xFF6B6B6B.toInt())
        progressBookmark.imageTintList = iconTint
        progressTheme.imageTintList = iconTint

        updateProgressMeta()
    }

    /** 更新底部进度细线与可拖动进度条。 */
    private fun updateReadingProgress() {
        if (table.pageCount == 0) {
            progressLine.layoutParams = progressLine.layoutParams.also { it.width = 0 }
            return
        }
        val ratio = (currentPage + 1).toFloat() / table.pageCount
        val root = findViewById<View>(R.id.reader_root)
        val rootWidth = root.width
        if (rootWidth <= 0) {
            // 首帧还没测量完，等布局好再画一次
            root.post { updateReadingProgress() }
        } else {
            // 至少给 2dp，避免第 1 页时完全看不见
            val width = (rootWidth * ratio).toInt().coerceIn(dp(2), rootWidth)
            val params = progressLine.layoutParams
            if (params.width != width) {
                params.width = width
                progressLine.layoutParams = params
                progressLine.requestLayout()
            }
        }
        if (seekProgress.max != table.pageCount - 1) {
            seekProgress.max = (table.pageCount - 1).coerceAtLeast(0)
        }
        if (seekProgress.progress != currentPage) {
            suppressProgressJump = true
            seekProgress.progress = currentPage.coerceIn(0, seekProgress.max)
            suppressProgressJump = false
        }
        updateProgressMeta()
    }

    /** 跳到上一章 / 下一章：已在本章中间时先回本章开头。 */
    private fun gotoAdjacentChapter(direction: Int) {
        if (table.pageCount == 0 || table.chapterCount == 0) return
        val chapter = table.chapterOfPage(currentPage)
        val chapterStart = table.chapterFirstPage[chapter]
        val target = if (direction < 0) {
            if (currentPage > chapterStart + 1) chapterStart else (chapter - 1).coerceAtLeast(0)
                .let { table.chapterFirstPage[it] }
        } else {
            (chapter + 1).coerceAtMost(table.chapterCount - 1).let { table.chapterFirstPage[it] }
        }
        currentPage = target.coerceIn(0, table.pageCount - 1)
        render()
        saveProgress()
    }

    private fun bindReadingProgress() {
        seekProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || suppressProgressJump) return
                if (table.pageCount == 0) return
                currentPage = progress.coerceIn(0, table.pageCount - 1)
                render()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) {
                saveProgress()
            }
        })
    }

    /** 顶部状态行：当前时间 + 电量。 */
    private fun updateStatusHud() {
        val now = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date())
        hudTime.text = now
        val bm = getSystemService(BATTERY_SERVICE) as? android.os.BatteryManager
        val level = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        hudBattery.text = if (level in 0..100) "$level%" else ""
    }

    override fun onResume() {
        super.onResume()
        statusTicker.removeCallbacks(statusTick)
        statusTicker.post(statusTick)
    }

    override fun onPause() {
        super.onPause()
        statusTicker.removeCallbacks(statusTick)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun saveProgress() {
        if (table.pageCount == 0) return
        val chapterIndex = table.chapterOfPage(currentPage)
        val chapter = chapters.getOrNull(chapterIndex) ?: return
        val charOffset = (table.pageStarts[currentPage] - chapter.start).coerceAtLeast(0)
        val percent = if (fullText.isEmpty()) 0
        else (table.pageStarts[currentPage].toLong() * 10000 / fullText.length).toInt()

        lifecycleScope.launch(Dispatchers.IO) {
            db.readingProgressDao().upsert(
                ReadingProgressEntity(
                    bookId = bookId,
                    chapterIndex = chapterIndex,
                    charOffset = charOffset,
                    percent = percent,
                    updatedAt = System.currentTimeMillis()
                )
            )
            // 书架按 lastReadAt 排序并展示进度，这里必须同步更新
            db.bookDao().updateLastRead(bookId, System.currentTimeMillis())
        }
    }

    // ---------------------------------------------------------------- 书籍详情页

    /** 进书首屏：书籍详情（书名 / 作者 / 章节 / 字数 / 进度），轻触进入正文。 */
    private fun showBookDetails() {
        val root = findViewById<android.widget.FrameLayout>(R.id.reader_root)
        if (root.findViewById<View>(R.id.book_details) != null) return

        val view = layoutInflater.inflate(R.layout.view_book_details, root, false)
        if (appearance.nightMode) {
            // 夜间模式：详情页也跟着变深色，避免整屏发白
            view.setBackgroundColor(ContextCompat.getColor(this, R.color.reader_night_bg))
            view.findViewById<TextView>(R.id.detail_title)
                .setTextColor(ContextCompat.getColor(this, R.color.reader_night_fg))
            view.findViewById<TextView>(R.id.detail_author)
                .setTextColor(ContextCompat.getColor(this, R.color.reader_night_secondary))
            view.findViewById<TextView>(R.id.detail_meta)
                .setTextColor(ContextCompat.getColor(this, R.color.reader_night_secondary))
            view.findViewById<TextView>(R.id.detail_hint)
                .setTextColor(ContextCompat.getColor(this, R.color.reader_night_accent))
        }
        view.findViewById<TextView>(R.id.detail_title).text = book?.title.orEmpty()

        val author = view.findViewById<TextView>(R.id.detail_author)
        if (book?.author.isNullOrBlank()) {
            author.visibility = View.GONE
        } else {
            author.visibility = View.VISIBLE
            author.text = book?.author.orEmpty()
        }

        val parts = ArrayList<String>()
        parts.add("${chapters.size} 章")
        parts.add(formatWordCount(fullText.length))
        val percent = readingPercent()
        if (percent > 0) parts.add("已读 ${percent / 100}%")
        view.findViewById<TextView>(R.id.detail_meta).text = parts.joinToString("　·　")

        view.setOnClickListener { dismissBookDetails() }
        view.findViewById<View>(R.id.detail_hint).setOnClickListener { dismissBookDetails() }
        root.addView(view)
    }

    private fun dismissBookDetails() {
        val root = findViewById<android.widget.FrameLayout>(R.id.reader_root)
        root.findViewById<View>(R.id.book_details)?.let { root.removeView(it) }
    }

    private fun formatWordCount(chars: Int): String = when {
        chars >= 10000 -> String.format(java.util.Locale.ROOT, "%.1f 万字", chars / 10000f)
        chars > 0 -> "$chars 字"
        else -> "—"
    }

    /** 已读进度（1/10000）。必须用 Long 相乘：百万字书 × 10000 会超出 Int 上限。 */
    private fun readingPercent(): Int = if (fullText.isEmpty() || table.pageCount == 0) {
        0
    } else {
        (table.pageStarts[currentPage.coerceIn(0, table.pageCount - 1)].toLong() * 10000 / fullText.length)
            .toInt()
    }

    // ---------------------------------------------------------------- 触摸区说明

    /** 首次打开自动展示一次触摸区说明。 */
    private fun maybeShowTouchGuide() {
        val prefs = getSharedPreferences("reader_appearance", MODE_PRIVATE)
        if (!prefs.getBoolean("touch_guide_shown", false)) {
            prefs.edit().putBoolean("touch_guide_shown", true).apply()
            showTouchGuide()
        }
    }

    /** 阅读排版控制：字号 / 行间距 / 左右边距 / 字体，全部即时生效。 */
    private fun bindLayoutControls(view: View) {
        val scaledDensity = resources.displayMetrics.scaledDensity
        val density = resources.displayMetrics.density

        val labelFont = view.findViewById<TextView>(R.id.label_font_size)
        val seekFont = view.findViewById<SeekBar>(R.id.seek_font_size)
        seekFont.max = MAX_TEXT_SIZE_SP - MIN_TEXT_SIZE_SP
        val currentSp = (content.textSizePx / scaledDensity).roundToInt()
            .coerceIn(MIN_TEXT_SIZE_SP, MAX_TEXT_SIZE_SP)
        seekFont.progress = currentSp - MIN_TEXT_SIZE_SP
        labelFont.text = "字号 · $currentSp"

        val labelLine = view.findViewById<TextView>(R.id.label_line_spacing)
        val seekLine = view.findViewById<SeekBar>(R.id.seek_line_spacing)
        seekLine.max = 24
        seekLine.progress = (appearance.lineSpacingExtraPx / density).roundToInt().coerceIn(0, 24)
        labelLine.text = "行间距 · ${seekLine.progress}"

        val labelSide = view.findViewById<TextView>(R.id.label_side_padding)
        val seekSide = view.findViewById<SeekBar>(R.id.seek_side_padding)
        seekSide.max = 40
        seekSide.progress = appearance.sidePaddingDp
        labelSide.text = "左右边距 · ${seekSide.progress}"

        val labelParagraph = view.findViewById<TextView>(R.id.label_paragraph_spacing)
        val seekParagraph = view.findViewById<SeekBar>(R.id.seek_paragraph_spacing)
        seekParagraph.max = 40
        seekParagraph.progress = (appearance.paragraphSpacingPx / density).roundToInt().coerceIn(0, 40)
        labelParagraph.text = "段间距 · ${seekParagraph.progress}"

        val labelSwipe = view.findViewById<TextView>(R.id.label_swipe_threshold)
        val seekSwipe = view.findViewById<SeekBar>(R.id.seek_swipe_threshold)
        seekSwipe.max = 40 - 6
        seekSwipe.progress = (appearance.swipeThresholdPercent - 6).coerceIn(0, 34)
        labelSwipe.text = "翻页滑动距离 · ${seekSwipe.progress + 6}%"

        seekSwipe.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val percent = progress + 6
                labelSwipe.text = "翻页滑动距离 · $percent%"
                if (!fromUser) return
                appearance.swipeThresholdPercent = percent
                content.swipeThresholdRatio = percent / 100f
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        // 上下页衔接行数（影响分页，改完要重排）
        val labelOverlap = view.findViewById<TextView>(R.id.label_overlap)
        val seekOverlap = view.findViewById<SeekBar>(R.id.seek_overlap)
        seekOverlap.max = 3
        seekOverlap.progress = appearance.overlapLines
        labelOverlap.text = "上下页衔接 · ${seekOverlap.progress} 行"
        seekOverlap.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                labelOverlap.text = "上下页衔接 · $progress 行"
                if (!fromUser) return
                appearance.overlapLines = progress
                currentLayoutHash = null
                preparePagination()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        // 翻页动画
        val animNames = arrayOf("滑动", "淡入淡出", "无动画")
        val labelAnim = view.findViewById<TextView>(R.id.label_page_anim)
        labelAnim.text = "翻页动画 · ${animNames[appearance.pageAnim.coerceIn(0, 2)]}"
        view.findViewById<View>(R.id.row_page_anim).setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("翻页动画")
                .setSingleChoiceItems(animNames, appearance.pageAnim.coerceIn(0, 2)) { dialog, which ->
                    appearance.pageAnim = which
                    content.pageAnimMode = which
                    labelAnim.text = "翻页动画 · ${animNames[which]}"
                    dialog.dismiss()
                }
                .show()
        }

        seekParagraph.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                labelParagraph.text = "段间距 · $progress"
                if (!fromUser) return
                val px = (progress * density).toInt()
                appearance.paragraphSpacingPx = px
                content.paragraphSpacingPx = px
                scheduleLiveRepaginate()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) {
                currentLayoutHash = null
                preparePagination()
            }
        })

        seekFont.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val sp = MIN_TEXT_SIZE_SP + progress
                labelFont.text = "字号 · $sp"
                if (!fromUser) return
                content.textSizePx = sp * scaledDensity
                textSizeSpAccum = sp.toFloat()
                appearance.textSizePx = content.textSizePx
                scheduleLiveRepaginate()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) {
                currentLayoutHash = null
                preparePagination()
            }
        })

        seekLine.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                labelLine.text = "行间距 · $progress"
                if (!fromUser) return
                val px = (progress * density).toInt()
                appearance.lineSpacingExtraPx = px
                content.lineSpacingExtraPx = px
                scheduleLiveRepaginate()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) {
                currentLayoutHash = null
                preparePagination()
            }
        })

        seekSide.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                labelSide.text = "左右边距 · $progress"
                if (!fromUser) return
                appearance.sidePaddingDp = progress
                applyContentInsets(lastInsetLeft, lastInsetTop, lastInsetRight, lastInsetBottom)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) {
                currentLayoutHash = null
                preparePagination()
            }
        })

        val labelFontFamily = view.findViewById<TextView?>(R.id.label_font_family)
        labelFontFamily?.text = "字体 · ${fontDisplayName()}"
        view.findViewById<View?>(R.id.row_font_family)?.setOnClickListener {
            showFontPicker()
        }
    }

    // ---------------------------------------------------------------- 字体

    /** 当前字体对应的 Typeface；null 表示内置衬线。 */
    private fun currentTypeface(): android.graphics.Typeface? = when {
        appearance.fontKey == "sans" -> android.graphics.Typeface.SANS_SERIF
        appearance.fontKey == "serif" -> null
        appearance.fontKey.startsWith("asset:") -> {
            val name = appearance.fontKey.removePrefix("asset:")
            runCatching {
                android.graphics.Typeface.createFromAsset(assets, "fonts/$name")
            }.getOrNull()
        }
        appearance.fontKey.startsWith("file:") -> {
            val name = appearance.fontKey.removePrefix("file:")
            val file = java.io.File(appearance.fontsDir(), name)
            if (file.exists()) runCatching { android.graphics.Typeface.createFromFile(file) }.getOrNull() else null
        }
        else -> null
    }

    private fun fontDisplayName(): String = when {
        appearance.fontKey == "serif" -> "衬线（默认）"
        appearance.fontKey == "sans" -> "无衬线"
        else -> appearance.fontKey.substringAfter(':').removeSuffix(".ttf").removeSuffix(".otf")
    }

    /** 打包在 assets/fonts 下的内置字体。 */
    private fun bundledFonts(): List<String> = runCatching {
        assets.list("fonts")?.filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) } ?: emptyList()
    }.getOrDefault(emptyList())

    /** 导入自定义字体文件：复制 → 校验能否加载 → 立即应用。 */
    private fun importFont(uri: Uri) {
        lifecycleScope.launch {
            val name = runCatching {
                contentResolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null, null, null
                )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }.getOrNull() ?: "font.ttf"

            val stream = runCatching { contentResolver.openInputStream(uri) }.getOrNull()
            if (stream == null) {
                toast("无法读取该文件")
                return@launch
            }
            val saved = withContext(Dispatchers.IO) { appearance.importFont(stream, name) }
            if (saved == null) {
                toast("导入失败")
                return@launch
            }
            val file = java.io.File(appearance.fontsDir(), saved)
            val typeface = withContext(Dispatchers.IO) {
                runCatching { android.graphics.Typeface.createFromFile(file) }.getOrNull()
            }
            if (typeface == null) {
                file.delete()
                toast("不是有效的字体文件")
                return@launch
            }
            appearance.fontKey = "file:$saved"
            content.typeface = typeface
            currentLayoutHash = null
            preparePagination()
            toast("已导入并应用：$saved")
        }
    }

    /** 字体选择：内置两种 + 已导入自定义字体 + 导入入口。 */
    private fun showFontPicker() {
        val imported = appearance.importedFonts()
        val labels = ArrayList<String>()
        val keys = ArrayList<String>()
        labels.add("衬线（默认）"); keys.add("serif")
        labels.add("无衬线"); keys.add("sans")
        bundledFonts().forEach { font ->
            labels.add(font.removeSuffix(".ttf").removeSuffix(".otf") + "（内置）")
            keys.add("asset:$font")
        }
        imported.forEach { font ->
            labels.add(font.name.removeSuffix(".ttf").removeSuffix(".otf") + "（已导入）")
            keys.add("file:${font.name}")
        }
        labels.add("导入字体文件（TTF / OTF）…"); keys.add("__import__")

        var checked = keys.indexOf(appearance.fontKey).coerceAtLeast(0)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("选择字体")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                if (keys[which] == "__import__") {
                    pickFont.launch("*/*")
                    return@setSingleChoiceItems
                }
                appearance.fontKey = keys[which]
                content.typeface = currentTypeface()
                currentLayoutHash = null
                preparePagination()
                toast("字体：${labels[which]}")
            }
            .setNegativeButton("取消", null)
            .show()
        checked = checked.coerceAtLeast(0)
    }


    private fun showTouchGuide() {
        val root = findViewById<android.widget.FrameLayout>(R.id.reader_root)
        if (root.findViewById<View>(R.id.touch_guide) != null) return
        val guide = layoutInflater.inflate(R.layout.view_touch_guide, root, false)
        guide.setOnClickListener { root.removeView(guide) }
        root.addView(guide)
    }

    // ---------------------------------------------------------------- 书签

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun excerptFor(page: Int): String {
        if (page < 0 || page >= table.pageCount) return ""
        val start = table.pageStarts[page]
        val end = minOf(table.pageStarts[page + 1], start + 120)
        return fullText.substring(start, end).replace('\n', ' ').trim()
    }

    /** 当前页加/取消书签：本页范围内已有书签则取消，否则在页首添加。 */
    private fun toggleBookmarkAtCurrentPage() {
        if (table.pageCount == 0) return
        val existing = bookmarkOnPage(currentPage)
        if (existing != null) {
            lifecycleScope.launch {
                db.bookmarkDao().delete(existing.id)
                toast("已取消本页书签")
            }
            return
        }

        val chapterIndex = table.chapterOfPage(currentPage)
        val chapter = chapters.getOrNull(chapterIndex) ?: return
        val charOffset = (table.pageStarts[currentPage] - chapter.start).coerceAtLeast(0)

        lifecycleScope.launch {
            db.bookmarkDao().insert(
                BookmarkEntity(
                    bookId = bookId,
                    chapterIndex = chapterIndex,
                    charOffset = charOffset,
                    chapterName = chapter.title,
                    excerpt = excerptFor(currentPage),
                    createdAt = System.currentTimeMillis()
                )
            )
            toast("已加书签")
        }
    }

    /** 找落在本页字符范围内的书签（重排后书签未必正好在页首）。 */
    private fun bookmarkOnPage(page: Int): BookmarkEntity? {
        if (page < 0 || page >= table.pageCount) return null
        val start = table.pageStarts[page]
        val end = table.pageStarts[page + 1]
        if (end <= start) return null
        return bookmarks.firstOrNull { bookmark ->
            val chapterStart = chapters.getOrNull(bookmark.chapterIndex)?.start ?: return@firstOrNull false
            val global = chapterStart + bookmark.charOffset
            global in start until end
        }
    }

    private fun showBookmarks() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_bookmarks, null)
        val recycler = view.findViewById<RecyclerView>(R.id.recycler)
        val empty = view.findViewById<TextView>(R.id.empty_hint)

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val item = layoutInflater.inflate(R.layout.item_bookmark, parent, false)
                return object : RecyclerView.ViewHolder(item) {}
            }

            override fun getItemCount(): Int = bookmarks.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val bookmark = bookmarks[position]
                holder.itemView.findViewById<TextView>(R.id.chapter_name).text =
                    bookmark.chapterName ?: "第 ${bookmark.chapterIndex + 1} 章"
                holder.itemView.findViewById<TextView>(R.id.excerpt).text = bookmark.excerpt.orEmpty()
                holder.itemView.setOnClickListener {
                    dialog.dismiss()
                    jumpToBookmark(bookmark)
                }
                holder.itemView.findViewById<View>(R.id.btn_delete_bookmark).setOnClickListener {
                    confirmDeleteBookmark(bookmark) { dialog.dismiss() }
                }
                holder.itemView.setOnLongClickListener {
                    confirmDeleteBookmark(bookmark) { dialog.dismiss() }
                    true
                }
            }
        }

        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter
        recycler.visibility = if (bookmarks.isEmpty()) View.GONE else View.VISIBLE
        empty.visibility = if (bookmarks.isEmpty()) View.VISIBLE else View.GONE

        // 顶部「在当前页加书签」
        view.findViewById<View>(R.id.btn_add_bookmark).setOnClickListener {
            dialog.dismiss()
            toggleBookmarkAtCurrentPage()
        }

        dialog.setContentView(view)
        dialog.show()
    }

    /** 删除书签（ManDu 式的下拉书签管理：列表里直接删）。 */
    private fun confirmDeleteBookmark(bookmark: BookmarkEntity, onDeleted: () -> Unit) {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("删除这个书签？")
            .setPositiveButton("删除") { _, _ ->
                lifecycleScope.launch {
                    db.bookmarkDao().delete(bookmark.id)
                    onDeleted()
                    toast("已删除书签")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun jumpToBookmark(bookmark: BookmarkEntity) {        val chapter = chapters.getOrNull(bookmark.chapterIndex) ?: return
        val global = chapter.start + bookmark.charOffset
        currentPage = table.pageOfOffset(global).coerceIn(0, (table.pageCount - 1).coerceAtLeast(0))
        render()
        saveProgress()
    }

    // ---------------------------------------------------------------- 目录

    private fun showToc() {
        if (chapters.isEmpty()) return
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_toc, null)
        val recycler = view.findViewById<RecyclerView>(R.id.toc_list)
        recycler.layoutManager = LinearLayoutManager(this)

        val currentChapter = if (table.pageCount == 0) 0 else table.chapterOfPage(currentPage)
        recycler.adapter = TocAdapter(chapters, currentChapter) { index ->
            if (table.pageCount > 0) {
                currentPage = table.chapterFirstPage[index.coerceIn(0, table.chapterCount - 1)]
                render()
                saveProgress()
            }
            dialog.dismiss()
        }

        view.findViewById<TextView>(R.id.toc_rule_hint).text = "当前规则：" + tocRuleName()
        view.findViewById<View>(R.id.btn_toc_rule).setOnClickListener {
            dialog.dismiss()
            showTocRulePicker()
        }

        dialog.setContentView(view)
        dialog.setOnShowListener {
            // 打开目录时自动定位到当前章节：放在列表上 1/3 处，上方留几章上下文，不贴边。
            recycler.post {
                val target = currentChapter.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
                val lm = recycler.layoutManager as? LinearLayoutManager
                if (lm != null && recycler.height > 0) {
                    lm.scrollToPositionWithOffset(target, recycler.height / 3)
                } else {
                    recycler.scrollToPosition(target)
                }
            }
        }
        dialog.show()
    }

    // ---------------------------------------------------------------- 目录规则

    private fun tocRulePrefKey(): String = "toc_rule_$bookId"
    private fun tocRuleKeysPrefKey(): String = "toc_rule_keys_$bookId"
    private fun tocRuleLabelPrefKey(): String = "toc_rule_label_$bookId"

    private fun savedTocPattern(): String? =
        getSharedPreferences("reader_toc", MODE_PRIVATE).getString(tocRulePrefKey(), null)

    /** 当前规则来自多选预置时的模板 key（用于重新打开面板时恢复勾选）。 */
    private fun savedTocPresetKeys(): List<String> =
        getSharedPreferences("reader_toc", MODE_PRIVATE)
            .getString(tocRuleKeysPrefKey(), null)
            ?.split(',')
            ?.filter { it.isNotBlank() }
            ?: emptyList()

    private fun tocRuleName(): String {
        val pattern = savedTocPattern() ?: return "自动检测（智能）"
        if (pattern == "__auto__") return "自动检测（智能）"
        val label = getSharedPreferences("reader_toc", MODE_PRIVATE)
            .getString(tocRuleLabelPrefKey(), null)
        if (!label.isNullOrBlank()) return label
        val template = ChapterSplitter.TEMPLATES.firstOrNull { it.pattern == pattern }
        return template?.name ?: "自定义规则"
    }

    /** 按规则分章：null / __auto__ 走智能检测，其余按正则（含多选预置合并的正则）。 */
    private fun splitWithRule(pattern: String?): List<Chapter> {
        if (pattern == null || pattern == "__auto__") {
            val detected = ChapterSplitter.autoDetect(fullText).chapters
            if (detected.isNotEmpty()) return detected
            return ChapterSplitter.split(fullText, ChapterMode.CORE)
        }
        return ChapterSplitter.splitByPattern(fullText, pattern)
    }

    /**
     * 目录规则面板：智能检测、预置规则（可多选合并）、自定义正则；
     * AI 推断不混在这里，而是独立的 [showAiInferSheet]。
     */
    private fun showTocRulePicker() {
        val templates = ChapterSplitter.TEMPLATES
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_toc_rules, null)
        val current = view.findViewById<TextView>(R.id.toc_rule_current)
        val autoButton = view.findViewById<TextView>(R.id.btn_toc_auto)
        val container = view.findViewById<LinearLayout>(R.id.toc_presets_container)
        val applyButton = view.findViewById<TextView>(R.id.btn_toc_apply)

        val savedPattern = savedTocPattern()
        val savedKeys = savedTocPresetKeys().toSet()
        val initialChecked = if (savedKeys.isNotEmpty()) {
            templates.filter { it.key in savedKeys }.map { it.key }.toSet()
        } else {
            // 兼容旧版：当时只存了单条正则，没有 key。
            templates.filter { it.pattern == savedPattern }.map { it.key }.toSet()
        }
        val boxes = LinkedHashMap<String, com.google.android.material.checkbox.MaterialCheckBox>()

        fun checkedKeys(): List<String> =
            boxes.filterValues { it.isChecked }.keys.toList()

        fun updateApplyButton() {
            val count = checkedKeys().size
            applyButton.text = if (count == 0) "应用所选预置规则" else "应用所选（$count 条）"
            applyButton.isEnabled = count > 0
            applyButton.alpha = if (count > 0) 1f else 0.45f
        }

        templates.forEach { template ->
            val box = com.google.android.material.checkbox.MaterialCheckBox(this).apply {
                text = template.name
                textSize = 13f
                setTextColor(0xFF1A1A1A.toInt())
                minimumHeight = dp(44)
                setPadding(dp(2), dp(6), 0, dp(6))
                isChecked = template.key in initialChecked
            }
            box.setOnCheckedChangeListener { _, _ -> updateApplyButton() }
            boxes[template.key] = box
            container.addView(box)
        }

        current.text = "当前规则：" + tocRuleName()
        val isAuto = savedPattern == null || savedPattern == "__auto__"
        autoButton.text = if (isAuto) "自动检测（智能推荐）· 当前" else "自动检测（智能推荐）"
        updateApplyButton()

        autoButton.setOnClickListener {
            dialog.dismiss()
            applyTocRule(null)
        }
        applyButton.setOnClickListener {
            val chosen = checkedKeys()
            if (chosen.isEmpty()) {
                toast("至少勾选一条预置规则")
                return@setOnClickListener
            }
            val chosenTemplates = templates.filter { it.key in chosen }
            val pattern = ChapterSplitter.combinePatterns(chosenTemplates.map { it.pattern })
            val label = chosenTemplates.joinToString(" + ") { it.shortName }
            dialog.dismiss()
            applyTocRule(pattern, presetKeys = chosen, label = label)
        }
        view.findViewById<TextView>(R.id.btn_toc_custom).setOnClickListener {
            dialog.dismiss()
            askCustomTocRule()
        }
        view.findViewById<TextView>(R.id.btn_toc_ai).setOnClickListener {
            dialog.dismiss()
            showAiInferSheet()
        }

        dialog.setContentView(view)
        dialog.show()

        // 大书的匹配统计放后台，不阻塞面板显示；面板关了就不用再更新。
        lifecycleScope.launch {
            val counts = withContext(Dispatchers.Default) {
                templates.associate { template ->
                    template.key to ChapterSplitter.countByPattern(fullText, template.pattern)
                }
            }
            if (!dialog.isShowing) return@launch
            templates.forEach { template ->
                boxes[template.key]?.text = "${template.name}（匹配 ${counts[template.key] ?: 0} 章）"
            }
        }
    }

    /** AI 设置：查看/修改 API Key 与模型名，可清除。 */
    private fun showAiSettings() {
        val density = resources.displayMetrics.density
        val prefs = aiPrefs()
        val currentKey = prefs.getString("api_key", "").orEmpty()
        val currentModel = prefs.getString("model", "deepseek-chat") ?: "deepseek-chat"

        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), 0)
        }
        box.addView(android.widget.TextView(this).apply {
            text = "API Key"
            textSize = 12f
            setTextColor(0xFF6B6B6B.toInt())
        })
        val keyInput = EditText(this).apply {
            hint = "sk-…"
            setText(currentKey)
            setSingleLine(true)
            setTextSize(13f)
        }
        box.addView(keyInput)
        box.addView(android.widget.TextView(this).apply {
            text = "模型"
            textSize = 12f
            setTextColor(0xFF6B6B6B.toInt())
            setPadding(0, (10 * density).toInt(), 0, 0)
        })
        val modelInput = EditText(this).apply {
            hint = "deepseek-chat"
            setText(currentModel)
            setSingleLine(true)
            setTextSize(13f)
        }
        box.addView(modelInput)
        box.addView(android.widget.TextView(this).apply {
            text = "Key 只保存在本机；仅在点「AI 推断」时发送样例行与少量上下文。"
            textSize = 11f
            setTextColor(0xFF9A9A9A.toInt())
            setPadding(0, (10 * density).toInt(), 0, 0)
        })

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("AI 推断设置")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val key = keyInput.text.toString().trim()
                val model = modelInput.text.toString().trim().ifEmpty { "deepseek-chat" }
                prefs.edit().putString("api_key", key).putString("model", model).apply()
                toast(if (key.isBlank()) "已清空 API Key" else "已保存（模型：$model）")
            }
            .setNeutralButton("清除 Key") { _, _ ->
                prefs.edit().remove("api_key").apply()
                toast("已清除 API Key")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 判断某行是否是章节标题：优先用本书的目录规则，其次内置标准规则。 */
    private fun isChapterTitleLine(line: String): Boolean {
        val pattern = savedTocPattern()
        if (!pattern.isNullOrBlank() && pattern != "__auto__") {
            val regex = runCatching { Regex(pattern) }.getOrNull()
            if (regex != null) return regex.find(line)?.range?.first == 0
        }
        return ChapterSplitter.titleMatcher(ChapterMode.CORE)(line)
    }

    // ---------------------------------------------------------------- 文本工具

    private fun sectionTitle(text: String) = android.widget.TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(0xFF8A8A8A.toInt())
        setPadding(0, dp(14), 0, dp(6))
    }

    private fun hintText(text: String) = android.widget.TextView(this).apply {
        this.text = text
        textSize = 11f
        setTextColor(0xFF9A9A9A.toInt())
        setPadding(0, dp(6), 0, 0)
    }

    /** 组内动作按钮：与上面的选项同色同块，视觉上属于同一功能。 */
    private fun actionRow(
        text: String,
        color: Int,
        bg: Int,
        onClick: () -> Unit
    ) = android.widget.TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(color)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 10f * resources.displayMetrics.density
            setColor(bg)
        }
        setOnClickListener { onClick() }
    }

    /** 一张工具卡片：标题栏可点击折叠/展开。 */
    private fun toolCard(
        title: String,
        initiallyExpanded: Boolean,
        body: android.view.View
    ): android.view.View {
        val density = resources.displayMetrics.density
        val card = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(0xFFFFFFFF.toInt())
                setStroke((1 * density).toInt(), 0x14000000)
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }
        val header = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val titleView = android.widget.TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(0xFF1A1A1A.toInt())
            layoutParams = android.widget.LinearLayout.LayoutParams(0, dp(22), 1f)
        }
        val arrow = android.widget.TextView(this).apply {
            text = if (initiallyExpanded) "▾" else "▸"
            textSize = 15f
            setTextColor(0xFF8A8A8A.toInt())
        }
        header.addView(titleView)
        header.addView(arrow)

        val bodyWrapper = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), dp(14))
            visibility = if (initiallyExpanded) android.view.View.VISIBLE else android.view.View.GONE
            addView(body)
        }
        header.setOnClickListener {
            val show = bodyWrapper.visibility != android.view.View.VISIBLE
            bodyWrapper.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
            arrow.text = if (show) "▾" else "▸"
        }
        card.addView(header)
        card.addView(bodyWrapper)
        return card
    }

    /**
     * 文本工具（参考云虫）：一个工具一张卡片，卡片可折叠。
     */
    private fun showTextTools() {
        val labels = arrayOf("UTF-8", "UCS2（UTF-16LE）", "ANSI（GBK）")
        val charsets = arrayOf("UTF-8", "UTF-16LE", "GB2312")
        val current = book?.encoding ?: "UTF-8"
        var dialog: androidx.appcompat.app.AlertDialog? = null

        // ① 编码
        val encodingBody = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        val radioGroup = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        labels.forEachIndexed { index, label ->
            radioGroup.addView(android.widget.RadioButton(this).apply {
                id = index + 1
                text = label
                textSize = 13f
                isChecked = current.equals(charsets[index], ignoreCase = true)
            })
        }
        encodingBody.addView(radioGroup)
        encodingBody.addView(
            actionRow("按所选编码重新加载", 0xFF3E5C50.toInt(), 0x143E5C50) {
                val checked = radioGroup.checkedRadioButtonId
                if (checked <= 0) {
                    toast("请先选择编码")
                } else {
                    dialog?.dismiss()
                    reencode(charsets[checked - 1])
                }
            }
        )
        encodingBody.addView(hintText("当前：$current。选错编码会乱码，随时可以改回来。"))

        // ② 智能格式化：统一段首缩进 / 清理空白（只改排版，不改文字和标点）
        val formatBody = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        formatBody.addView(
            hintText("重新排版：统一每段段首缩进，章节标题和分隔线不缩进；顺手清掉行首尾的杂乱空白。只改空白和换行，不改正文文字与标点。先预览再应用。")
        )
        val formatIndentLabels = arrayOf(
            "2 个全角空格（推荐）", "1 个全角空格", "不缩进（只清理空白）"
        )
        val formatIndents = arrayOf("\u3000\u3000", "\u3000", "")
        val formatIndentGroup = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.VERTICAL
        }
        formatIndentLabels.forEachIndexed { index, label ->
            formatIndentGroup.addView(android.widget.RadioButton(this).apply {
                id = index + 101
                text = label
                textSize = 13f
                isChecked = index == 0
            })
        }
        formatBody.addView(formatIndentGroup)
        val formatSkipHeadings = android.widget.CheckBox(this).apply {
            text = "章节标题 / 分隔线不缩进"
            textSize = 13f
            isChecked = true
        }
        val formatRepairFirst = android.widget.CheckBox(this).apply {
            text = "先合并被硬换行截断的句子（同「修复错误断行」）"
            textSize = 13f
            isChecked = false
        }
        formatBody.addView(formatSkipHeadings)
        formatBody.addView(formatRepairFirst)
        formatBody.addView(
            actionRow("预览格式化", 0xFFB04A3A.toInt(), 0x14B04A3A) {
                val checked = formatIndentGroup.checkedRadioButtonId
                val indent = formatIndents.getOrElse(checked - 101) { "\u3000\u3000" }
                dialog?.dismiss()
                smartFormat(indent, formatSkipHeadings.isChecked, formatRepairFirst.isChecked)
            }
        )
        formatBody.addView(hintText("应用后只改阅读内容并缓存；想写回文件请再用「写回本书文件」。"))

        // ③ 修复错误断行
        val repairBody = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        repairBody.addView(hintText("合并被硬换行截断的句子，包括逗号、顿号后面就换行的情况。"))
        repairBody.addView(
            actionRow("执行修复", 0xFFB04A3A.toInt(), 0x14B04A3A) {
                dialog?.dismiss()
                repairLineBreaks()
            }
        )

        // ④ 保存
        val saveBody = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        saveBody.addView(hintText("把当前文本写回本书文件（编码：$current）。修复想长期生效就点这里。"))
        saveBody.addView(
            actionRow("写回本书文件", 0xFF3E5C50.toInt(), 0x143E5C50) {
                dialog?.dismiss()
                saveToFile()
            }
        )
        saveBody.addView(
            actionRow("清除修复缓存（恢复原文）", 0xFF8A6A3A.toInt(), 0x148A6A3A) {
                dialog?.dismiss()
                clearRepairCache()
            }
        )

        // ⑤ 简繁转换（映射表来自原版 APK 自带资源）
        val scriptBody = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        scriptBody.addView(hintText("整本转换，先预览再应用；结果同样进缓存，不满意可「清除修复缓存」。"))
        scriptBody.addView(
            actionRow("转简体", 0xFF3E5C50.toInt(), 0x143E5C50) {
                dialog?.dismiss()
                convertScript(toSimplified = true)
            }
        )
        scriptBody.addView(
            actionRow("转繁体", 0xFF3E5C50.toInt(), 0x143E5C50) {
                dialog?.dismiss()
                convertScript(toSimplified = false)
            }
        )

        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), 0)
            addView(toolCard("编码", true, encodingBody))
            addView(toolCard("智能格式化", true, formatBody))
            addView(toolCard("修复错误断行", true, repairBody))
            addView(toolCard("简繁转换", false, scriptBody))
            addView(toolCard("保存", false, saveBody))
        }
        val scroll = android.widget.ScrollView(this).apply {
            addView(box)
        }

        dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("文本工具")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .create()
        dialog.show()
    }

    private data class SmartFormatOutcome(
        val result: NovelFormatResult,
        val merged: Int
    )

    /** 格式化用的结构行判定：本书目录规则 / 内置章节规则，再加分隔线。 */
    private fun formatHeadingMatcher(): (String) -> Boolean {
        val pattern = savedTocPattern()
        val custom = if (!pattern.isNullOrBlank() && pattern != "__auto__") {
            runCatching { Regex(pattern) }.getOrNull()
        } else {
            null
        }
        val builtin = ChapterSplitter.titleMatcher(ChapterMode.CORE)
        return { raw ->
            val line = raw.trim()
            val chapter = if (custom != null) {
                custom.find(line)?.range?.first == 0
            } else {
                builtin(line)
            }
            chapter || NovelFormatter.looksLikeDivider(line)
        }
    }

    /**
     * 智能格式化：可选先按现有「错误断行」规则把硬换行合并成段，再统一段首缩进。
     * 全程在后台计算；先给出统计和前后样例，用户点「应用到全文」才会替换阅读内容。
     */
    private fun smartFormat(indent: String, skipHeadings: Boolean, repairFirst: Boolean) {
        if (fullText.isEmpty()) {
            toast("还没有读到原文")
            return
        }
        val source = fullText
        val isHeading = formatHeadingMatcher()
        val isChapterTitle: (String) -> Boolean = { raw ->
            val line = raw.trim()
            isHeading(line) && !NovelFormatter.looksLikeDivider(line)
        }
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.Default) {
                var merged = 0
                var base = source
                if (repairFirst) {
                    val options = RepairOptions(
                        minLineLength = 2,
                        respectIndent = false,
                        skipChapterTitles = true,
                        isChapterTitle = { line -> isChapterTitle(line) }
                    )
                    val repaired = LineBreaks.repair(
                        TextNormalize.collapseParagraphGaps(source), options
                    )
                    base = repaired.text
                    merged = repaired.mergedCount
                }
                val result = NovelFormatter.format(
                    text = base,
                    options = NovelFormatOptions(indent = indent, skipHeadings = skipHeadings),
                    isHeading = isHeading
                )
                SmartFormatOutcome(result, merged)
            }
            if (!outcome.result.changed && outcome.merged == 0) {
                toast("格式已经很统一，无需调整")
                return@launch
            }
            showFormatPreview(outcome, indent)
        }
    }

    private fun clipFormatSample(text: String): String {
        val limit = 64
        return if (text.length <= limit) text else text.substring(0, limit) + "…"
    }

    private fun showFormatPreview(outcome: SmartFormatOutcome, indent: String) {
        val r = outcome.result
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val indentLabel = when (indent.length) {
            0 -> "不缩进"
            1 -> "1 个全角空格"
            else -> "2 个全角空格"
        }
        val summary = buildString {
            append("将改动 ${r.changedLines} 行：\n")
            append("· 正文 ${r.paragraphs} 段 → 段首缩进：$indentLabel\n")
            if (r.headings > 0) append("· 章节标题 / 分隔线 ${r.headings} 行 → 不加缩进\n")
            if (outcome.merged > 0) append("· 先合并硬换行 ${outcome.merged} 处\n")
            if (r.trimmedChars > 0) append("· 清理行首尾空白 ${r.trimmedChars} 字符\n")
            append("只改排版，不改正文文字与标点。")
        }
        box.addView(android.widget.TextView(this).apply {
            text = summary
            textSize = 13f
            setTextColor(0xFF2B2B2B.toInt())
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        val samples = r.samples.take(4)
        if (samples.isNotEmpty()) {
            box.addView(hintText("效果预览（原文 → 格式化后）：").apply {
                setPadding(0, dp(10), 0, 0)
            })
            samples.forEachIndexed { index, sample ->
                val item = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = 8f * resources.displayMetrics.density
                        setColor(0x0A000000)
                    }
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                }
                item.addView(android.widget.TextView(this).apply {
                    text = "${index + 1}. 原文：${clipFormatSample(sample.before)}"
                    textSize = 11f
                    setTextColor(0xFF8A8A8A.toInt())
                })
                item.addView(android.widget.TextView(this).apply {
                    text = "    改后：${clipFormatSample(sample.after)}"
                    textSize = 12f
                    setTextColor(0xFF1F4D3E.toInt())
                })
                box.addView(item)
            }
            if (r.changedLines > samples.size) {
                box.addView(hintText("…以及另外 ${r.changedLines - samples.size} 行变化").apply {
                    setPadding(0, dp(8), 0, 0)
                })
            }
        }
        box.addView(hintText("应用后只改阅读内容并缓存；想写回文件请再用「写回本书文件」。"))
        val scroll = android.widget.ScrollView(this).apply { addView(box) }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("智能格式化预览")
            .setView(scroll)
            .setPositiveButton("应用到全文") { _, _ ->
                lifecycleScope.launch {
                    val message = buildString {
                        append("已格式化：正文 ${r.paragraphs} 段")
                        if (outcome.merged > 0) append("，合并 ${outcome.merged} 处硬换行")
                        append("（已缓存）")
                    }
                    applyText(r.text, message)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 整本简繁转换：预览 → 应用到全文（写入缓存）。 */
    private fun convertScript(toSimplified: Boolean) {
        if (fullText.isEmpty()) return
        val what = if (toSimplified) "简体" else "繁体"
        toast("正在转换为$what…")
        val source = fullText
        lifecycleScope.launch {
            val converted = withContext(Dispatchers.Default) {
                if (toSimplified) TradSimpl.toSimplified(source) else TradSimpl.toTraditional(source)
            }
            if (converted == source) {
                toast("文本已经是$what，无需转换")
                return@launch
            }
            val changed = withContext(Dispatchers.Default) {
                TradSimpl.countChanges(source, toSimplified)
            }
            val preview = withContext(Dispatchers.Default) {
                val from = 0
                val to = minOf(80, converted.length)
                converted.substring(from, to).replace('\n', ' ')
            }
            androidx.appcompat.app.AlertDialog.Builder(this@ReaderActivity)
                .setTitle("转换为$what（改动约 $changed 处）")
                .setMessage("转换后开头预览：\n\n$preview…\n\n应用后只改阅读内容，想写回文件请再用「写回本书文件」。")
                .setPositiveButton("应用到全文") { _, _ ->
                    lifecycleScope.launch {
                        applyText(converted, "已转换为$what（已缓存）")
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    /** 用指定编码重新读原文件，走一遍完整流程。 */
    private fun reencode(charsetName: String) {
        val path = book?.fileUri ?: return
        toast("正在按 $charsetName 重新读取…")
        lifecycleScope.launch {
            val raw = withContext(Dispatchers.IO) { readAll(path, charsetName) }
            if (raw.isEmpty()) {
                toast("读取失败，编码可能不对")
                return@launch
            }
            rawText = raw
            withContext(Dispatchers.IO) { db.bookDao().updateEncoding(bookId, charsetName) }
            applyText(raw, "已切换到 $charsetName")
        }
    }

    /**
     * 手动修复：先用 [TextNormalize.collapseParagraphGaps] 压掉空行（有些书的每一行后面
     * 都夹一个空行，否则「下一行是空的」会让我们跳过所有合并），再按宽松参数合并。
     * 先给「前几处修复效果」预览，确认后再应用到全文。
     */
    private fun repairLineBreaks() {
        if (rawText.isEmpty()) {
            toast("还没有读到原文")
            return
        }
        toast("正在检查错误换行…")
        lifecycleScope.launch {
            val options = RepairOptions(
                minLineLength = 2,
                respectIndent = false,
                skipChapterTitles = true,
                isChapterTitle = { line -> isChapterTitleLine(line) }
            )
            val base = withContext(Dispatchers.Default) {
                TextNormalize.collapseParagraphGaps(rawText)
            }
            val repaired = withContext(Dispatchers.Default) { LineBreaks.repair(base, options) }
            if (repaired.mergedCount == 0) {
                toast("未发现可合并的错误换行，文本已是正常分段")
                return@launch
            }
            // 修复前后成对样本：snippet 用合并后的样子，offset 用**当前正文**里的位置（可跳转）
            val samples = withContext(Dispatchers.Default) {
                repaired.deletedOffsets.take(5).mapNotNull { idx ->
                    val from = (idx - 18).coerceAtLeast(0)
                    val to = (idx + 18).coerceAtMost(repaired.text.length)
                    val snippet = repaired.text.substring(from, to).replace('\n', ' ').trim()
                    val baseOffset = runCatching { repaired.mapBackward(idx) }.getOrDefault(0)
                    snippet to baseOffset
                }
            }
            showRepairPreview(repaired.mergedCount, samples)
        }
    }

    /** 修复预览：点某一条可跳到正文对应位置（看原始断行）。 */
    private fun showRepairPreview(
        mergedCount: Int,
        samples: List<Pair<String, Int>>
    ) {
        var dialog: androidx.appcompat.app.AlertDialog? = null
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), 0)
        }
        box.addView(hintText("共 $mergedCount 处。点击条目可跳到正文对应位置查看原始断行："))
        samples.forEachIndexed { index, (snippet, offset) ->
            box.addView(android.widget.TextView(this).apply {
                text = "${index + 1}. $snippet"
                textSize = 13f
                setTextColor(0xFF2B2B2B.toInt())
                setPadding(dp(8), dp(10), dp(8), dp(10))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 8f * resources.displayMetrics.density
                    setColor(0x0A000000)
                }
                val params = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
                layoutParams = params
                setOnClickListener {
                    dialog?.dismiss()
                    jumpToOffset(offset)
                }
            })
        }

        dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("修复错误断行（$mergedCount 处）")
            .setView(box)
            .setPositiveButton("应用到全文") { _, _ ->
                lifecycleScope.launch {
                    val options = RepairOptions(
                        minLineLength = 2,
                        respectIndent = false,
                        skipChapterTitles = true,
                isChapterTitle = { line -> isChapterTitleLine(line) }
                    )
                    val base = withContext(Dispatchers.Default) {
                        TextNormalize.collapseParagraphGaps(rawText)
                    }
                    val repaired = withContext(Dispatchers.Default) { LineBreaks.repair(base, options) }
                    applyText(repaired.text, "已合并 ${repaired.mergedCount} 处错误换行（已缓存）")
                }
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
    }

    /** 跳到指定字符位置。 */
    private fun jumpToOffset(offset: Int) {
        if (table.pageCount == 0) return
        currentPage = table.pageOfOffset(offset).coerceIn(0, table.pageCount - 1)
        render()
        saveProgress()
    }

    /** 修复后的正文缓存（隐藏目录，下次打开优先使用）。 */
    private fun repairedCacheFile(): java.io.File =
        java.io.File(java.io.File(filesDir, "cache/repaired"), "$bookId.txt")

    /** 清除修复缓存，回到原始文本。 */
    private fun clearRepairCache() {
        val path = book?.fileUri ?: return
        val charsetName = book?.encoding ?: "UTF-8"
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { repairedCacheFile().delete() }
            val raw = withContext(Dispatchers.IO) { readAll(path, charsetName) }
            if (raw.isEmpty()) {
                toast("读取原文失败")
                return@launch
            }
            rawText = raw
            applyText(raw, "已清除修复缓存，恢复原文", writeCache = false)
        }
    }

    /** 把当前阅读文本写回本书文件（应用内副本）。 */
    private fun saveToFile() {
        val path = book?.fileUri
        if (path.isNullOrBlank()) {
            toast("找不到文件路径")
            return
        }
        val charsetName = book?.encoding ?: "UTF-8"
        lifecycleScope.launch {
            var usedCharset = charsetName
            var downgraded = false
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    var charset = runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
                    // 转繁体后原编码（如 GB2312）可能表示不了新字符：退回 UTF-8 并同步记录
                    if (!charset.newEncoder().canEncode(fullText)) {
                        charset = Charsets.UTF_8
                        usedCharset = "UTF-8"
                        downgraded = true
                    }
                    java.io.File(path).writeText(fullText, charset)
                    // 写回文件后缓存与文件一致，顺手更新
                    repairedCacheFile().apply {
                        parentFile?.mkdirs()
                        writeText(fullText)
                    }
                }.isSuccess
            }
            if (ok) {
                withContext(Dispatchers.IO) {
                    db.bookDao().updateStats(bookId, chapters.size, fullText.length)
                    if (downgraded) db.bookDao().updateEncoding(bookId, usedCharset)
                }
                toast(
                    if (downgraded) "已写回本书文件（原编码无法表示新字符，已改用 UTF-8）"
                    else "已写回本书文件（$charsetName）"
                )
            } else {
                toast("写回失败")
            }
        }
    }

    /** 当前排版参数（尺寸没测量好时返回 null）。 */
    private fun currentSpec(): LayoutSpec? {
        val contentWidth = content.contentWidth()
        val contentHeight = content.contentHeight()
        if (contentWidth <= 0 || contentHeight <= 0) return null
        return LayoutSpec(
            fontSizePx = content.textSizePx.toInt(),
            lineSpacingExtraPx = content.lineSpacingExtraPx,
            paragraphSpacingPx = content.paragraphSpacingPx,
            horizontalPaddingPx = content.paddingLeftPx + content.paddingRightPx,
            verticalPaddingPx = content.paddingTopPx + content.paddingBottomPx,
            letterSpacingPx = 0f,
            typefaceKey = appearance.fontKey,
            contentWidthPx = contentWidth,
            contentHeightPx = contentHeight,
            chapterTitleHeightPx = content.chapterTitleHeightPx,
            overlapLines = appearance.overlapLines
        )
    }

    /**
     * 用新文本重建：**先换文本**再分章，然后**同步**分页并立即刷新。
     * （之前是调用异步 preparePagination + 400ms 延迟，大书分页未完成时界面不会更新，
     *  表现为「修复了但没反应」。）
     */
    private suspend fun applyText(newText: String, message: String, writeCache: Boolean = true) {
        val anchor = if (table.pageCount > 0) {
            table.pageStarts[currentPage.coerceIn(0, table.pageCount - 1)]
        } else {
            0
        }
        val normalized = TextNormalize.collapseParagraphGaps(newText)
        fullText = normalized
        textSha = withContext(Dispatchers.Default) { sha256(normalized) }
        chapters = withContext(Dispatchers.Default) {
            splitWithRule(savedTocPattern()).ifEmpty { listOf(Chapter("正文", 0, normalized.length)) }
        }

        val spec = currentSpec()
        if (spec == null) {
            toast("页面还没测量好，请稍后再试")
            return
        }
        val newTable = withContext(Dispatchers.Default) { buildTable(spec, null) }
        val layoutHash = spec.layoutHash()

        withContext(Dispatchers.IO) {
            db.pageIndexDao().deleteForBook(bookId)
            db.pageIndexDao().upsert(
                PageIndexEntity(
                    bookId = bookId,
                    layoutHash = layoutHash,
                    textSha256 = textSha,
                    data = newTable.encode(),
                    pageCount = newTable.pageCount,
                    chapterCount = newTable.chapterCount,
                    createdAt = System.currentTimeMillis()
                )
            )
            // 修复结果写入隐藏缓存，下次打开优先使用
            if (writeCache) {
                runCatching {
                    repairedCacheFile().apply {
                        parentFile?.mkdirs()
                        writeText(normalized)
                    }
                }
            }
        }

        table = newTable
        currentLayoutHash = layoutHash
        paginating = true
        progressRestored = true
        currentPage = if (newTable.pageCount > 0) {
            newTable.pageOfOffset(anchor).coerceIn(0, newTable.pageCount - 1)
        } else {
            0
        }
        render()
        saveProgress()
        paginating = false
        toast(message)
    }

    // ---------------------------------------------------------------- AI 推断

    private fun aiPrefs() = getSharedPreferences("reader_ai", MODE_PRIVATE)

    private fun askApiKey(onReady: () -> Unit) {
        val input = EditText(this).apply {
            hint = "DeepSeek API Key（sk-…）"
            setText(aiPrefs().getString("api_key", "").orEmpty())
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("配置 DeepSeek API Key")
            .setMessage("仅在点「AI 推断」时使用；会把**选中的样例行和少量上下文**发到 api.deepseek.com。")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val key = input.text.toString().trim()
                if (key.isBlank()) {
                    toast("API Key 不能为空")
                } else {
                    aiPrefs().edit().putString("api_key", key).apply()
                    onReady()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * AI 推断独立面板：① 多关键字（AND / OR）在全书中搜索候选行 → ② 勾选若干标题行
     * → ③ 交给 DeepSeek 推断行首正则。搜索与勾选都在本机完成，只上传勾选行与少量上下文。
     */
    private fun showAiInferSheet() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_toc_ai, null)
        val keywords = view.findViewById<EditText>(R.id.ai_keywords)
        val modeGroup = view.findViewById<android.widget.RadioGroup>(R.id.ai_mode_group)
        val shortOnly = view.findViewById<android.widget.CheckBox>(R.id.ai_short_only)
        val searchButton = view.findViewById<TextView>(R.id.btn_ai_search)
        val searchStatus = view.findViewById<TextView>(R.id.ai_search_status)
        val results = view.findViewById<RecyclerView>(R.id.ai_results)
        val selectedLabel = view.findViewById<TextView>(R.id.ai_selected)
        val clearButton = view.findViewById<TextView>(R.id.btn_ai_clear)
        val inferButton = view.findViewById<TextView>(R.id.btn_ai_infer)

        results.layoutManager = LinearLayoutManager(this)
        val selectedLines = LinkedHashSet<String>()
        var inferring = false
        lateinit var adapter: TocLineAdapter

        fun updateSelection() {
            selectedLabel.text = "已选 ${selectedLines.size} / $MAX_AI_SAMPLES 行"
            clearButton.visibility = if (selectedLines.isEmpty()) View.INVISIBLE else View.VISIBLE
            val ready = !inferring && selectedLines.isNotEmpty()
            inferButton.isEnabled = ready
            inferButton.alpha = if (ready) 1f else 0.45f
            inferButton.text = when {
                inferring -> "正在让 DeepSeek 推断…"
                selectedLines.isEmpty() -> "用已选行推断规则"
                else -> "用已选 ${selectedLines.size} 行推断规则"
            }
        }

        adapter = TocLineAdapter(
            isSelected = { it in selectedLines },
            onToggle = toggle@{ line ->
                if (line in selectedLines) {
                    selectedLines.remove(line)
                } else if (selectedLines.size >= MAX_AI_SAMPLES) {
                    toast("最多选 $MAX_AI_SAMPLES 行作为样例")
                    return@toggle
                } else {
                    selectedLines.add(line)
                }
                adapter.refresh()
                updateSelection()
            }
        )
        results.adapter = adapter
        updateSelection()

        fun runSearch() {
            val words = keywords.text.toString()
                .split(Regex("[\\s\\u3000]+"))
                .filter { it.isNotBlank() }
            if (words.isEmpty()) {
                searchStatus.text = "先输入至少一个关键字"
                return
            }
            val mode = if (modeGroup.checkedRadioButtonId == R.id.ai_mode_and) {
                com.yunchong.reader.core.chapter.TocLineSearch.Mode.ALL
            } else {
                com.yunchong.reader.core.chapter.TocLineSearch.Mode.ANY
            }
            val maxLineLength = if (shortOnly.isChecked) AI_SHORT_LINE_MAX else Int.MAX_VALUE
            searchStatus.text = "正在搜索…"
            searchButton.isEnabled = false
            lifecycleScope.launch {
                val result = withContext(Dispatchers.Default) {
                    com.yunchong.reader.core.chapter.TocLineSearch.search(
                        text = fullText,
                        keywords = words,
                        mode = mode,
                        maxLineLength = maxLineLength,
                        limit = AI_SEARCH_LIMIT
                    )
                }
                searchButton.isEnabled = true
                if (!dialog.isShowing) return@launch
                adapter.submit(result.hits)
                results.visibility = if (result.hits.isEmpty()) View.GONE else View.VISIBLE
                searchStatus.text = when {
                    result.total == 0 -> "没有匹配。换个关键字，或改成「任一包含（OR）」"
                    result.total > result.hits.size ->
                        "去重后共 ${result.total} 行，仅显示前 ${result.hits.size} 行；可换关键字继续搜，已选行会保留"
                    else -> "找到 ${result.total} 行；勾选其中几行作为 AI 样例"
                }
            }
        }

        searchButton.setOnClickListener { runSearch() }
        keywords.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch()
                true
            } else {
                false
            }
        }
        clearButton.setOnClickListener {
            selectedLines.clear()
            adapter.refresh()
            updateSelection()
        }
        inferButton.setOnClickListener {
            if (inferring) return@setOnClickListener
            if (selectedLines.isEmpty()) {
                toast("先勾选至少一行候选标题")
                return@setOnClickListener
            }
            val samples = selectedLines.toList()
            val start = {
                inferring = true
                updateSelection()
                runAiInfer(
                    samples = samples,
                    onApplied = { dialog.dismiss() },
                    onFinished = {
                        inferring = false
                        updateSelection()
                    }
                )
            }
            if (aiPrefs().getString("api_key", "").orEmpty().isBlank()) {
                askApiKey { start() }
            } else {
                start()
            }
        }
        view.findViewById<TextView>(R.id.btn_ai_settings).setOnClickListener { showAiSettings() }

        dialog.setContentView(view)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.let {
                it.layoutParams.height = (resources.displayMetrics.heightPixels * 0.88).toInt()
                it.requestLayout()
                // 只改高度时底部抽屉可能还停在 peek 高度，底部按钮会被屏幕裁掉；显式展开。
                val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(it)
                behavior.skipCollapsed = true
                behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            }
        }
        dialog.show()
    }

    private fun runAiInfer(
        samples: List<String>,
        onApplied: () -> Unit = {},
        onFinished: () -> Unit = {}
    ) {
        val key = aiPrefs().getString("api_key", "").orEmpty()
        val model = aiPrefs().getString("model", "deepseek-chat") ?: "deepseek-chat"
        toast("正在让 DeepSeek 推断规则…")

        lifecycleScope.launch {
            // 取第一个样例行附近的内容作上下文
            val context = withContext(Dispatchers.Default) {
                val idx = fullText.indexOf(samples.firstOrNull().orEmpty())
                if (idx < 0) {
                    emptyList()
                } else {
                    val start = (idx - 200).coerceAtLeast(0)
                    val end = (idx + 200).coerceAtMost(fullText.length)
                    fullText.substring(start, end).lines().take(12)
                }
            }

            val result = runCatching {
                com.yunchong.reader.data.AiTocInfer.infer(key, model, samples, context)
            }

            result.onSuccess { inferred ->
                val pattern = inferred.pattern
                val regex = runCatching { Regex(pattern) }.getOrNull()
                if (regex == null) {
                    androidx.appcompat.app.AlertDialog.Builder(this@ReaderActivity)
                        .setTitle("推断出的正则无法编译")
                        .setMessage(pattern)
                        .setPositiveButton("知道了", null)
                        .show()
                    onFinished()
                    return@onSuccess
                }
                val count = withContext(Dispatchers.Default) {
                    ChapterSplitter.countByPattern(fullText, pattern)
                }
                // 本地复核：这条正则是否命中用户选的全部样例
                val hit = samples.count { line ->
                    regex.find(line.trim())?.range?.first == 0
                }
                val summary = buildString {
                    append("样例（").append(samples.size).append(" 行，命中 ").append(hit).append("）：\n")
                    samples.forEach { append("  · ").append(it).append('\n') }
                    append("\n正则：\n").append(pattern)
                    append("\n\n全书匹配 ").append(count).append(" 章")
                }
                val builder = androidx.appcompat.app.AlertDialog.Builder(this@ReaderActivity)
                    .setTitle(if (hit == samples.size) "AI 推断结果" else "AI 结果（未命中全部样例）")
                    .setMessage(summary)
                    .setPositiveButton("应用") { _, _ ->
                        applyTocRule(pattern, label = "AI 推断规则")
                        onApplied()
                    }
                    .setNegativeButton("返回调整", null)
                builder.show()
                onFinished()
            }.onFailure { t ->
                androidx.appcompat.app.AlertDialog.Builder(this@ReaderActivity)
                    .setTitle("AI 推断失败")
                    .setMessage(t.message ?: t.javaClass.simpleName)
                    .setPositiveButton("知道了", null)
                    .setNeutralButton("改 Key") { _, _ -> showAiSettings() }
                    .show()
                onFinished()
            }
        }
    }

    private fun askCustomTocRule() {
        val input = EditText(this).apply {
            hint = "行首正则，例如 ^第\\d+章"
            setText(savedTocPattern().orEmpty())
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("自定义目录规则")
            .setMessage("按行匹配：行首命中即视为章节标题。")
            .setView(input)
            .setPositiveButton("应用") { _, _ ->
                val pattern = input.text.toString().trim()
                when {
                    pattern.isEmpty() -> toast("正则不能为空")
                    runCatching { Regex(pattern) }.isFailure -> toast("正则语法有误")
                    else -> applyTocRule(pattern)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 应用规则：重新分章 → 清页表缓存 → 重排 → 按字符偏移回到原位置。
     * [presetKeys] / [label] 只用于多选预置规则的面板回显；自定义与 AI 规则不传。
     */
    private fun applyTocRule(
        pattern: String?,
        presetKeys: List<String> = emptyList(),
        label: String? = null
    ) {
        val prefs = getSharedPreferences("reader_toc", MODE_PRIVATE)
        val editor = prefs.edit()
        if (pattern == null || pattern == "__auto__") {
            editor.remove(tocRulePrefKey())
                .remove(tocRuleKeysPrefKey())
                .remove(tocRuleLabelPrefKey())
        } else {
            editor.putString(tocRulePrefKey(), pattern)
            if (presetKeys.isEmpty()) editor.remove(tocRuleKeysPrefKey())
            else editor.putString(tocRuleKeysPrefKey(), presetKeys.joinToString(","))
            if (label.isNullOrBlank()) editor.remove(tocRuleLabelPrefKey())
            else editor.putString(tocRuleLabelPrefKey(), label)
        }
        editor.apply()

        val anchorOffset = if (table.pageCount > 0) {
            table.pageStarts[currentPage.coerceIn(0, table.pageCount - 1)]
        } else {
            0
        }

        lifecycleScope.launch {
            val split = withContext(Dispatchers.Default) {
                splitWithRule(pattern).ifEmpty { listOf(Chapter("正文", 0, fullText.length)) }
            }
            chapters = split
            withContext(Dispatchers.IO) { db.pageIndexDao().deleteForBook(bookId) }
            currentLayoutHash = null
            progressRestored = false
            table = PageTable.empty()
            preparePagination()
            content.postDelayed({
                if (table.pageCount > 0) {
                    currentPage = table.pageOfOffset(anchorOffset)
                        .coerceIn(0, table.pageCount - 1)
                    render()
                    saveProgress()
                }
            }, 400)
            toast("已应用目录规则，共 ${chapters.size} 章")
        }
    }

    // ---------------------------------------------------------------- 选字

    /** 让选字工具条跟随选区：默认摆在选区上方，上方放不下（或会压到状态栏）就放到下方。 */
    private fun updateSelectionToolbar() {
        if (!::selectionBar.isInitialized) return
        if (!content.hasSelection) {
            selectionBar.visibility = View.GONE
            return
        }
        if (bottomBar.visibility == View.VISIBLE) toggleBottomBar()
        val bounds = content.selectionBounds()
        if (bounds == null) {
            selectionBar.visibility = View.GONE
            return
        }
        val root = findViewById<View>(R.id.reader_root)
        val rootWidth = root.width
        val rootHeight = root.height
        if (rootWidth <= 0 || rootHeight <= 0) {
            selectionBar.post { if (content.hasSelection) updateSelectionToolbar() }
            return
        }
        selectionBar.visibility = View.VISIBLE
        selectionBar.measure(
            View.MeasureSpec.makeMeasureSpec(rootWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(rootHeight, View.MeasureSpec.AT_MOST)
        )
        val barWidth = selectionBar.measuredWidth
        val barHeight = selectionBar.measuredHeight
        val gap = dp(8)
        val edge = dp(8)
        val minTop = maxOf(lastInsetTop, 0) + dp(4)
        var top = bounds.top.toInt() - barHeight - gap
        if (top < minTop) top = bounds.bottom.toInt() + gap
        top = top.coerceIn(minTop, maxOf(minTop, rootHeight - barHeight - edge))
        val left = ((bounds.left + bounds.right) / 2f - barWidth / 2f).toInt()
            .coerceIn(edge, maxOf(edge, rootWidth - barWidth - edge))
        val params = selectionBar.layoutParams as android.widget.FrameLayout.LayoutParams
        params.gravity = android.view.Gravity.TOP or android.view.Gravity.START
        params.leftMargin = left
        params.topMargin = top
        selectionBar.layoutParams = params
    }

    private fun copySelectionText() {
        val text = content.selectedText()
        if (text.isEmpty()) return
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("云虫阅读", text))
        content.clearSelection()
        toast("已复制 ${text.length} 字")
    }

    /** 选字后直接全文搜索：选区压成单行查询，词多时把邻近窗口放大到能容下整段选区。 */
    private fun searchSelectionText() {
        val raw = content.selectedText()
        if (raw.isBlank()) return
        val query = SelectionQuery.normalize(raw)
        content.clearSelection()
        showSearch(query)
    }

    private fun shareSelectionText() {
        val text = content.selectedText()
        if (text.isEmpty()) return
        content.clearSelection()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(send, "分享选中文字"))
        } catch (t: Throwable) {
            toast("没有可用的分享应用")
        }
    }

    // ---------------------------------------------------------------- 搜索

    private fun showSearch(prefill: String? = null) {
        if (fullText.isEmpty()) return

        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_search, null)

        searchInput = view.findViewById(R.id.search_input)
        searchSeek = view.findViewById(R.id.seek_window)
        searchWindowLabel = view.findViewById(R.id.window_label)
        searchCountLabel = view.findViewById(R.id.search_count)
        val recycler = view.findViewById<RecyclerView>(R.id.search_results)
        val reset = view.findViewById<TextView>(R.id.btn_reset)
        val prev = view.findViewById<TextView>(R.id.btn_prev)
        val next = view.findViewById<TextView>(R.id.btn_next)

        recycler.layoutManager = LinearLayoutManager(this)

        searchSeek?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                searchWindowLabel?.text = "${progress + 5} 字"
            }

            override fun onStartTrackingTouch(bar: SeekBar?) = Unit

            override fun onStopTrackingTouch(bar: SeekBar?) {
                if (!searchInput?.text.isNullOrBlank()) performSearch(recycler)
            }
        })

        searchInput?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch(recycler)
                true
            } else {
                false
            }
        }

        reset.setOnClickListener {
            searchInput?.setText("")
            searchTerms = emptyList()
            searchAdapter?.submit(IntArray(0))
            searchCountLabel?.text = "未搜索"
        }

        prev.setOnClickListener { jumpRelative(-1) }
        next.setOnClickListener { jumpRelative(1) }

        dialog.setContentView(view)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.let {
                it.layoutParams.height = (resources.displayMetrics.heightPixels * 0.62).toInt()
                it.requestLayout()
            }
        }
        dialog.show()
        dialog.setOnDismissListener { searchInput = null }

        if (prefill.isNullOrBlank()) {
            restoreSearchSession(recycler)
        } else {
            searchInput?.setText(prefill)
            searchInput?.setSelection(prefill.length)
            val wanted = prefill.length.coerceIn(5, SelectionQuery.MAX_LENGTH)
            if ((searchSeek?.progress ?: 25) + 5 < wanted) {
                searchSeek?.progress = wanted - 5
            }
            performSearch(recycler)
        }
    }

    private fun performSearch(recycler: RecyclerView) {
        val raw = searchInput?.text?.toString().orEmpty()
        val terms = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) {
            searchCountLabel?.text = "请输入关键字"
            return
        }
        val window = (searchSeek?.progress ?: 25) + 5

        searchCountLabel?.text = "搜索中…"
        lifecycleScope.launch {
            val offsets = withContext(Dispatchers.Default) {
                val boundaries = chapters.map { it.start }.toIntArray()
                ProximitySearch.search(fullText, terms, SearchOptions(window = window), boundaries)
                    .map { it.start }
                    .toIntArray()
            }

            searchTerms = terms
            searchCursor = 0

            val adapter = SearchResultAdapter(fullText, terms, chapters) { index ->
                jumpToSearchResult(index)
            }
            adapter.submit(offsets)
            searchAdapter = adapter
            recycler.adapter = adapter
            recycler.scrollToPosition(0)

            updateSearchCount(offsets.size)
            saveSearchSession(raw, window, offsets, 0)
        }
    }

    private fun updateSearchCount(total: Int) {
        searchCountLabel?.text = when {
            total == 0 -> "没有匹配"
            else -> "第 ${searchCursor + 1} / 共 $total 处"
        }
    }

    private fun jumpToSearchResult(index: Int) {
        val adapter = searchAdapter ?: return
        val offset = adapter.offsetAt(index) ?: return
        searchCursor = index
        adapter.currentIndex = index
        updateSearchCount(adapter.size)

        if (table.pageCount > 0) {
            currentPage = table.pageOfOffset(offset)
            render()
            saveProgress()
        }
    }

    private fun jumpRelative(delta: Int) {
        val adapter = searchAdapter ?: return
        if (adapter.size == 0) return
        val target = (searchCursor + delta).coerceIn(0, adapter.size - 1)
        jumpToSearchResult(target)
    }

    private fun saveSearchSession(raw: String, window: Int, offsets: IntArray, cursor: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            db.searchSessionDao().insert(
                SearchSessionEntity(
                    bookId = bookId,
                    keywords = raw,
                    options = JSONObject().put("window", window).toString(),
                    hits = offsets,
                    hitCount = offsets.size,
                    cursorIndex = cursor,
                    textSha256 = textSha,
                    createdAt = System.currentTimeMillis()
                )
            )
            db.searchSessionDao().trimOld(bookId, 5)
        }
    }

    private fun restoreSearchSession(recycler: RecyclerView) {
        lifecycleScope.launch {
            val session = withContext(Dispatchers.IO) { db.searchSessionDao().latest(bookId) }
            if (session == null || session.textSha256 != textSha || session.hits.isEmpty()) return@launch

            val window = try {
                JSONObject(session.options).optInt("window", 30)
            } catch (t: Throwable) {
                30
            }

            searchInput?.setText(session.keywords)
            searchSeek?.progress = (window - 5).coerceIn(0, 195)
            searchWindowLabel?.text = "$window 字"

            val terms = session.keywords.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            searchTerms = terms
            searchCursor = session.cursorIndex.coerceIn(0, (session.hits.size - 1).coerceAtLeast(0))

            val adapter = SearchResultAdapter(fullText, terms, chapters) { index ->
                jumpToSearchResult(index)
            }
            adapter.submit(session.hits)
            adapter.currentIndex = searchCursor
            searchAdapter = adapter
            recycler.adapter = adapter
            recycler.scrollToPosition(searchCursor)

            updateSearchCount(session.hits.size)
        }
    }

    // ---------------------------------------------------------------- 外观

    private fun showAppearance() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_appearance, null)

        val labelAlpha = view.findViewById<TextView>(R.id.label_bg_alpha)
        val labelBlur = view.findViewById<TextView>(R.id.label_blur)
        val labelScrim = view.findViewById<TextView>(R.id.label_scrim)
        val seekAlpha = view.findViewById<SeekBar>(R.id.seek_bg_alpha)
        val seekBlur = view.findViewById<SeekBar>(R.id.seek_blur)
        val seekScrim = view.findViewById<SeekBar>(R.id.seek_scrim)
        val pick = view.findViewById<View>(R.id.btn_pick_bg)
        val clear = view.findViewById<View>(R.id.btn_clear_bg)

        seekAlpha.progress = appearance.backgroundAlpha
        seekBlur.progress = appearance.blurRadius
        seekScrim.progress = appearance.scrimAlpha

        fun refreshLabels() {
            labelAlpha.text = "背景不透明度 · ${seekAlpha.progress}"
            labelBlur.text = "模糊强度 · ${seekBlur.progress}"
            labelScrim.text = "文字遮罩 · ${seekScrim.progress}"
        }
        refreshLabels()

        fun applyNow() {
            appearance.backgroundAlpha = seekAlpha.progress
            appearance.blurRadius = seekBlur.progress
            appearance.scrimAlpha = seekScrim.progress
            applyAppearanceToCanvas()
            refreshLabels()
        }

        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) = refreshLabels()
            override fun onStartTrackingTouch(bar: SeekBar?) = Unit
            override fun onStopTrackingTouch(bar: SeekBar?) = applyNow()
        }
        seekAlpha.setOnSeekBarChangeListener(listener)
        seekBlur.setOnSeekBarChangeListener(listener)
        seekScrim.setOnSeekBarChangeListener(listener)

        pick.setOnClickListener { pickBackground.launch("image/*") }

        clear.setOnClickListener {
            appearance.clearBackground()
            applyAppearanceToCanvas()
        }

        dialog.setContentView(view)
        dialog.show()
    }

    /** 设置入口：低频选项折叠成两项（阅读偏好 / 外观）。 */
    private fun showSettingsMenu() {
        val density = resources.displayMetrics.density
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(0, (4 * density).toInt(), 0, (12 * density).toInt())
        }
        box.addView(android.widget.TextView(this).apply {
            text = "设置"
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFF1A1A1A.toInt())
            setPadding((20 * density).toInt(), (16 * density).toInt(), (20 * density).toInt(), (8 * density).toInt())
        })
        val entries = listOf("阅读偏好" to "字号 · 行距 · 翻页 · 字体", "外观" to "背景图 · 模糊 · 遮罩")
        val sheet = BottomSheetDialog(this)
        entries.forEachIndexed { index, (title, subtitle) ->
            val row = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((20 * density).toInt(), (14 * density).toInt(), (20 * density).toInt(), (14 * density).toInt())
                isClickable = true
                setOnClickListener {
                    sheet.dismiss()
                    if (index == 0) showTypography() else showAppearance()
                }
            }
            val texts = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            texts.addView(android.widget.TextView(this).apply {
                text = title
                textSize = 15f
                setTextColor(0xFF1A1A1A.toInt())
            })
            texts.addView(android.widget.TextView(this).apply {
                text = subtitle
                textSize = 11f
                setTextColor(0xFF9A9A9A.toInt())
                setPadding(0, (2 * density).toInt(), 0, 0)
            })
            row.addView(texts)
            row.addView(android.widget.TextView(this).apply {
                text = "›"
                textSize = 16f
                setTextColor(0xFF9A9A9A.toInt())
            })
            box.addView(row)
        }
        sheet.setContentView(box)
        sheet.show()
    }

    /** 阅读偏好：字号 / 行距 / 段间距 / 翻页 / 字体等排版设置。 */
    private fun showTypography() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_typography, null)

        val switchTitle = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(
            R.id.switch_title
        )
        switchTitle.isChecked = appearance.showChapterTitle
        switchTitle.setOnCheckedChangeListener { _, checked ->
            appearance.showChapterTitle = checked
            content.chapterTitleHeightPx = chapterTitleHeight()
            currentLayoutHash = null
            preparePagination()
        }

        view.findViewById<View>(R.id.btn_touch_guide).setOnClickListener {
            dialog.dismiss()
            showTouchGuide()
        }

        bindLayoutControls(view)

        dialog.setContentView(view)
        dialog.show()
    }

    private fun copyBackground(uri: Uri) {
        lifecycleScope.launch {
            val copied = withContext(Dispatchers.IO) {
                try {
                    val dir = File(filesDir, "background").apply { mkdirs() }
                    val target = File(dir, "bg.jpg")
                    contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    target.absolutePath
                } catch (t: Throwable) {
                    null
                }
            }
            if (copied != null) {
                appearance.backgroundPath = copied
                if (appearance.scrimAlpha < 150) appearance.scrimAlpha = 190
                applyAppearanceToCanvas()
            }
        }
    }

    // ---------------------------------------------------------------- 工具

    private fun readAll(path: String, encodingName: String?): String {
        val file = File(path)
        if (!file.exists()) return ""
        val charset = try {
            Charset.forName(encodingName ?: "UTF-8")
        } catch (t: Throwable) {
            Charsets.UTF_8
        }
        val bytes = file.readBytes()
        var offset = 0
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            offset = 3
        }
        return String(bytes, offset, bytes.size - offset, charset)
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val builder = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val v = byte.toInt() and 0xFF
            builder.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
        }
        return builder.toString()
    }

    companion object {
        const val EXTRA_BOOK_ID = "book_id"

        /** 字号可调范围（sp，整数步进）。 */
        private const val MIN_TEXT_SIZE_SP = 8
        private const val MAX_TEXT_SIZE_SP = 34

        /** 首屏先分页多少章（其余后台补全）。 */
        private const val FIRST_BATCH_CHAPTERS = 3

        /** AI 推断：最多勾选多少行样例 / 搜索结果最多显示多少行 / 默认只搜多长的短行。 */
        private const val MAX_AI_SAMPLES = 8
        private const val AI_SEARCH_LIMIT = 200
        private const val AI_SHORT_LINE_MAX = 40
    }

    /**
     * 返回键逐层关闭：书籍详情 → 触摸区说明 → 阅读工具栏/进度面板 → 退出阅读器。
     * 以前面板开着按返回会直接退出阅读器，容易误触；底部抽屉（目录/搜索/书签/设置）由 Dialog 自己处理。
     */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!::bottomBar.isInitialized) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
            return
        }
        val root = findViewById<android.widget.FrameLayout>(R.id.reader_root)
        if (root.findViewById<View>(R.id.book_details) != null) {
            dismissBookDetails()
            return
        }
        val guide = root.findViewById<View>(R.id.touch_guide)
        if (guide != null) {
            root.removeView(guide)
            return
        }
        if (content.hasSelection) {
            content.clearSelection()
            return
        }
        if (bottomBar.visibility == View.VISIBLE) {
            toggleBottomBar()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(repaginateRunnable)
        uiHandler.removeCallbacks(hudDismissRunnable)
        super.onDestroy()
    }
}
