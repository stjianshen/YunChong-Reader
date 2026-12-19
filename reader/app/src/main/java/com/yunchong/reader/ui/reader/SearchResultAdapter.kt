package com.yunchong.reader.ui.reader

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.yunchong.reader.R
import com.yunchong.reader.core.chapter.Chapter

/**
 * 搜索结果列表：每条显示「上下文片段（关键字高亮）+ 章节名 · 百分比」。
 */
class SearchResultAdapter(
    private val fullText: String,
    private val terms: List<String>,
    private val chapters: List<Chapter>,
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<SearchResultAdapter.Holder>() {

    private val hits = ArrayList<Int>()
    var currentIndex: Int = 0
        set(value) {
            val old = field
            field = value
            if (old in hits.indices) notifyItemChanged(old)
            if (value in hits.indices) notifyItemChanged(value)
        }

    fun submit(offsets: IntArray) {
        hits.clear()
        offsets.forEach { hits.add(it) }
        currentIndex = 0
        notifyDataSetChanged()
    }

    val size: Int get() = hits.size

    fun offsetAt(index: Int): Int? = hits.getOrNull(index)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_search_result, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = hits.size

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(position)

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val snippet: TextView = view.findViewById(R.id.snippet)
        private val meta: TextView = view.findViewById(R.id.meta)

        fun bind(position: Int) {
            val offset = hits[position]
            snippet.text = SnippetBuilder.build(fullText, offset, terms)

            val chapter = chapters.lastOrNull { it.start <= offset }
            val percent = if (fullText.isEmpty()) 0f else offset * 100f / fullText.length
            meta.text = buildString {
                append(chapter?.title ?: "正文")
                append(" · ")
                append(String.format(java.util.Locale.ROOT, "%.1f%%", percent))
            }

            itemView.setBackgroundColor(
                if (position == currentIndex) 0x143E5C50 else 0x00000000
            )
            itemView.setOnClickListener { onClick(position) }
        }
    }
}
