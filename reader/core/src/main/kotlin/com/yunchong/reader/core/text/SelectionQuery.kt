package com.yunchong.reader.core.text

/**
 * 把「长按选中的文本」整理成全文搜索输入框里能用的查询。
 *
 * 搜索框按空白分词：选区里的换行、制表符、全角空格和连续空白都压成一个普通空格，
 * 否则一个跨行的句子会被拆成距离很远的多个词。选区过长时截到 [MAX_LENGTH] 字
 * （邻近窗口最大也是 200），优先在句末标点或空格处截断。
 */
object SelectionQuery {
    const val MAX_LENGTH = 200
    private const val SENTENCE_END = "。！？!?；;…"

    fun normalize(raw: CharSequence): String {
        val collapsed = collapse(raw)
        if (collapsed.length <= MAX_LENGTH) return collapsed

        val head = collapsed.substring(0, MAX_LENGTH)
        val sentenceEnd = head.indexOfLast { it in SENTENCE_END }
        if (sentenceEnd >= MAX_LENGTH / 3) {
            return head.substring(0, sentenceEnd + 1).trimEnd()
        }
        val space = head.lastIndexOf(' ')
        if (space >= MAX_LENGTH / 2) {
            return head.substring(0, space).trimEnd()
        }
        return head.trimEnd()
    }

    /** 折叠空白，但保留原文，供复制 / 分享使用。 */
    private fun collapse(raw: CharSequence): String {
        val out = StringBuilder(raw.length)
        var pendingSpace = false
        for (ch in raw) {
            if (ch.isWhitespace() || Character.isSpaceChar(ch)) {
                if (out.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    out.append(' ')
                    pendingSpace = false
                }
                out.append(ch)
            }
        }
        return out.toString()
    }
}
