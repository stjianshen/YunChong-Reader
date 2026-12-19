package com.yunchong.reader.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.yunchong.reader.core.encoding.EncodingDetector
import com.yunchong.reader.data.db.BookEntity
import com.yunchong.reader.data.db.ReaderDatabase
import com.yunchong.reader.data.db.SourceDirEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface ImportResult {
    data class Added(val bookId: Long, val title: String) : ImportResult
    data class Duplicate(val bookId: Long, val title: String) : ImportResult
    data class Failed(val reason: String) : ImportResult
}

/** 扫描到的一本书（尚未导入）。 */
data class DocPreview(
    val name: String,
    /** 目录内相对路径，用于去重与展示。 */
    val relativePath: String,
    val size: Long,
    val uri: Uri
)

/** 导入前的预览结果：总共有多少、其中哪些是新的、哪些已在书架。 */
data class ImportPreview(
    val total: Int,
    val newItems: List<DocPreview>,
    val existingCount: Int,
    /** 目录里的**全部**文件（重新扫描时用：既要导入新增，也要给已存在的书补写分组）。 */
    val allItems: List<DocPreview> = emptyList()
)

/** 一次导入的结果。 */
data class ScanSummary(val added: Int, val skipped: Int, val total: Int)

/**
 * 书籍导入：
 * - 单文件：SAF 选中的文件复制到应用私有目录
 * - 目录：**先预览**（只读扫描、不落库），用户确认后再增量导入，按相对路径 + 标题/大小去重
 */
class BookImporter(private val context: Context, private val db: ReaderDatabase) {

    // ---------------------------------------------------------------- 单文件

    suspend fun import(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        importInternal(uri, queryDisplayName(uri) ?: "未命名.txt", null, null)
    }

    // ---------------------------------------------------------------- 目录

    /** 只读扫描 + 计算哪些是新书，**不写任何数据**。 */
    suspend fun preview(treeUri: Uri): ImportPreview = withContext(Dispatchers.IO) {
        val documents = try {
            listDocuments(treeUri)
        } catch (t: Throwable) {
            return@withContext ImportPreview(0, emptyList(), 0)
        }
        val existingKeys = db.bookDao().allKeys().toHashSet()
        val fresh = ArrayList<DocPreview>()
        val all = ArrayList<DocPreview>(documents.size)
        var existing = 0
        for (doc in documents) {
            val key = "${guessTitle(doc.name)}|${doc.size}"
            val item = DocPreview(doc.name, doc.relativePath, doc.size, doc.uri)
            all.add(item)
            if (existingKeys.contains(key)) {
                existing++
            } else {
                fresh.add(item)
            }
        }
        ImportPreview(documents.size, fresh, existing, all)
    }

    /** 登记源目录（已存在则复用）。 */
    suspend fun registerSourceDir(treeUri: Uri, name: String): Long = withContext(Dispatchers.IO) {
        val existing = db.sourceDirDao().findByUri(treeUri.toString())
        if (existing != null) {
            existing.id
        } else {
            db.sourceDirDao().insert(
                SourceDirEntity(
                    treeUri = treeUri.toString(),
                    name = name,
                    addedAt = System.currentTimeMillis()
                )
            )
        }
    }

    /** 按预览结果导入。[keepStructure] 为真时把子目录路径记成书籍分组。 */
    suspend fun importDocuments(
        sourceDirId: Long?,
        items: List<DocPreview>,
        keepStructure: Boolean = false
    ): ScanSummary = withContext(Dispatchers.IO) {
        var added = 0
        var skipped = 0
        for (doc in items) {
            val group = if (keepStructure) folderOf(doc.relativePath) else null
            val existing = if (sourceDirId != null) {
                db.bookDao().findBySourcePath(sourceDirId, doc.relativePath)
            } else {
                null
            }
            if (existing != null) {
                // 已导入的书：按当前「保留层级」设置补写/清除分组，无需重复复制文件
                if (existing.groupName != group) {
                    db.bookDao().updateGroupName(sourceDirId!!, doc.relativePath, group)
                }
                skipped++
                continue
            }
            when (importInternal(doc.uri, doc.name, sourceDirId, doc.relativePath, group)) {
                is ImportResult.Added -> added++
                else -> skipped++
            }
        }
        if (sourceDirId != null) {
            val count = db.bookDao().countBySourceDir(sourceDirId)
            db.sourceDirDao().updateScan(sourceDirId, System.currentTimeMillis(), count)
            db.sourceDirDao().updateKeepStructure(sourceDirId, keepStructure)
        }
        ScanSummary(added, skipped, items.size)
    }

    /** 「玄幻/完本/某书.txt」→「玄幻/完本」；根目录的散书返回 null。 */
    private fun folderOf(relativePath: String): String? {
        val index = relativePath.lastIndexOf('/')
        return if (index > 0) relativePath.substring(0, index) else null
    }

    /** 重新扫描一个已登记的源目录：新增照常导入，已存在的书按当前设置补写分组。 */
    suspend fun rescan(sourceDirId: Long): ScanSummary = withContext(Dispatchers.IO) {
        val dir = db.sourceDirDao().all().firstOrNull { it.id == sourceDirId }
            ?: return@withContext ScanSummary(0, 0, 0)
        val preview = preview(Uri.parse(dir.treeUri))
        val items = if (preview.allItems.isNotEmpty()) preview.allItems else preview.newItems
        importDocuments(sourceDirId, items, dir.keepStructure)
    }

    /** 删除整个源文件夹（连同其中的文件），并移除该目录下的书籍记录与副本。 */
    suspend fun deleteSourceTree(sourceDirId: Long): Boolean = withContext(Dispatchers.IO) {
        val dir = db.sourceDirDao().all().firstOrNull { it.id == sourceDirId } ?: return@withContext false
        val treeUri = Uri.parse(dir.treeUri)

        val books = db.bookDao().bySourceDir(sourceDirId)
        db.bookDao().deleteBySourceDir(sourceDirId)
        books.forEach { runCatching { File(it.fileUri).delete() } }
        purgeOrphanCopies()
        db.sourceDirDao().delete(sourceDirId)

        // 删除外部文件夹本身（SAF 会一并删除其内容）
        try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            DocumentsContract.deleteDocument(context.contentResolver, rootUri)
        } catch (t: Throwable) {
            return@withContext false
        }
        true
    }

    /** 清除应用私有目录里已无书籍引用的副本（删除源目录/批量删除后调用）。 */
    suspend fun purgeOrphanCopies(): Int = withContext(Dispatchers.IO) {
        val referenced = db.bookDao().allFileUris().toHashSet()
        val dir = File(context.filesDir, "books")
        var removed = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.absolutePath !in referenced) {
                if (file.delete()) removed++
            }
        }
        removed
    }

    /** 只解除关联：保留书籍（作为独立书籍）与外部文件。 */
    suspend fun detachSourceDir(sourceDirId: Long) = withContext(Dispatchers.IO) {
        db.bookDao().detachSourceDir(sourceDirId)
        db.sourceDirDao().delete(sourceDirId)
    }

    private data class DocEntry(
        val uri: Uri,
        val name: String,
        val relativePath: String,
        val size: Long
    )

    /** 递归列出目录下的 txt。 */
    private fun listDocuments(treeUri: Uri): List<DocEntry> {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val result = ArrayList<DocEntry>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )

        fun walk(parentId: String, prefix: String) {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2) ?: ""
                    val size = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                    val relative = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        walk(id, relative)
                    } else if (isSupported(name)) {
                        result.add(
                            DocEntry(
                                DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                                name,
                                relative,
                                size
                            )
                        )
                    }
                }
            }
        }

        walk(rootId, "")
        return result
    }

    private fun isSupported(name: String): Boolean =
        name.endsWith(".txt", ignoreCase = true)

    /**
     * 删除这些书对应的**外部原文件**（只能删从源目录导入的；单文件导入的没有登记来源）。
     * 返回 (成功数, 失败数)。
     */
    suspend fun deleteSourceFiles(books: List<BookEntity>): Pair<Int, Int> = withContext(Dispatchers.IO) {
        var deleted = 0
        var failed = 0
        val grouped = books
            .filter { it.sourceDirId != null && it.sourcePath != null }
            .groupBy { it.sourceDirId!! }

        for ((dirId, group) in grouped) {
            val dir = db.sourceDirDao().all().firstOrNull { it.id == dirId } ?: continue
            val treeUri = Uri.parse(dir.treeUri)
            val documents = try {
                listDocuments(treeUri)
            } catch (t: Throwable) {
                continue
            }
            val byPath = documents.associateBy { it.relativePath }
            for (book in group) {
                val doc = byPath[book.sourcePath] ?: continue
                val ok = try {
                    DocumentsContract.deleteDocument(context.contentResolver, doc.uri)
                } catch (t: Throwable) {
                    false
                }
                if (ok) deleted++ else failed++
            }
        }
        deleted to failed
    }

    // ---------------------------------------------------------------- 内部

    private suspend fun importInternal(
        uri: Uri,
        displayName: String,
        sourceDirId: Long?,
        sourcePath: String?,
        groupName: String? = null
    ): ImportResult {
        return try {
            val booksDir = File(context.filesDir, "books").apply { mkdirs() }
            val target = File(booksDir, UUID.randomUUID().toString() + ".txt")

            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return ImportResult.Failed("无法读取文件")

            val size = target.length()
            val existing = db.bookDao().findByUri(target.absolutePath)
            if (existing != null) {
                target.delete()
                return ImportResult.Duplicate(existing.id, existing.title)
            }

            val head = readHead(target, 4096)
            val guess = EncodingDetector.detect(head)
            val title = guessTitle(displayName)

            // 兜底去重：之前若用单文件导入过同一本书，这里不再重复添加
            if (sourcePath != null) {
                val same = db.bookDao().findByTitleAndSize(title, size)
                if (same != null) {
                    target.delete()
                    return ImportResult.Duplicate(same.id, same.title)
                }
            }

            val id = db.bookDao().insert(
                BookEntity(
                    title = title,
                    author = guessAuthor(displayName),
                    fileUri = target.absolutePath,
                    fileSize = size,
                    fileMtime = target.lastModified(),
                    format = FORMAT_TXT,
                    encoding = guess.charset.javaName,
                    addedAt = System.currentTimeMillis(),
                    sourceDirId = sourceDirId,
                    sourcePath = sourcePath,
                    groupName = groupName
                )
            )
            ImportResult.Added(id, title)
        } catch (t: Throwable) {
            ImportResult.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return uri.lastPathSegment
    }

    private fun readHead(file: File, max: Int): ByteArray {
        file.inputStream().use { input ->
            val buffer = ByteArray(max)
            val read = input.read(buffer)
            return if (read > 0) buffer.copyOf(read) else ByteArray(0)
        }
    }

    /** 优先解析「书名 - 作者」，否则用文件名（去扩展名）。 */
    private fun guessTitle(displayName: String): String {
        val base = displayName.substringBeforeLast('.')
        for (sep in listOf(" - ", "—", "_")) {
            val index = base.indexOf(sep)
            if (index > 0) return base.substring(0, index).trim()
        }
        return base.trim().ifEmpty { "未命名" }
    }

    private fun guessAuthor(displayName: String): String? {
        val base = displayName.substringBeforeLast('.')
        for (sep in listOf(" - ", "—", "_")) {
            val index = base.indexOf(sep)
            if (index > 0 && index + sep.length < base.length) {
                return base.substring(index + sep.length).trim().ifEmpty { null }
            }
        }
        return null
    }

    companion object {
        const val FORMAT_TXT = 2
    }
}
