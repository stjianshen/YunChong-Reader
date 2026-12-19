package com.yunchong.reader.ui.reader

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.yunchong.reader.R
import com.yunchong.reader.core.chapter.Chapter

/** 目录列表：当前章高亮。 */
class TocAdapter(
    private val chapters: List<Chapter>,
    private val currentIndex: Int,
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<TocAdapter.Holder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_toc, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = chapters.size

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(position)

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val label: TextView = view.findViewById(R.id.toc_title)

        fun bind(position: Int) {
            val chapter = chapters[position]
            label.text = chapter.title
            val isCurrent = position == currentIndex
            label.setTextColor(if (isCurrent) 0xFF3E5C50.toInt() else 0xFF1A1A1A.toInt())
            label.setTypeface(null, if (isCurrent) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            itemView.setBackgroundColor(if (isCurrent) 0x143E5C50 else Color.TRANSPARENT)
            itemView.setOnClickListener { onClick(position) }
        }
    }
}
