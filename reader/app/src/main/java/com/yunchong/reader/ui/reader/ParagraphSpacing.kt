package com.yunchong.reader.ui.reader

import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LineHeightSpan

/**
 * 段间距：StaticLayout 没有「段落间距」参数，这里在**段落末尾的换行符**上挂一个
 * [LineHeightSpan]，把该行行高撑高 [extraPx]，等效于段后留白。
 *
 * 分页与渲染必须调用同一个函数，否则页高会不一致（分页错的典型表现）。
 */
object ParagraphSpacing {

    fun wrap(text: CharSequence, extraPx: Int): CharSequence {
        if (extraPx <= 0 || text.isEmpty()) return text
        val spannable = SpannableString(text)
        var applied = 0
        for (i in text.indices) {
            if (text[i] != '\n') continue
            // 只处理「段落结束」的换行：后面不是空行
            val nextIsNewline = i + 1 < text.length && text[i + 1] == '\n'
            if (nextIsNewline) continue
            spannable.setSpan(
                ExtraBottomSpan(extraPx),
                i,
                i + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            applied++
            if (applied >= 2000) break
        }
        return if (applied == 0) text else spannable
    }

    private class ExtraBottomSpan(private val extraPx: Int) : LineHeightSpan {
        override fun chooseHeight(
            text: CharSequence,
            start: Int,
            end: Int,
            spanstartv: Int,
            v: Int,
            fm: Paint.FontMetricsInt
        ) {
            fm.bottom += extraPx
            fm.descent += extraPx
        }
    }
}
