package com.yunchong.reader.ui.source

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.yunchong.reader.R
import com.yunchong.reader.data.BookImporter
import com.yunchong.reader.data.ImportPreview
import com.yunchong.reader.data.db.ReaderDatabase
import com.yunchong.reader.data.db.SourceDirEntity
import com.yunchong.reader.ui.scan.ScanController
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 源目录管理：列出授权过的文件夹，可重新扫描（增量导入）或移除。
 */
class SourceActivity : AppCompatActivity() {

    private lateinit var db: ReaderDatabase
    private lateinit var importer: BookImporter
    private lateinit var scanController: ScanController
    private lateinit var adapter: SourceAdapter

    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) addDir(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_source)

        db = ReaderDatabase.get(this)
        importer = BookImporter(this, db)
        scanController = ScanController(this, importer)
        adapter = SourceAdapter(
            onRescan = { dir -> rescan(dir) },
            onRemove = { dir -> confirmRemove(dir) },
            onToggleKeep = { dir, keep ->
                lifecycleScope.launch {
                    db.sourceDirDao().updateKeepStructure(dir.id, keep)
                    toast(if (keep) "重新扫描时将保留文件夹层级" else "重新扫描时不再保留层级")
                }
            }
        )

        val recycler = findViewById<RecyclerView>(R.id.recycler)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        val empty = findViewById<TextView>(R.id.empty_hint)
        val fab = findViewById<FloatingActionButton>(R.id.fab)
        fab.setOnClickListener { pickTree.launch(null) }
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        lifecycleScope.launch {
            db.sourceDirDao().observeAll().collect { dirs ->
                adapter.submit(dirs)
                empty.visibility = if (dirs.isEmpty()) View.VISIBLE else View.GONE
                fab.visibility = View.VISIBLE
            }
        }
        // 打开源目录页时自动检查一次有没有新书 / 源文件变化；有才询问是否增量添加
        scanController.checkUpdatesOnOpen()
    }

    private fun addDir(uri: Uri) {
        lifecycleScope.launch {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // 某些文件管理器只给读权限：退回仅读的持久授权，本次扫描仍可用
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                    // 连读权限也不给（少数文件管理器）：本次扫描仍可用
                }
            }
            val name = android.provider.DocumentsContract.getTreeDocumentId(uri)
                .substringAfterLast(':')
                .ifEmpty { "源目录" }
            val existing = importer.findSourceDir(uri)
            if (existing != null) {
                scanController.syncDirs(listOf(existing.id))
                return@launch
            }
            scanController.preview(uri, name) { preview ->
                if (preview.cancelled) return@preview
                if (preview.total == 0) {
                    toast(
                        if (preview.failedFolders > 0) "无法读取「$name」中的 ${preview.failedFolders} 个文件夹"
                        else "「$name」里没有找到 TXT 文件"
                    )
                    return@preview
                }
                if (preview.newItems.isEmpty()) {
                    toast("「$name」共 ${preview.total} 本，都已在书架")
                    return@preview
                }
                showImportPreview(uri, name, preview)
            }
        }
    }

    /** 导入预览：显示数量与书名，并可选「保留文件夹层级」。 */
    private fun showImportPreview(uri: Uri, dirName: String, preview: ImportPreview) {
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val summary = buildString {
            append("发现 ${preview.total} 本，其中新增 ${preview.newItems.size} 本")
            if (preview.existingCount > 0) append("，已在书架 ${preview.existingCount} 本")
            if (preview.failedFolders > 0) append("，${preview.failedFolders} 个文件夹无法读取")
        }
        box.addView(android.widget.TextView(this).apply {
            text = summary
            setTextColor(0xFF6B6B6B.toInt())
            textSize = 12f
        })
        val shown = preview.newItems.take(8)
        shown.forEach { item ->
            box.addView(android.widget.TextView(this).apply {
                text = "· ${item.name}"
                setTextColor(0xFF2B2B2B.toInt())
                textSize = 13f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setPadding(0, (6 * resources.displayMetrics.density).toInt(), 0, 0)
            })
        }
        if (preview.newItems.size > shown.size) {
            box.addView(android.widget.TextView(this).apply {
                text = "…以及另外 ${preview.newItems.size - shown.size} 本"
                setTextColor(0xFF8A8A8A.toInt())
                textSize = 12f
                setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
            })
        }
        val keep = com.google.android.material.checkbox.MaterialCheckBox(this).apply {
            text = "保留文件夹层级（按子文件夹分组）"
            textSize = 12f
            isChecked = getSharedPreferences("shelf", MODE_PRIVATE).getBoolean("keep_structure", false)
            setPadding(0, (10 * resources.displayMetrics.density).toInt(), 0, 0)
        }
        box.addView(keep)

        AlertDialog.Builder(this)
            .setTitle("导入「$dirName」")
            .setView(box)
            .setPositiveButton("导入 ${preview.newItems.size} 本") { _, _ ->
                val keepStructure = keep.isChecked
                getSharedPreferences("shelf", MODE_PRIVATE).edit()
                    .putBoolean("keep_structure", keepStructure).apply()
                lifecycleScope.launch {
                    val dirId = importer.registerSourceDir(uri, dirName)
                    scanController.importItems(dirId, preview.newItems, keepStructure, dirName)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun rescan(dir: SourceDirEntity) {
        scanController.syncDirs(listOf(dir.id))
    }

    private fun confirmRemove(dir: SourceDirEntity) {
        val options = arrayOf("仅移除源目录（保留书籍和文件）", "删除文件夹及其中的文件")
        AlertDialog.Builder(this)
            .setTitle(dir.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> lifecycleScope.launch {
                        importer.detachSourceDir(dir.id)
                        toast("已移除源目录，书籍仍留在书架")
                    }
                    1 -> confirmDeleteFolder(dir)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmDeleteFolder(dir: SourceDirEntity) {
        AlertDialog.Builder(this)
            .setTitle("删除文件夹？")
            .setMessage("将删除该文件夹及其中的文件（外部存储上的文件会被真正删除），同时移除书架中来自该目录的 ${dir.bookCount} 本书。此操作不可撤销。")
            .setPositiveButton("删除") { _, _ ->
                lifecycleScope.launch {
                    val ok = importer.deleteSourceTree(dir.id)
                    toast(if (ok) "已删除文件夹及其中的文件" else "文件删除失败，已从书架移除")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------- 适配器

    private class SourceAdapter(
        private val onRescan: (SourceDirEntity) -> Unit,
        private val onRemove: (SourceDirEntity) -> Unit,
        private val onToggleKeep: (SourceDirEntity, Boolean) -> Unit
    ) : RecyclerView.Adapter<SourceAdapter.Holder>() {

        private val items = ArrayList<SourceDirEntity>()
        private val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

        fun submit(dirs: List<SourceDirEntity>) {
            items.clear()
            items.addAll(dirs)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_source_dir, parent, false)
            return Holder(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            private val name: TextView = view.findViewById(R.id.name)
            private val subtitle: TextView = view.findViewById(R.id.subtitle)
            private val rescan: TextView = view.findViewById(R.id.btn_rescan)
            private val keepStructure: TextView = view.findViewById(R.id.btn_keep_structure)

            fun bind(dir: SourceDirEntity) {
                name.text = dir.name
                val last = dir.lastScanAt?.let { "上次扫描 ${formatter.format(Date(it))}" } ?: "尚未扫描"
                subtitle.text = "${dir.bookCount} 本 · $last"
                rescan.setOnClickListener { onRescan(dir) }
                keepStructure.text = if (dir.keepStructure) "保留层级：开" else "保留层级：关"
                keepStructure.setTextColor(
                    if (dir.keepStructure) 0xFF3E5C50.toInt() else 0xFF9A9A9A.toInt()
                )
                keepStructure.setOnClickListener { onToggleKeep(dir, !dir.keepStructure) }
                itemView.setOnLongClickListener {
                    onRemove(dir)
                    true
                }
            }
        }
    }
}
