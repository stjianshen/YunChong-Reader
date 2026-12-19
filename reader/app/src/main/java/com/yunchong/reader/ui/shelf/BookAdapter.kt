package com.yunchong.reader.ui.shelf

import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.yunchong.reader.R
import com.yunchong.reader.data.db.BookEntity

/** 书架条目：书籍或「文件夹」（一组同目录的书）。 */
sealed interface ShelfItem {
    data class Book(val book: BookEntity) : ShelfItem
    data class Folder(val name: String, val books: List<BookEntity>) : ShelfItem
}

class BookAdapter(
    private val onClick: (BookEntity) -> Unit,
    private val onLongClick: (BookEntity) -> Unit,
    private val onFolderClick: (String) -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val items = ArrayList<ShelfItem>()
    private var progressPercent: Map<Long, Int> = emptyMap()

    private var selectionMode = false
    private val selected = LinkedHashSet<Long>()

    /** 网格模式：用卡片布局；列表模式用行布局。 */
    var gridMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    /** 网格列数（与 MainActivity 保持一致）。 */
    var gridSpans: Int = 3
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    var onSelectionChanged: (() -> Unit)? = null

    fun submit(shelfItems: List<ShelfItem>, progresses: Map<Long, Int> = emptyMap()) {
        items.clear()
        items.addAll(shelfItems)
        progressPercent = progresses
        val bookIds = items.filterIsInstance<ShelfItem.Book>().map { it.book.id }.toSet()
        selected.retainAll(bookIds)
        notifyDataSetChanged()
    }

    fun isSelecting(): Boolean = selectionMode
    fun selectedIds(): List<Long> = selected.toList()
    fun selectedCount(): Int = selected.size
    fun allIds(): List<Long> = items.filterIsInstance<ShelfItem.Book>().map { it.book.id }

    fun setSelectionMode(enabled: Boolean) {
        if (selectionMode == enabled) return
        selectionMode = enabled
        if (!enabled) selected.clear()
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun toggle(id: Long) {
        if (!selected.remove(id)) selected.add(id)
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun selectAll() {
        selected.clear()
        selected.addAll(allIds())
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    fun clearSelection() {
        selected.clear()
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is ShelfItem.Folder -> VIEW_FOLDER
        is ShelfItem.Book -> if (gridMode) VIEW_GRID else VIEW_LIST
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_FOLDER -> FolderHolder(inflater.inflate(R.layout.item_folder_grid, parent, false))
            VIEW_GRID -> BookHolder(inflater.inflate(R.layout.item_book_grid, parent, false))
            else -> BookHolder(inflater.inflate(R.layout.item_book, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is ShelfItem.Book -> (holder as BookHolder).bind(item.book)
            is ShelfItem.Folder -> (holder as FolderHolder).bind(item)
        }
    }

    // ---------------------------------------------------------------- 文件夹卡片

    inner class FolderHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val minis = arrayOf(
            view.findViewById<TextView>(R.id.mini_1),
            view.findViewById<TextView>(R.id.mini_2),
            view.findViewById<TextView>(R.id.mini_3),
            view.findViewById<TextView>(R.id.mini_4)
        )
        private val name: TextView = view.findViewById(R.id.folder_name)

        fun bind(folder: ShelfItem.Folder) {
            name.text = folder.name
            minis.forEachIndexed { index, mini ->
                val book = folder.books.getOrNull(index)
                if (book == null) {
                    mini.text = ""
                    mini.setBackgroundColor(0x33FFFFFF)
                } else {
                    mini.text = book.title.firstOrNull()?.toString() ?: "书"
                    mini.background = coverDrawable(book.title, itemView.resources.displayMetrics.density)
                }
            }
            itemView.setOnClickListener { onFolderClick(folder.name) }
            itemView.setOnLongClickListener { true }
        }
    }

    // ---------------------------------------------------------------- 书籍卡片

    inner class BookHolder(view: View) : RecyclerView.ViewHolder(view) {
        /** 列表模式是 TextView（首字母封面）；网格模式是容器（内含书名/作者）。 */
        private val cover: View = view.findViewById(R.id.cover)
        private val coverText: TextView? = cover as? TextView
        private val coverTitle: TextView? = view.findViewById(R.id.cover_title)
        private val coverAuthor: TextView? = view.findViewById(R.id.cover_author)
        private val title: TextView? = view.findViewById(R.id.title)
        private val subtitle: TextView? = view.findViewById(R.id.subtitle)
        private val checkMark: TextView = view.findViewById(R.id.check_mark)
        private val progressBar: View? = view.findViewById(R.id.progress_bar)
        private var coverHeightSet = false
        private var coverWidthPx = 0
        private var coverHeightPx = 0

        fun bind(book: BookEntity) {
            val percent = progressPercent[book.id]

            if (gridMode) {
                applyGridCoverRatio()
                cover.background = coverDrawable(book.title, itemView.resources.displayMetrics.density)
                coverTitle?.text = book.title
                coverTitle?.maxLines = coverMaxLines()
                coverAuthor?.text = book.author.orEmpty()
                coverAuthor?.visibility = if (book.author.isNullOrBlank()) View.GONE else View.VISIBLE
                title?.visibility = View.GONE
                subtitle?.visibility = View.GONE
                bindProgressBar(percent)
            } else {
                cover.background = coverDrawable(book.title, itemView.resources.displayMetrics.density)
                coverText?.text = book.title.firstOrNull()?.toString() ?: "书"
                coverTitle?.text = null
                coverAuthor?.visibility = View.GONE
                title?.visibility = View.VISIBLE
                subtitle?.visibility = View.VISIBLE
                title?.text = book.title
                progressBar?.visibility = View.GONE

                val parts = ArrayList<String>()
                book.groupName?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
                if (percent != null) parts.add("读到 ${percent / 100}%")
                book.author?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
                if (book.wordCount > 0) parts.add("${book.wordCount} 字")
                subtitle?.text = parts.joinToString(" · ").ifEmpty {
                    if (book.lastReadAt != null) "已开始阅读" else "未开始阅读"
                }
            }

            val isSelected = selected.contains(book.id)
            checkMark.visibility = if (selectionMode) View.VISIBLE else View.INVISIBLE
            checkMark.text = if (isSelected) "✓" else ""
            checkMark.alpha = if (isSelected) 1f else 0.28f
            itemView.setBackgroundColor(if (isSelected) 0x143E5C50 else 0x00000000)

            itemView.setOnClickListener {
                if (selectionMode) toggle(book.id) else onClick(book)
            }
            itemView.setOnLongClickListener {
                if (!selectionMode) {
                    setSelectionMode(true)
                    toggle(book.id)
                }
                true
            }
        }

        /** 封面书名最多三行。 */
        private fun coverMaxLines(): Int = COVER_TITLE_MAX_LINES

        /** 封面底部一条阅读进度细线。 */
        private fun bindProgressBar(percent: Int?) {
            val bar = progressBar ?: return
            if (percent == null || percent <= 0 || coverWidthPx <= 0) {
                bar.visibility = View.GONE
                return
            }
            bar.visibility = View.VISIBLE
            val width = (coverWidthPx * percent / 10000f).toInt().coerceAtLeast(2)
            val params = bar.layoutParams
            if (params.width != width) {
                params.width = width
                bar.layoutParams = params
            }
        }

        /** 网格封面按接近 3:4 的比例自适应高度。 */
        private fun applyGridCoverRatio() {
            if (coverHeightSet) return
            val metrics = itemView.resources.displayMetrics
            val cellWidth = metrics.widthPixels / gridSpans.coerceAtLeast(1)
            val horizontalPadding = (15 * metrics.density).toInt() * 2
            val coverWidth = (cellWidth - horizontalPadding).coerceAtLeast(1)
            coverWidthPx = coverWidth
            val targetHeight = (coverWidth / COVER_ASPECT).toInt()
            coverHeightPx = targetHeight
            val params = cover.layoutParams
            if (params.height != targetHeight) {
                params.height = targetHeight
                cover.layoutParams = params
            }
            coverHeightSet = true
        }
    }

    // ---------------------------------------------------------------- 绘制工具

    /** 渐变 + 圆角的文字封面（TXT 没有内嵌封面，用书名派生配色）。 */
    private fun coverDrawable(title: String, density: Float): android.graphics.drawable.GradientDrawable {
        val base = placeholderColor(title)
        val light = blend(base, android.graphics.Color.WHITE, 0.16f)
        val dark = blend(base, android.graphics.Color.BLACK, 0.28f)
        return android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(light, base, dark)
        ).apply {
            cornerRadius = 6f * density
        }
    }

    private fun blend(from: Int, to: Int, ratio: Float): Int {
        val r = (android.graphics.Color.red(from) * (1 - ratio) + android.graphics.Color.red(to) * ratio).toInt()
        val g = (android.graphics.Color.green(from) * (1 - ratio) + android.graphics.Color.green(to) * ratio).toInt()
        val b = (android.graphics.Color.blue(from) * (1 - ratio) + android.graphics.Color.blue(to) * ratio).toInt()
        return android.graphics.Color.rgb(r, g, b)
    }

    private fun placeholderColor(title: String): Int {
        val palette = intArrayOf(
            0xFF3E5C50.toInt(), 0xFF8C6A4A.toInt(), 0xFF5E6B8A.toInt(),
            0xFF6E5A8A.toInt(), 0xFF7A5F5A.toInt(), 0xFF4E6E5E.toInt()
        )
        var hash = 0
        for (c in title) hash = hash * 31 + c.code
        return palette[Math.floorMod(hash, palette.size)]
    }

    @Suppress("unused")
    private fun ellipsizeMiddle(text: String, max: Int): String =
        if (text.length <= max) text else TextUtils.ellipsize(text, null, max.toFloat(), TextUtils.TruncateAt.MIDDLE).toString()

    private companion object {
        const val VIEW_LIST = 0
        const val VIEW_GRID = 1
        const val VIEW_FOLDER = 2

        /** 封面书名最多显示三行。 */
        const val COVER_TITLE_MAX_LINES = 3

        /** 封面宽高比（宽 / 高）。 */
        const val COVER_ASPECT = 0.72f
    }
}
