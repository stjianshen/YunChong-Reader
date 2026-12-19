package com.yunchong.reader.ui.reader

import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan

/** 搜索结果上下文片段：截取命中处两侧文本，并把所有关键字高亮。 */
object SnippetBuilder {

    private const val HIGHLIGHT_COLOR = 0x80F2C94C.toInt()

    fun build(text: String, hitStart: Int, terms: List<String>, context: Int = 18): CharSequence {
        if (text.isEmpty()) return ""

        val from = (hitStart - context).coerceAtLeast(0)
        val to = (hitStart + context * 2).coerceAtMost(text.length)
        if (from >= to) return ""

        // 换行替换为空格，长度不变，偏移可直接复用
        val snippet = text.substring(from, to).replace('\n', ' ')
        val spannable = SpannableString(snippet)

        for (term in terms) {
            if (term.isEmpty()) continue
            var index = snippet.indexOf(term, ignoreCase = true)
            while (index >= 0) {
                spannable.setSpan(
                    BackgroundColorSpan(HIGHLIGHT_COLOR),
                    index,
                    (index + term.length).coerceAtMost(snippet.length),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                index = snippet.indexOf(term, index + term.length, ignoreCase = true)
            }
        }
        return spannable
    }
}
