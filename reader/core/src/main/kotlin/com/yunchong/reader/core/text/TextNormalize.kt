package com.yunchong.reader.core.text

/**
 * 显示前的文本规整。
 *
 * 段间距由排版参数控制，所以正文里用来「撑开段落」的空行要统一压缩成单个换行，
 * 否则段间距调到 0 时仍会保留一整行空白，看起来偏大。
 */
object TextNormalize {

    /** 把连续 2 个及以上的换行压成 1 个（保留段落分隔，去掉空行）。 */
    fun collapseParagraphGaps(text: String): String {
        if (text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var newlineRun = 0
        for (c in text) {
            when {
                c == '\r' -> continue          // 统一成 \n
                c == '\n' -> {
                    newlineRun++
                    if (newlineRun > 1) continue
                }
                else -> newlineRun = 0
            }
            out.append(c)
        }
        // 去掉行首空行（扉页判定不受影响）
        var start = 0
        while (start < out.length && (out[start] == '\n' || out[start] == '\r')) start++
        return if (start > 0) out.substring(start) else out.toString()
    }
}
