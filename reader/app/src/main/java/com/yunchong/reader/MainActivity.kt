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
import com.yunchong.reader.data.ImportPreview
import com.yunchong.reader.data.ImportResult
import com.yunchong.reader.data.db.BookEntity
import com.yunchong.reader.data.db.ReaderDatabase
import com.yunchong.reader.ui.reader.ReaderActivity
import com.yunchong.reader.ui.scan.ScanController
import com.yunchong.reader.ui.shelf.BookAdapter
import kotlinx.coroutines.launch

/**
 * 书架（首版）：列表 + 空态 + SAF 导入。
 * 封面、分组、排序、多选等按 docs/DESIGN.md §16.5 在后续补齐。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var db: ReaderDatabase
    private lateinit var importer: BookImporter
    private lateinit var scanController: ScanController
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

    /** 勾选「删除源文件」但源目录只有读权限时，记下待删除的书籍等用户重新选择文件夹授权。 */
    private var pendingReauthIds: List<Long>? = null
    private val reauthTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        handleReauthResult(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        db = ReaderDatabase.get(this)
        importer = BookImporter(this, db)
        scanController = ScanController(this, importer)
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
        // 打开书架时自动体检源目录（只比对指纹、不复制）；有新增/变化才询问是否增量添加
        scanController.checkUpdatesOnOpen()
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
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // 部分文件管理器只给读权限：退回仅读的持久授权，本次扫描仍可用
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                    // 连读权限也不给（少数文件管理器）：本次扫描仍可用
                }
            }
            val name = android.provider.DocumentsContract.getTreeDocumentId(uri)
                .substringAfterLast(':')
                .ifEmpty { "源目录" }
            // 已经登记过的文件夹：直接走增量同步（只导入新增 / 有变化的书）
            val existing = importer.findSourceDir(uri)
            if (existing != null) {
                scanController.syncDirs(listOf(existing.id))
            } else {
                scanController.preview(uri, name) { preview ->
                    showImportPreview(uri, name, preview)
                }
            }
        }
    }

    /** 导入前先确认：显示共几本、新增几本、哪些（超出上限只列一部分）。 */
    private fun showImportPreview(
        treeUri: Uri,
        dirName: String,
        preview: ImportPreview
    ) {
        if (preview.cancelled) return
        if (preview.total == 0) {
            toast(
                if (preview.failedFolders > 0) "无法读取「$dirName」中的 ${preview.failedFolders} 个文件夹"
                else "「$dirName」里没有找到 TXT 文件"
            )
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
            if (preview.failedFolders > 0) append("，${preview.failedFolders} 个文件夹无法读取")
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
                val dirId = importer.registerSourceDir(treeUri, dirName)
                scanController.importItems(dirId, preview.newItems, keep, dirName)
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
                ImportResult.Cancelled -> toast("已取消导入")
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
        // 书架搜索框还聚焦时键盘会留在弹窗后面，先把键盘收起再弹确认框
        hideKeyboard(findViewById(R.id.search_input))
        val selected = currentBooks.filter { it.id in ids }
        val eligible = selected.count { it.sourceDirId != null && it.sourcePath != null }
        val prefs = getSharedPreferences("shelf", MODE_PRIVATE)
        val remembered = prefs.getBoolean(PREF_DELETE_SOURCE, false)
        val density = resources.displayMetrics.density

        // 对齐开源阅读 App 的删除提醒：「提醒 / 是否确认删除？」+可勾选「删除源文件」。
        // 勾选状态存 SharedPreferences，下次打开沿用上次确认时的选择。
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(
                (24 * density).toInt(), (6 * density).toInt(),
                (24 * density).toInt(), 0
            )
        }
        val checkSource = com.google.android.material.checkbox.MaterialCheckBox(this).apply {
            text = "删除源文件"
            textSize = 15f
            isChecked = remembered && eligible > 0
            isEnabled = eligible > 0
        }
        val note = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF8A8A8A.toInt())
            text = when {
                eligible == 0 -> "所选书籍不是从目录导入，没有可同时删除的外部原文件。"
                eligible < ids.size ->
                    "其中 $eligible 本来自源目录，会同时删除它们的外部原文件；其余没有可删除的外部原文件。"
                else -> "删除源文件会同时删除外部存储上的原 TXT 文件，无法恢复。"
            }
            setPadding(0, 0, 0, 0)
        }
        box.addView(checkSource)
        box.addView(
            note,
            android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val bookTitle = selected.firstOrNull()?.title.orEmpty()
        val briefTitle = if (bookTitle.length > 24) bookTitle.take(24) + "…" else bookTitle
        val message = when {
            ids.size != 1 -> "是否确认删除选中的 ${ids.size} 本书？"
            briefTitle.isNotBlank() -> "是否确认删除《$briefTitle》？"
            else -> "是否确认删除？"
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("提醒")
            .setMessage(message)
            .setView(box)
            .setPositiveButton("是") { _, _ ->
                if (eligible > 0) {
                    prefs.edit().putBoolean(PREF_DELETE_SOURCE, checkSource.isChecked).apply()
                }
                requestDelete(ids, eligible > 0 && checkSource.isChecked)
            }
            .setNegativeButton("否", null)
            .show()
    }

    /**
     * 勾选「删除源文件」后的入口：源目录只有读权限时（旧版登记只持久化了读权限），
     * 先请用户通过系统文件选择器重新选中该文件夹补上读写授权，再继续删除。
     */
    private fun requestDelete(ids: List<Long>, includeSource: Boolean) {
        if (!includeSource) {
            performDelete(ids, false)
            return
        }
        lifecycleScope.launch {
            val books = db.bookDao().allByIds(ids)
            val dirs = db.sourceDirDao().all().associateBy { it.id }
            val needing = books.mapNotNull { it.sourceDirId }.distinct()
                .mapNotNull { dirs[it] }
                .filter { !hasPersistedWrite(it.treeUri) }
            if (needing.isEmpty()) {
                performDelete(ids, true)
                return@launch
            }
            pendingReauthIds = ids
            val first = needing.first()
            androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                .setTitle("需要重新授权")
                .setMessage(
                    "要删除「${first.name}」里的外部原文件，需要重新选择一次该文件夹来确认读写权限" +
                        "（系统文件授权限制）。书架中的书和阅读进度不受影响。"
                )
                .setPositiveButton("去重新选择") { _, _ ->
                    reauthTree.launch(Uri.parse(first.treeUri))
                }
                .setNegativeButton("取消") { _, _ -> pendingReauthIds = null }
                .setOnCancelListener { pendingReauthIds = null }
                .show()
        }
    }

    private fun hasPersistedWrite(treeUri: String): Boolean =
        contentResolver.persistedUriPermissions.any {
            it.uri.toString() == treeUri && it.isWritePermission
        }

    /** 用户重新选中文件夹后的回调：确认是原源目录 → 持久化读写授权 → 继续删除。 */
    private fun handleReauthResult(uri: Uri?) {
        val ids = pendingReauthIds ?: return
        pendingReauthIds = null
        if (uri == null) {
            toast("已取消，未删除")
            return
        }
        lifecycleScope.launch {
            val dirs = db.sourceDirDao().all()
            val treeId = runCatching {
                android.provider.DocumentsContract.getTreeDocumentId(uri)
            }.getOrNull()
            val matched = dirs.firstOrNull { dir ->
                dir.treeUri == uri.toString() ||
                    (treeId != null && runCatching {
                        android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(dir.treeUri))
                    }.getOrNull() == treeId)
            }
            if (matched == null) {
                toast("选择的文件夹不是已登记的源目录，未删除")
                return@launch
            }
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (t: Throwable) {
                toast("重新授权失败：${t.message ?: "系统未授予读写权限"}")
                return@launch
            }
            // 文件选择器返回的 URI 编码可能和旧记录不同；统一成新的，后面按它查持久写权限
            if (matched.treeUri != uri.toString()) {
                db.sourceDirDao().updateTreeUri(matched.id, uri.toString())
            }
            if (!hasPersistedWrite(uri.toString())) {
                toast("没有拿到该文件夹的写权限，未删除")
                return@launch
            }
            requestDelete(ids, true)
        }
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
                    val (ok, failed) = importer.deleteSourceFiles(books)
                    if (failed > 0) "，外部原文件已删 $ok 个、失败 $failed 个" else "，外部原文件已删 $ok 个"
                }
            }

            adapter.setSelectionMode(false)
            toast("已删除 ${ids.size} 本$suffix")
            importer.purgeOrphanCopies()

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

        /** 上次确认删除时是否勾选了「删除源文件」（记住选择，下次沿用）。 */
        const val PREF_DELETE_SOURCE = "delete_source_file"
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
