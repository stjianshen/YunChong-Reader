package com.yunchong.reader.ui.reader

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.checkbox.MaterialCheckBox
import com.yunchong.reader.R
import com.yunchong.reader.core.chapter.TocLineSearch

/** AI 推断前的候选行列表：一条结果一行，整行可勾选；选择状态由调用方持有。 */
class TocLineAdapter(
    private val isSelected: (String) -> Boolean,
    private val onToggle: (String) -> Unit
) : RecyclerView.Adapter<TocLineAdapter.Holder>() {

    private var items: List<TocLineSearch.Hit> = emptyList()

    fun submit(newItems: List<TocLineSearch.Hit>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun refresh() = notifyDataSetChanged()

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_toc_candidate, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val hit = items[position]
        holder.check.text = if (hit.occurrences > 1) {
            "${hit.line}  ×${hit.occurrences}"
        } else {
            hit.line
        }
        holder.check.isChecked = isSelected(hit.line)
        holder.check.setOnClickListener { onToggle(hit.line) }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val check: MaterialCheckBox = view.findViewById(R.id.ai_line_check)
    }
}
