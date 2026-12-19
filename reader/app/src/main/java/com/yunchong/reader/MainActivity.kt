package com.yunchong.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.yunchong.reader.data.BookImporter
import com.yunchong.reader.data.ImportResult
import com.yunchong.reader.data.db.BookEntity
import com.yunchong.reader.data.db.ReaderDatabase
import com.yunchong.reader.ui.reader.ReaderActivity
import com.yunchong.reader.ui.shelf.BookAdapter
import kotlinx.coroutines.launch

/**
 * 书架（首版）：列表 + 空态 + SAF 导入。
 * 封面、分组、排序、多选等按 docs/DESIGN.md §16.5 在后续补齐。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var db: ReaderDatabase
    private lateinit var adapter: BookAdapter
    private lateinit var selectionBar: View
    private lateinit var selectionCount: TextView
    private lateinit var recycler: RecyclerView
    private lateinit var topArea: View
    private lateinit var header: View
    private lateinit var btnViewMode: TextView
    private var gridMode = false
    private var sortMode = SORT_RECENT
    /** 非空表示当前在某个文件夹（分组）里。 */
    private var groupFilter: String? = null
    private var statusBarInset = 0
    private var bottomInset = 0
    private var currentBooks: List<BookEntity> = emptyList()
    private var currentProgress: Map<Long, Int> = emptyMap()
    /** 书架搜索关键字（书名 / 作者 / 分组）。 */
    private var searchQuery: String = ""
    private lateinit var emptyHintView: TextView

    private val pickDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importBook(uri)
    }

    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) addSourceDir(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        db = ReaderDatabase.get(this)
        groupFilter = intent.getStringExtra(EXTRA_GROUP)
        searchQuery = intent.getStringExtra(EXTRA_SEARCH).orEmpty()
        adapter = BookAdapter(
            onClick = { book -> openReader(book) },
            onLongClick = { /* 进入多选由适配器内部完成 */ },
            onFolderClick = { group -> openFolder(group) }
        )

        recycler = findViewById(R.id.recycler)
        recycler.adapter = adapter

        topArea = findViewById(R.id.top_area)
        header = findViewById(R.id.header)
        btnViewMode = findViewById(R.id.btn_view_mode)
        gridMode = getSharedPreferences("shelf", MODE_PRIVATE).getBoolean("grid_mode", false)
        sortMode = getSharedPreferences("shelf", MODE_PRIVATE).getInt("sort_mode", SORT_RECENT)
        btnViewMode.setOnClickListener {
            gridMode = !gridMode
            getSharedPreferences("shelf", MODE_PRIVATE).edit().putBoolean("grid_mode", gridMode).apply()
            applyViewMode()
        }
        val btnSort = findViewById<TextView>(R.id.btn_sort)
        btnSort.setOnClickListener { showSortMenu(btnSort) }
        applyViewMode()

        val emptyHint = findViewById<TextView>(R.id.empty_hint)
        emptyHintView = emptyHint

        findViewById<android.widget.EditText>(R.id.search_input).addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    searchQuery = s?.toString()?.trim().orEmpty()
                    refreshShelf()
                }
            }
        )

        val searchInput = findViewById<android.widget.EditText>(R.id.search_input)
        if (searchQuery.isNotEmpty()) {
            searchInput.visibility = View.VISIBLE
            searchInput.setText(searchQuery)
            searchInput.setSelection(searchQuery.length)
        }
        findViewById<View>(R.id.btn_shelf_search).setOnClickListener {
            if (searchInput.visibility == View.VISIBLE) {
                searchInput.setText("")
                searchInput.visibility = View.GONE
                hideKeyboard(searchInput)
            } else {
                searchInput.visibility = View.VISIBLE
                searchInput.requestFocus()
                searchInput.post {
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    imm.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        val headerTitle = findViewById<TextView>(R.id.header_title)
        groupFilter?.let { group ->
            headerTitle.text = "‹ $group"
            headerTitle.setOnClickListener { finish() }
        }
        val fab = findViewById<FloatingActionButton>(R.id.fab)
        fab.setOnClickListener { showImportMenu() }

        selectionBar = findViewById(R.id.selection_bar)
        selectionCount = findViewById(R.id.selection_count)
        findViewById<View>(R.id.btn_close_selection).setOnClickListener { adapter.setSelectionMode(false) }
        findViewById<View>(R.id.btn_select_all).setOnClickListener { adapter.selectAll() }
        findViewById<View>(R.id.btn_delete_selected).setOnClickListener { deleteSelected() }
        adapter.onSelectionChanged = { updateSelectionBar() }

        // targetSdk 35 强制 edge-to-edge：手动按系统栏内缩
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.content_root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            statusBarInset = bars.top
            bottomInset = bars.bottom
            applyInsets()
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(fab) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val params = view.layoutParams as android.view.ViewGroup.MarginLayoutParams
            params.bottomMargin = bars.bottom + dp(24)
            view.layoutParams = params
            insets
        }

        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                db.bookDao().observeAll(),
                db.readingProgressDao().observeAll()
            ) { books, progresses ->
                books to progresses.associate { it.bookId to it.percent }
            }.collect { (books, progressPercent) ->
                currentBooks = books
                currentProgress = progressPercent
                adapter.submit(buildShelfItems(sorted(books)), progressPercent)
                emptyHint.visibility = if (books.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    /** 导入入口：单文件 / 整个文件夹（登记为源目录）/ 源目录管理。 */
    private fun showImportMenu() {
        val options = arrayOf("导入文件", "导入文件夹（批量扫描）", "源目录管理")
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("导入")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> pickDocument.launch(arrayOf("text/plain", "application/octet-stream"))
                    1 -> pickTree.launch(null)
                    2 -> startActivity(Intent(this, com.yunchong.reader.ui.source.SourceActivity::class.java))
                }
            }
            .show()
    }

    private fun addSourceDir(uri: Uri) {
        lifecycleScope.launch {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // 部分文件管理器不授予持久权限，本次扫描仍可用
            }
            val importer = BookImporter(this@MainActivity, db)
            val name = android.provider.DocumentsContract.getTreeDocumentId(uri)
                .substringAfterLast(':')
                .ifEmpty { "源目录" }
            toast("正在扫描「$name」…")
            val preview = importer.preview(uri)
            showImportPreview(uri, name, preview)
        }
    }

    /** 导入前先确认：显示共几本、新增几本、哪些（超出上限只列一部分）。 */
    private fun showImportPreview(
        treeUri: Uri,
        dirName: String,
        preview: com.yunchong.reader.data.ImportPreview
    ) {
        if (preview.total == 0) {
            toast("「$dirName」里没有找到 TXT 文件")
            return
        }
        if (preview.newItems.isEmpty()) {
            toast("「$dirName」共 ${preview.total} 本，都已在书架")
            return
        }

        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_import_preview, null)
        view.findViewById<TextView>(R.id.title).text = "导入「$dirName」"
        val summary = buildString {
            append("发现 ${preview.total} 本，其中新增 ${preview.newItems.size} 本")
            if (preview.existingCount > 0) append("，已在书架 ${preview.existingCount} 本")
        }
        view.findViewById<TextView>(R.id.summary).text = summary

        val list = view.findViewById<android.widget.LinearLayout>(R.id.list)
        val shown = preview.newItems.take(MAX_PREVIEW_ROWS)
        for (item in shown) {
            list.addView(makePreviewRow(item.name, item.size))
        }
        if (preview.newItems.size > shown.size) {
            val more = TextView(this).apply {
                text = "…以及另外 ${preview.newItems.size - shown.size} 本"
                setTextColor(0xFF8A8A8A.toInt())
                textSize = 12f
                setPadding(0, dp(10), 0, 0)
            }
            list.addView(more)
        }

        view.findViewById<TextView>(R.id.btn_confirm).text = "导入 ${preview.newItems.size} 本"
        val keepStructure =
            view.findViewById<com.google.android.material.checkbox.MaterialCheckBox>(R.id.checkbox_keep_structure)
        keepStructure.isChecked =
            getSharedPreferences("shelf", MODE_PRIVATE).getBoolean("keep_structure", false)

        view.findViewById<TextView>(R.id.btn_cancel).setOnClickListener { sheet.dismiss() }
        view.findViewById<TextView>(R.id.btn_confirm).setOnClickListener {
            val keep = keepStructure.isChecked
            getSharedPreferences("shelf", MODE_PRIVATE).edit().putBoolean("keep_structure", keep).apply()
            sheet.dismiss()
            lifecycleScope.launch {
                val importer = BookImporter(this@MainActivity, db)
                val dirId = importer.registerSourceDir(treeUri, dirName)
                val summaryResult = importer.importDocuments(dirId, preview.newItems, keep)
                val skipped = preview.existingCount
                toast(
                    "已导入 ${summaryResult.added} 本" +
                        (if (skipped > 0) "，$skipped 本已在书架（未重复导入）" else "") +
                        (if (keep) "（已按文件夹分组）" else "")
                )
            }
        }

        sheet.setContentView(view)
        sheet.show()
    }

    private fun makePreviewRow(name: String, size: Long): View {
        return TextView(this).apply {
            text = "$name  ·  ${formatSize(size)}"
            setTextColor(0xFF2B2B2B.toInt())
            textSize = 13f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            setPadding(0, dp(8), 0, dp(8))
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1024f / 1024f)
        bytes >= 1024 -> String.format(java.util.Locale.ROOT, "%.0f KB", bytes / 1024f)
        else -> "$bytes B"
    }

    private fun importBook(uri: Uri) {
        lifecycleScope.launch {
            when (val result = BookImporter(this@MainActivity, db).import(uri)) {
                is ImportResult.Added -> toast("已导入：${result.title}")
                is ImportResult.Duplicate -> {
                    // 书已在书架：不重复导入，直接提示并可直接打开
                    androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle("这本书已经在书架里了")
                        .setMessage("「${result.title}」之前导入过，不会重复添加。")
                        .setPositiveButton("去阅读") { _, _ ->
                            startActivity(
                                Intent(this@MainActivity, ReaderActivity::class.java)
                                    .putExtra(ReaderActivity.EXTRA_BOOK_ID, result.bookId)
                            )
                        }
                        .setNegativeButton("知道了", null)
                        .show()
                }
                is ImportResult.Failed -> toast("导入失败：${result.reason}")
            }
        }
    }

    private fun openReader(book: BookEntity) {
        startActivity(
            Intent(this, ReaderActivity::class.java)
                .putExtra(ReaderActivity.EXTRA_BOOK_ID, book.id)
        )
    }

    /** 进入文件夹（按分组名筛一本书架），保留当前搜索关键字。 */
    private fun openFolder(group: String) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(EXTRA_GROUP, group)
                .putExtra(EXTRA_SEARCH, searchQuery)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }

    /** 收起软键盘。 */
    private fun hideKeyboard(view: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    /** 按当前搜索关键字与分组刷新书架。 */
    private fun refreshShelf() {
        val items = buildShelfItems(sorted(currentBooks))
        adapter.submit(items, currentProgress)
        val empty = items.isEmpty()
        emptyHintView.visibility = if (empty) View.VISIBLE else View.GONE
        emptyHintView.text = when {
            !empty -> ""
            searchQuery.isNotEmpty() -> "没有匹配「$searchQuery」的书"
            else -> "书架还空着\n点右下角 + 导入 TXT 或文件夹"
        }
    }

    /** 把书列表整理成「书 + 文件夹」条目；在文件夹内则只列书。 */
    private fun buildShelfItems(books: List<BookEntity>): List<com.yunchong.reader.ui.shelf.ShelfItem> {
        val query = searchQuery
        val searched = if (query.isEmpty()) {
            books
        } else {
            books.filter { book ->
                book.title.contains(query, ignoreCase = true) ||
                    book.author?.contains(query, ignoreCase = true) == true ||
                    book.groupName?.contains(query, ignoreCase = true) == true
            }
        }
        val filter = groupFilter
        if (filter != null) {
            return searched.filter { it.groupName == filter }
                .map { com.yunchong.reader.ui.shelf.ShelfItem.Book(it) }
        }
        val result = ArrayList<com.yunchong.reader.ui.shelf.ShelfItem>(searched.size)
        val folders = LinkedHashMap<String, MutableList<BookEntity>>()
        for (book in searched) {
            val group = book.groupName?.takeIf { it.isNotBlank() }
            if (group == null) {
                result.add(com.yunchong.reader.ui.shelf.ShelfItem.Book(book))
            } else {
                folders.getOrPut(group) { ArrayList() }.add(book)
            }
        }
        folders.forEach { (name, list) ->
            result.add(com.yunchong.reader.ui.shelf.ShelfItem.Folder(name, list))
        }
        return result
    }

    /** 列表 / 网格 切换。 */
    private fun applyViewMode() {
        val spans = if (resources.configuration.screenWidthDp >= 600) 4 else 3
        recycler.layoutManager = if (gridMode) {
            androidx.recyclerview.widget.GridLayoutManager(this, spans)
        } else {
            LinearLayoutManager(this)
        }
        adapter.gridSpans = spans
        adapter.gridMode = gridMode
        btnViewMode.text = if (gridMode) "☰" else "▦"

        // 网格模式：左右留白 + 每行底部的「隔板」横线
        val side = if (gridMode) dp(12) else 0
        recycler.setPadding(side, recycler.paddingTop, side, recycler.paddingBottom)

        while (recycler.itemDecorationCount > 0) {
            recycler.removeItemDecorationAt(0)
        }
        if (gridMode) {
            recycler.addItemDecoration(
                com.yunchong.reader.ui.shelf.RowDividerDecoration(
                    color = 0x1F000000,
                    thicknessPx = dp(1),
                    insetPx = dp(16)
                )
            )
        }
        applyInsets()
    }

    /** 排序菜单：最近阅读 / 书名 / 导入时间。 */
    private fun showSortMenu(anchor: View) {
        val labels = arrayOf("最近阅读", "书名", "导入时间")
        val popup = android.widget.PopupMenu(this, anchor)
        labels.forEachIndexed { index, label ->
            popup.menu.add(0, index, index, label).apply { isCheckable = true; isChecked = index == sortMode }
        }
        popup.menu.setGroupCheckable(0, true, true)
        popup.setOnMenuItemClickListener { item ->
            sortMode = item.itemId
            getSharedPreferences("shelf", MODE_PRIVATE).edit().putInt("sort_mode", sortMode).apply()
            adapter.submit(buildShelfItems(sorted(currentBooks)), currentProgress)
            true
        }
        popup.show()
    }

    private fun sorted(books: List<BookEntity>): List<BookEntity> = when (sortMode) {
        SORT_TITLE -> books.sortedWith(
            compareBy(java.text.Collator.getInstance(java.util.Locale.CHINA)) { it.title }
        )
        SORT_ADDED -> books.sortedByDescending { it.addedAt }
        else -> books.sortedWith(
            compareByDescending<BookEntity> { it.lastReadAt ?: 0L }.thenByDescending { it.addedAt }
        )
    }

    private fun applyInsets() {
        topArea.setPadding(0, statusBarInset, 0, 0)
        recycler.setPadding(
            recycler.paddingLeft,
            recycler.paddingTop,
            recycler.paddingRight,
            bottomInset + dp(96)
        )
    }

    private fun updateSelectionBar() {
        val selecting = adapter.isSelecting()
        selectionBar.visibility = if (selecting) View.VISIBLE else View.GONE
        header.visibility = if (selecting) View.GONE else View.VISIBLE
        selectionCount.text = "已选 ${adapter.selectedCount()} 本"
    }

    private fun deleteSelected() {
        val ids = adapter.selectedIds()
        if (ids.isEmpty()) {
            toast("先选几本")
            return
        }
        var includeSource = false
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("删除 ${ids.size} 本书")
            .setSingleChoiceItems(
                arrayOf("仅删除书架记录与应用内缓存", "同时删除外部原文件"),
                0
            ) { _, which -> includeSource = which == 1 }
            .setPositiveButton("删除") { _, _ -> performDelete(ids, includeSource) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun performDelete(ids: List<Long>, includeSource: Boolean) {
        lifecycleScope.launch {
            val books = db.bookDao().allByIds(ids)
            db.bookDao().deleteByIds(ids)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                books.forEach { runCatching { java.io.File(it.fileUri).delete() } }
            }

            var suffix = ""
            if (includeSource) {
                val eligible = books.count { it.sourceDirId != null && it.sourcePath != null }
                suffix = if (eligible == 0) {
                    "（这些书不是从目录导入，没有外部原文件）"
                } else {
                    val (ok, failed) = BookImporter(this@MainActivity, db).deleteSourceFiles(books)
                    if (failed > 0) "，外部原文件已删 $ok 个、失败 $failed 个" else "，外部原文件已删 $ok 个"
                }
            }

            adapter.setSelectionMode(false)
            toast("已删除 ${ids.size} 本$suffix")
            BookImporter(this@MainActivity, db).purgeOrphanCopies()

            // 同步更新源目录的书籍数（不覆盖「上次扫描时间」）
            books.mapNotNull { it.sourceDirId }.distinct().forEach { dirId ->
                db.sourceDirDao().updateBookCount(dirId, db.bookDao().countBySourceDir(dirId))
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::adapter.isInitialized && adapter.isSelecting()) {
            adapter.setSelectionMode(false)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        /** 预览最多列多少行，超出的只显示数量。 */
        const val MAX_PREVIEW_ROWS = 40

        const val SORT_RECENT = 0
        const val SORT_TITLE = 1
        const val SORT_ADDED = 2

        /** 打开某个文件夹（分组）时传入的分组名。 */
        const val EXTRA_GROUP = "shelf_group"

        /** 进入文件夹时带上当前搜索词，返回/进入后保持搜索状态。 */
        const val EXTRA_SEARCH = "shelf_search"
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
