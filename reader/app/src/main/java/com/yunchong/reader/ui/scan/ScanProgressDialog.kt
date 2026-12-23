package com.yunchong.reader.ui.scan

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.yunchong.reader.R
import com.yunchong.reader.data.ScanProgress
import com.yunchong.reader.data.ScanResult
import com.yunchong.reader.data.ScanStage
import kotlin.math.min

/**
 * 扫描 / 导入进度弹窗（全应用共用）：
 * - 枚举阶段：不确定进度条 + 「正在查看：文件夹」+ 已检查文件夹数 / 已发现 TXT 数；
 * - 处理阶段：确定进度条 + 「正在导入 3 / 20」+「《当前书名》」；
 * - 结束：结果摘要 + 「完成」；
 * - 取消：点取消后先显示「正在取消…」，由扫描协程在下一个检查点收尾。
 */
class ScanProgressDialog(
    activity: Activity,
    private val onCancel: () -> Unit = {}
) {
    private val view: View =
        LayoutInflater.from(activity).inflate(R.layout.dialog_scan_progress, null)
    private val dirText: TextView = view.findViewById(R.id.scan_dir)
    private val titleText: TextView = view.findViewById(R.id.scan_title)
    private val bar: ProgressBar = view.findViewById(R.id.scan_bar)
    private val headline: TextView = view.findViewById(R.id.scan_headline)
    private val current: TextView = view.findViewById(R.id.scan_current)
    private val detail: TextView = view.findViewById(R.id.scan_detail)
    private val namesScroll: ScrollView = view.findViewById(R.id.scan_names_scroll)
    private val namesText: TextView = view.findViewById(R.id.scan_names)
    private val action: TextView = view.findViewById(R.id.scan_action)
    private val density = activity.resources.displayMetrics.density

    private val main = Handler(Looper.getMainLooper())
    private val dialog: AlertDialog = AlertDialog.Builder(activity)
        .setView(view)
        .setCancelable(false)
        .create()

    private var finished = false
    private var cancelling = false

    init {
        dialog.setCanceledOnTouchOutside(false)
        action.setOnClickListener {
            if (finished) {
                dialog.dismiss()
                return@setOnClickListener
            }
            if (cancelling) return@setOnClickListener
            cancelling = true
            action.isEnabled = false
            action.text = "正在取消…"
            headline.text = "正在取消…"
            onCancel()
        }
    }

    val isShowing: Boolean get() = dialog.isShowing

    fun show() {
        runOnMain {
            if (!finished && !dialog.isShowing) {
                try {
                    dialog.show()
                } catch (_: Throwable) {
                    // Activity 已经不在前台：忽略，协程生命周期也会被取消
                }
            }
        }
    }

    fun dismiss() {
        runOnMain {
            if (dialog.isShowing) dialog.dismiss()
        }
    }

    /** 扫描过程中的进度更新（可以从 IO 线程调用）。 */
    fun update(p: ScanProgress) = runOnMain {
        if (finished || !dialog.isShowing) return@runOnMain
        if (p.dirName.isNotEmpty()) dirText.text = "「${p.dirName}」"
        namesScroll.visibility = View.GONE
        when (p.stage) {
            ScanStage.ENUMERATING -> {
                setIndeterminate(true)
                titleText.text = "正在扫描文件夹"
                headline.text = "正在查看文件夹"
                current.visibility = View.VISIBLE
                current.text = p.currentName?.let { "正在查看：$it" } ?: "正在查看文件夹…"
                detail.text = buildString {
                    append("已检查 ${p.foldersScanned} 个文件夹 · 发现 ${p.found} 本 TXT")
                    if (p.failedFolders > 0) append(" · ${p.failedFolders} 个无法读取")
                }
            }
            ScanStage.COMPARING -> {
                setIndeterminate(true)
                titleText.text = "正在扫描文件夹"
                headline.text = "正在比对上次的扫描记录…"
                current.visibility = View.VISIBLE
                current.text = "已发现 ${p.found} 本 TXT"
                detail.text = if (p.failedFolders > 0) {
                    "${p.failedFolders} 个文件夹无法读取，已跳过；其余正在比对"
                } else {
                    "只处理新增或源文件有变化的书"
                }
            }
            ScanStage.IMPORTING -> {
                setIndeterminate(false)
                val total = p.total.coerceAtLeast(1)
                bar.max = 1000
                bar.progress = (min(p.done, total).toLong() * 1000L / total).toInt()
                val step = (p.done + 1).coerceAtMost(p.total)
                headline.text = (if (p.currentIsUpdate) "正在更新 " else "正在导入 ") + "$step / ${p.total}"
                current.visibility = View.VISIBLE
                current.text = p.currentName?.let { "《$it》" } ?: "…"
                detail.text = importDetail(p)
            }
        }
        if (cancelling) {
            headline.text = "正在取消…"
        } else {
            action.text = "取消"
            action.isEnabled = true
        }
    }

    /** 扫描完成（或被取消）后的结果态；停留在弹窗里，等用户点「完成」。 */
    fun showResult(result: ScanResult, dirLabel: String = "") = runOnMain {
        finished = true
        cancelling = false
        if (dirLabel.isNotEmpty()) dirText.text = dirLabel
        titleText.text = when {
            result.cancelled -> "已取消扫描"
            result.failed > 0 -> "扫描完成（有失败）"
            else -> "扫描完成"
        }
        setIndeterminate(false)
        bar.max = 1000
        if (!result.cancelled) bar.progress = 1000
        headline.text = resultHeadline(result)
        current.visibility = View.GONE
        detail.text = resultDetail(result)
        showResultNames(result)
        action.text = "完成"
        action.isEnabled = true
    }

    fun showError(message: String?) = runOnMain {
        finished = true
        cancelling = false
        titleText.text = "扫描失败"
        setIndeterminate(false)
        bar.max = 1000
        bar.progress = 0
        headline.text = message?.takeIf { it.isNotBlank() } ?: "读取文件夹失败"
        current.visibility = View.GONE
        detail.text = ""
        namesScroll.visibility = View.GONE
        action.text = "完成"
        action.isEnabled = true
    }

    private fun setIndeterminate(value: Boolean) {
        if (bar.isIndeterminate != value) bar.isIndeterminate = value
    }

    private fun importDetail(p: ScanProgress): String {
        val parts = ArrayList<String>()
        if (p.added > 0) parts.add("已新增 ${p.added} 本")
        if (p.updated > 0) parts.add("已更新 ${p.updated} 本")
        if (p.unchanged > 0) parts.add("未变 ${p.unchanged} 本")
        if (p.duplicates > 0) parts.add("已在书架 ${p.duplicates} 本")
        if (p.failed > 0) parts.add("失败 ${p.failed} 本")
        if (p.failedFolders > 0) parts.add("${p.failedFolders} 个文件夹无法读取")
        return if (parts.isEmpty()) "本次需要处理 ${p.total} 本，未变化的不会重读" else parts.joinToString(" · ")
    }

    private fun resultHeadline(r: ScanResult): String {
        val parts = ArrayList<String>()
        if (r.added > 0) parts.add("新增 ${r.added} 本")
        if (r.updated > 0) parts.add("更新 ${r.updated} 本")
        if (r.failed > 0) parts.add("失败 ${r.failed} 本")
        if (r.cancelled) {
            return if (parts.isEmpty()) "已取消" else "已取消 · " + parts.joinToString(" · ")
        }
        return when {
            parts.isNotEmpty() -> parts.joinToString(" · ")
            r.duplicates > 0 -> "没有新书（已在书架 ${r.duplicates} 本）"
            r.unchanged > 0 -> "已是最新"
            r.found == 0 -> "没有找到 TXT 文件"
            else -> "没有需要处理的书籍"
        }
    }

    private fun resultDetail(r: ScanResult): String {
        val parts = ArrayList<String>()
        if (r.duplicates > 0) parts.add("已在书架 ${r.duplicates} 本")
        if (r.missing > 0) parts.add("源目录缺失 ${r.missing} 本（已保留）")
        if (r.failedFolders > 0) parts.add("${r.failedFolders} 个文件夹无法读取")
        // 有实际新增 / 更新时只报这次处理了什么，不再把「发现 2631 本 · 未变 2628 本」摆出来，
        // 避免看起来像每次都全量重扫（未变化的书本来就只是跳过了）。
        if (parts.isEmpty() && r.added == 0 && r.updated == 0) {
            parts.add("发现 ${r.found} 本")
            if (r.unchanged > 0) parts.add("未变 ${r.unchanged} 本")
        }
        return parts.joinToString(" · ")
    }

    /** 结果弹窗里列出本次实际新增 / 更新的书名，最多展示 120 本，其余折叠成数量。 */
    private fun showResultNames(r: ScanResult) {
        if (r.addedTitles.isEmpty() && r.updatedTitles.isEmpty()) {
            namesScroll.visibility = View.GONE
            return
        }
        val limit = 120
        val sb = StringBuilder()
        if (r.addedTitles.isNotEmpty()) {
            sb.append("新增名单（共 ${r.addedTitles.size} 本）\n")
            val shown = r.addedTitles.take(limit)
            shown.forEach { sb.append("· ").append(it).append('\n') }
            if (r.addedTitles.size > shown.size) {
                sb.append("…以及另外 ${r.addedTitles.size - shown.size} 本\n")
            }
        }
        if (r.updatedTitles.isNotEmpty()) {
            sb.append("已更新（共 ${r.updatedTitles.size} 本）\n")
            val shown = r.updatedTitles.take(limit)
            shown.forEach { sb.append("· ").append(it).append('\n') }
            if (r.updatedTitles.size > shown.size) {
                sb.append("…以及另外 ${r.updatedTitles.size - shown.size} 本\n")
            }
        }
        namesText.text = sb.toString().trimEnd()
        val lineCount = namesText.text.count { it == '\n' } + 1
        val visibleLines = minOf(lineCount, 9).coerceAtLeast(1)
        namesScroll.layoutParams = namesScroll.layoutParams.apply {
            height = ((visibleLines * 20 + 4) * density).toInt()
        }
        namesScroll.visibility = View.VISIBLE
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
