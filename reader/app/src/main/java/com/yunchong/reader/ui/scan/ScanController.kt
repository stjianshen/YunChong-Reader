package com.yunchong.reader.ui.scan

import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.yunchong.reader.data.BookImporter
import com.yunchong.reader.data.DocPreview
import com.yunchong.reader.data.ImportPreview
import com.yunchong.reader.data.ScanResult
import com.yunchong.reader.data.SourceUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 把「扫描 + 进度弹窗 + 取消 + 结果」这一套接到 Activity 上。
 * 书架页与源目录页共用：两处都只负责界面，扫描逻辑和弹窗状态在这里统一处理。
 */
class ScanController(
    private val activity: AppCompatActivity,
    private val importer: BookImporter
) {
    private var scanJob: Job? = null
    private var checkJob: Job? = null
    private var dialog: ScanProgressDialog? = null
    private var updatePrompt: AlertDialog? = null
    private var autoChecked = false

    val busy: Boolean get() = scanJob?.isActive == true

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                updatePrompt?.dismiss()
                updatePrompt = null
                dialog?.dismiss()
                dialog = null
            }
        })
    }

    /**
     * 首次添加文件夹前只读预览：显示枚举进度，取消后不回调 [onReady]。
     * 返回的 [ImportPreview] 由调用方展示确认面板，确认后再调用 [importItems]。
     */
    fun preview(treeUri: Uri, dirName: String, onReady: (ImportPreview) -> Unit) {
        if (!prepareForScan()) return
        val token = AtomicBoolean(false)
        val d = newDialog(token)
        scanJob = activity.lifecycleScope.launch {
            try {
                val preview = importer.preview(treeUri, dirName, { token.get() }) { d.update(it) }
                d.dismiss()
                if (dialog === d) dialog = null
                if (preview.cancelled) {
                    toast("已取消扫描")
                } else {
                    onReady(preview)
                }
            } catch (e: CancellationException) {
                d.dismiss()
                if (dialog === d) dialog = null
                throw e
            } catch (t: Throwable) {
                d.showError(t.message)
            } finally {
                scanJob = null
            }
        }
    }

    /** 用户确认预览后导入新增书籍（逐本显示进度）。 */
    fun importItems(
        dirId: Long,
        items: List<DocPreview>,
        keepStructure: Boolean,
        dirName: String
    ) {
        if (!prepareForScan()) return
        val token = AtomicBoolean(false)
        val d = newDialog(token)
        scanJob = activity.lifecycleScope.launch {
            try {
                val result = importer.importDocuments(
                    dirId, items, keepStructure, dirName,
                    { token.get() }
                ) { d.update(it) }
                d.showResult(result, "「$dirName」")
            } catch (e: CancellationException) {
                d.dismiss()
                if (dialog === d) dialog = null
                throw e
            } catch (t: Throwable) {
                d.showError(t.message)
            } finally {
                scanJob = null
            }
        }
    }

    /**
     * 对已登记的源目录做增量同步（手动「重新扫描」或用户点了「立即增量添加」）。
     * 多个目录共用一个进度弹窗；每个目录的进度里带着当前文件夹 / 当前书名。
     */
    fun syncDirs(dirIds: List<Long>) {
        if (dirIds.isEmpty()) return
        if (!prepareForScan()) return
        val token = AtomicBoolean(false)
        val d = newDialog(token)
        scanJob = activity.lifecycleScope.launch {
            try {
                var total = ScanResult()
                for (id in dirIds) {
                    if (token.get()) {
                        total = total.copy(cancelled = true)
                        break
                    }
                    val one = importer.syncSourceDir(id, { token.get() }) { d.update(it) }
                    total += one
                    if (one.cancelled) break
                }
                val label = if (dirIds.size > 1) "共 ${dirIds.size} 个源目录" else ""
                d.showResult(total, label)
            } catch (e: CancellationException) {
                d.dismiss()
                if (dialog === d) dialog = null
                throw e
            } catch (t: Throwable) {
                d.showError(t.message)
            } finally {
                scanJob = null
            }
        }
    }

    /**
     * 打开页面时自动做一次「只读体检」：只枚举源目录元数据并比对指纹，不复制不写库。
     * 有新书 / 有变化才弹确认，用户点「立即增量添加」再走 [syncDirs]。
     */
    fun checkUpdatesOnOpen() {
        if (autoChecked) return
        autoChecked = true
        if (scanJob?.isActive == true) return
        checkJob = activity.lifecycleScope.launch {
            try {
                val updates = importer.checkUpdates()
                if (updates.isEmpty() || scanJob?.isActive == true) return@launch
                if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                val pending = updates.filter { it.pending > 0 }
                val unreadable = updates.filter { it.failedFolders > 0 }
                if (pending.isNotEmpty()) {
                    showUpdatePrompt(pending, unreadable)
                } else if (unreadable.isNotEmpty()) {
                    toast("有 ${unreadable.sumOf { it.failedFolders }} 个源文件夹无法读取，授权可能已失效")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // 自动体检失败不打扰用户；手动「重新扫描」时再明确报错
            } finally {
                checkJob = null
            }
        }
    }

    private fun showUpdatePrompt(pending: List<SourceUpdate>, unreadable: List<SourceUpdate>) {
        val box = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
        }
        for (u in pending) {
            val parts = ArrayList<String>()
            if (u.newCount > 0) parts.add("新增 ${u.newCount} 本")
            if (u.changedCount > 0) parts.add("更新 ${u.changedCount} 本")
            box.addView(promptLabel("「${u.dirName}」" + parts.joinToString(" · "), 14f, 0xFF2B2B2B.toInt(), true).apply {
                setPadding(0, dp(8), 0, 0)
            })
            if (u.newTitles.isNotEmpty()) {
                box.addView(promptLabel("新增名单（共 ${u.newCount} 本）", 12f, 0xFF6B6B6B.toInt()).apply {
                    setPadding(0, dp(8), 0, 0)
                })
                box.addView(promptNames(u.newTitles))
            }
            if (u.changedTitles.isNotEmpty()) {
                box.addView(promptLabel("源文件有变化、将刷新内容（共 ${u.changedCount} 本）", 12f, 0xFF6B6B6B.toInt()).apply {
                    setPadding(0, dp(8), 0, 0)
                })
                box.addView(promptNames(u.changedTitles))
            }
            if (u.failedFolders > 0) {
                box.addView(promptLabel("另有 ${u.failedFolders} 个文件夹无法读取", 12f, 0xFFB04A3A.toInt()).apply {
                    setPadding(0, dp(6), 0, 0)
                })
            }
        }
        for (u in unreadable) {
            if (u.pending == 0) {
                box.addView(promptLabel("「${u.dirName}」${u.failedFolders} 个文件夹无法读取", 12f, 0xFFB04A3A.toInt()).apply {
                    setPadding(0, dp(8), 0, 0)
                })
            }
        }
        box.addView(promptLabel("只处理新增和源文件有变化的书，未变化的不会重读。", 12f, 0xFF8A8A8A.toInt()).apply {
            setPadding(0, dp(12), 0, 0)
        })
        val scroll = android.widget.ScrollView(activity).apply { addView(box) }
        updatePrompt = AlertDialog.Builder(activity)
            .setTitle("发现源目录更新")
            .setView(scroll)
            .setPositiveButton("立即增量添加") { _, _ -> syncDirs(pending.map { it.dirId }) }
            .setNegativeButton("稍后", null)
            .setOnDismissListener { updatePrompt = null }
            .show()
    }

    private fun promptLabel(text: String, sizeSp: Float, color: Int, bold: Boolean = false) =
        android.widget.TextView(activity).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    /**
     * 更新名单：默认列前 20 本，其余用「…以及另外 N 本」收起，避免 1800 本时把弹窗撑爆；
     * 名单放在固定高度的 ScrollView 里，可以上下滑动看。
     */
    private fun promptNames(titles: List<String>): android.view.View {
        val limit = 20
        val shown = titles.take(limit)
        val text = buildString {
            for (title in shown) append("· ").append(title).append('\n')
            if (titles.size > shown.size) append("…以及另外 ${titles.size - shown.size} 本")
            if (isEmpty()) append("（无书名）")
        }
        val view = promptLabel(text.trimEnd(), 12f, 0xFF3E3E3E.toInt())
        val lines = minOf(shown.size, 8) + if (titles.size > shown.size) 1 else 0
        val scroll = android.widget.ScrollView(activity).apply {
            addView(view)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                dp(20) * lines.coerceAtLeast(1) + dp(2)
            )
        }
        return scroll
    }

    /** 开始新的扫描前：取消后台体检、收起旧弹窗；已有扫描在跑时拒绝并提示。 */
    private fun prepareForScan(): Boolean {
        if (scanJob?.isActive == true) {
            toast("正在扫描中，请稍候…")
            return false
        }
        if (activity.isFinishing || activity.isDestroyed) return false
        checkJob?.cancel()
        checkJob = null
        updatePrompt?.dismiss()
        updatePrompt = null
        dialog?.dismiss()
        dialog = null
        return true
    }

    private fun newDialog(token: AtomicBoolean): ScanProgressDialog {
        val d = ScanProgressDialog(activity) { token.set(true) }
        dialog = d
        d.show()
        return d
    }

    private fun toast(message: String) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()
}
