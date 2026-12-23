package com.yunchong.reader.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.yunchong.reader.core.encoding.EncodingDetector
import com.yunchong.reader.core.scan.IndexedBook
import com.yunchong.reader.core.scan.ScanAction
import com.yunchong.reader.core.scan.ScanPlanner
import com.yunchong.reader.core.scan.ScannedDoc
import com.yunchong.reader.data.db.BookEntity
import com.yunchong.reader.data.db.ReaderDatabase
import com.yunchong.reader.data.db.SourceDirEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface ImportResult {
    data class Added(val bookId: Long, val title: String) : ImportResult
    data class Duplicate(val bookId: Long, val title: String) : ImportResult
    data class Failed(val reason: String) : ImportResult
    /** 扫描被用户取消（当前这本写到一半的临时文件已清掉）。 */
    data object Cancelled : ImportResult
}

/** 扫描到的一本书（尚未导入）。 */
data class DocPreview(
    val name: String,
    /** 目录内相对路径，用于去重与展示。 */
    val relativePath: String,
    val size: Long,
    val uri: Uri,
    /** 源文件修改时间（毫秒），0 = SAF 提供方不提供。 */
    val lastModified: Long = 0L,
    val documentId: String? = null
)

/** 导入前的预览结果：总共有多少、其中哪些是新的、哪些已在书架。 */
data class ImportPreview(
    val total: Int,
    val newItems: List<DocPreview>,
    val existingCount: Int,
    /** 目录里的**全部**文件（重新扫描时用：既要导入新增，也要给已存在的书补写分组）。 */
    val allItems: List<DocPreview> = emptyList(),
    /** 本次有几个文件夹读取失败（权限被回收 / provider 异常）。 */
    val failedFolders: Int = 0,
    /** 用户在扫描过程中点了取消。 */
    val cancelled: Boolean = false
)

/** 一次扫描 / 导入的结果。 */
data class ScanResult(
    /** 源目录里一共发现多少本 TXT。 */
    val found: Int = 0,
    val added: Int = 0,
    val updated: Int = 0,
    /** 指纹一致（或旧版本书补了指纹）而没有重读文件的书。 */
    val unchanged: Int = 0,
    /** 来源文档 URI 已经存在、被 ImportResult.Duplicate 拦下的书（例如重复的单文件导入）。 */
    val duplicates: Int = 0,
    val failed: Int = 0,
    /** 上次在书架里、这次源目录里找不到的书（只统计，不自动删书）。 */
    val missing: Int = 0,
    val failedFolders: Int = 0,
    val cancelled: Boolean = false,
    /** 本次实际新增 / 更新的书名（按处理顺序），给结果弹窗列名单用。 */
    val addedTitles: List<String> = emptyList(),
    val updatedTitles: List<String> = emptyList()
) {
    val changed: Boolean get() = added > 0 || updated > 0

    operator fun plus(other: ScanResult) = ScanResult(
        found = found + other.found,
        added = added + other.added,
        updated = updated + other.updated,
        unchanged = unchanged + other.unchanged,
        duplicates = duplicates + other.duplicates,
        failed = failed + other.failed,
        missing = missing + other.missing,
        failedFolders = failedFolders + other.failedFolders,
        cancelled = cancelled || other.cancelled,
        addedTitles = addedTitles + other.addedTitles,
        updatedTitles = updatedTitles + other.updatedTitles
    )
}

enum class ScanStage { ENUMERATING, COMPARING, IMPORTING }

/** 扫描过程中向界面报告的进度快照。 */
data class ScanProgress(
    val stage: ScanStage,
    val dirName: String = "",
    /** 已列完的文件夹数。 */
    val foldersScanned: Int = 0,
    val found: Int = 0,
    val failedFolders: Int = 0,
    /** ENUMERATING = 正在查看的文件夹名；IMPORTING = 正在处理的书籍标题。 */
    val currentName: String? = null,
    val currentIsUpdate: Boolean = false,
    /** 本轮需要处理（新增 + 更新）的书中，已经处理完的数量。 */
    val done: Int = 0,
    val total: Int = 0,
    val added: Int = 0,
    val updated: Int = 0,
    val unchanged: Int = 0,
    val duplicates: Int = 0,
    val failed: Int = 0
)

/** 自动检查的结果：某个源目录本次能新增 / 更新多少本（只读，不改库）。 */
data class SourceUpdate(
    val dirId: Long,
    val dirName: String,
    val newCount: Int,
    val changedCount: Int,
    val failedFolders: Int = 0,
    /** 新增 / 变化书籍的书名（全部），供「发现源目录更新」弹窗列名单。 */
    val newTitles: List<String> = emptyList(),
    val changedTitles: List<String> = emptyList()
) {
    val pending: Int get() = newCount + changedCount
}

/**
 * 书籍导入 / 源目录增量扫描。
 *
 * 扫描分两段：
 * 1. 只读元数据枚举（SAF 目录树）；这一步不 openInputStream，随时可以取消；
 * 2. 和上次记下的源文件指纹（大小 + 修改时间）比对：新增的复制入库，变化的重新复制，
 *    没变的/旧的（还没有指纹）直接跳过，不重复读文件。
 *
 * 所有长任务都接受 [shouldCancel] 并回报 [ScanProgress]（含当前文件夹 / 当前书籍）。
 */
class BookImporter(private val context: Context, private val db: ReaderDatabase) {

    /** checkUpdates() 的枚举结果暂存：用户点「立即增量添加」时直接复用，不再二次全量枚举。 */
    private data class CachedEnumeration(val result: EnumerationResult, val at: Long)
    private val checkedEnumerations =
        java.util.concurrent.ConcurrentHashMap<Long, CachedEnumeration>()

    // ---------------------------------------------------------------- 单文件

    suspend fun import(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        importInternal(
            uri, queryDisplayName(uri) ?: "未命名.txt", null, null,
            sourceUri = sourceKeyOf(uri)
        )
    }

    // ---------------------------------------------------------------- 目录

    /**
     * 只读扫描 + 计算哪些是新书，**不写任何数据**。用于首次添加源目录前的预览。
     * [onProgress] 会在 IO 线程回调；界面层需要自己 post 到主线程。
     */
    suspend fun preview(
        treeUri: Uri,
        dirName: String = "",
        shouldCancel: () -> Boolean = { false },
        onProgress: (ScanProgress) -> Unit = {}
    ): ImportPreview = withContext(Dispatchers.IO) {
        val enumeration = enumerate(treeUri, dirName, onProgress, shouldCancel)
        if (shouldCancel()) {
            return@withContext ImportPreview(
                0, emptyList(), 0, failedFolders = enumeration.failedFolders, cancelled = true
            )
        }
        reportComparing(dirName, enumeration, onProgress)

        val docs = enumeration.docs
        // 首次添加的目录还没有 sourceDirId，没有可比的「源目录 + 相对路径」记录，
        // 所以预览把所有 TXT 都当作新增；登记后增量同步一律只按相对路径判重（不看书名）。
        val fresh = docs.map { it.toPreview() }
        ImportPreview(
            total = docs.size,
            newItems = fresh,
            existingCount = 0,
            allItems = fresh,
            failedFolders = enumeration.failedFolders
        )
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

    /** 已登记过这个文件夹吗？登记过就可以直接走增量同步，不必重新预览。 */
    suspend fun findSourceDir(treeUri: Uri): SourceDirEntity? = withContext(Dispatchers.IO) {
        db.sourceDirDao().findByUri(treeUri.toString())
    }

    /**
     * 按预览结果导入（首次添加文件夹时用；预览里已经排除了已在书架的书）。
     * [keepStructure] 为真时把子目录路径记成书籍分组。
     */
    suspend fun importDocuments(
        sourceDirId: Long?,
        items: List<DocPreview>,
        keepStructure: Boolean = false,
        dirName: String = "",
        shouldCancel: () -> Boolean = { false },
        onProgress: (ScanProgress) -> Unit = {}
    ): ScanResult = withContext(Dispatchers.IO) {
        val total = items.size
        var added = 0
        val addedTitles = ArrayList<String>()
        var duplicates = 0
        var failed = 0
        var processed = 0
        var cancelled = false
        for (item in items) {
            currentCoroutineContext().ensureActive()
            if (shouldCancel()) {
                cancelled = true
                break
            }
            val title = guessTitle(item.name)
            onProgress(
                ScanProgress(
                    stage = ScanStage.IMPORTING,
                    dirName = dirName,
                    found = total,
                    currentName = title,
                    done = processed,
                    total = total,
                    added = added,
                    duplicates = duplicates,
                    failed = failed
                )
            )
            val group = if (keepStructure) folderOf(item.relativePath) else null
            when (
                val imported =
                importInternal(
                    item.uri, item.name, sourceDirId, item.relativePath, group,
                    item.size, item.lastModified, shouldCancel,
                    sourceUri = sourceKeyOf(item.uri)
                )
            ) {
                is ImportResult.Added -> {
                    added++
                    addedTitles.add(imported.title)
                }
                is ImportResult.Duplicate -> duplicates++
                is ImportResult.Failed -> failed++
                ImportResult.Cancelled -> {
                    cancelled = true
                    break
                }
            }
            processed++
        }
        if (shouldCancel()) cancelled = true
        finishScan(sourceDirId, keepStructure)
        ScanResult(
            found = total,
            added = added,
            duplicates = duplicates,
            failed = failed,
            cancelled = cancelled,
            addedTitles = addedTitles
        )
    }

    /**
     * 增量同步一个已登记的源目录：
     * - 新增 → 复制入库；
     * - 源文件大小 / 修改时间变了 → 重新复制并刷新书的副本（旧指纹不匹配才会读文件）；
     * - 没变 → 只校验分组，不读源文件；
     * - 旧版本导入、还没有指纹的书 → 只补记指纹；
     * - 判重只看「源目录 + 相对路径」：路径相同才是同一本书；不同路径的同名文件照样各自导入。
     */
    suspend fun syncSourceDir(
        sourceDirId: Long,
        shouldCancel: () -> Boolean = { false },
        onProgress: (ScanProgress) -> Unit = {}
    ): ScanResult = withContext(Dispatchers.IO) {
        val dir = db.sourceDirDao().all().firstOrNull { it.id == sourceDirId }
            ?: return@withContext ScanResult()
        val dirName = dir.name
        // 「发现源目录更新 → 立即增量添加」紧接在 checkUpdates() 后面：
        // 复用那次已经枚举好的文档列表（5 分钟内有效），只处理新增 / 变化的书，
        // 不再重新遍历整棵目录树、也不再弹「正在扫描文件夹」。
        val cached = checkedEnumerations.remove(sourceDirId)
            ?.takeIf { System.currentTimeMillis() - it.at < CHECK_REUSE_MS }
            ?.result
        val enumeration = cached
            ?: enumerate(Uri.parse(dir.treeUri), dirName, onProgress, shouldCancel)
        if (shouldCancel()) {
            return@withContext ScanResult(
                found = enumeration.docs.size,
                failedFolders = enumeration.failedFolders,
                cancelled = true
            )
        }
        reportComparing(dirName, enumeration, onProgress)
        currentCoroutineContext().ensureActive()

        val books = db.bookDao().bySourceDir(sourceDirId)
        val indexed = books.mapNotNull { book ->
            val path = book.sourcePath ?: return@mapNotNull null
            IndexedBook(path, book.id, book.sourceSize, book.sourceLastModified)
        }
        val booksById = books.associateBy { it.id }
        val docsByPath = enumeration.docs.associateBy { it.relativePath }
        val plan = ScanPlanner.plan(
            docs = enumeration.docs.map { it.toScannedDoc() },
            books = indexed
        )

        val stableCount = plan.count(ScanAction.UNCHANGED) + plan.count(ScanAction.SEED_INDEX)

        // 第一遍：旧书补指纹 + 按当前「保留层级」设置校正分组，不读源文件。
        for (item in plan.items) {
            currentCoroutineContext().ensureActive()
            if (shouldCancel()) break
            val doc = docsByPath[item.doc.relativePath] ?: continue
            val book = item.bookId?.let { booksById[it] }
            when (item.action) {
                ScanAction.SEED_INDEX -> {
                    item.bookId?.let { id ->
                        db.bookDao().updateSourceFingerprint(id, doc.size, doc.lastModified)
                    }
                    fixGroup(book, sourceDirId, doc.relativePath, dir.keepStructure)
                }
                ScanAction.UNCHANGED -> fixGroup(book, sourceDirId, doc.relativePath, dir.keepStructure)
                else -> Unit
            }
        }

        // 第二遍：只对新增 / 变化的那几本读文件，逐本报告「当前正在处理什么书」。
        val queue = plan.toProcess
        val total = queue.size
        var processed = 0
        var added = 0
        var updated = 0
        val addedTitles = ArrayList<String>()
        val updatedTitles = ArrayList<String>()
        var failed = 0
        var duplicates = 0
        var cancelled = false
        for (item in queue) {
            currentCoroutineContext().ensureActive()
            if (shouldCancel()) {
                cancelled = true
                break
            }
            val doc = docsByPath[item.doc.relativePath] ?: continue
            val title = guessTitle(doc.name)
            onProgress(
                ScanProgress(
                    stage = ScanStage.IMPORTING,
                    dirName = dirName,
                    foldersScanned = enumeration.foldersScanned,
                    found = enumeration.docs.size,
                    failedFolders = enumeration.failedFolders,
                    currentName = title,
                    currentIsUpdate = item.action == ScanAction.UPDATE_CHANGED,
                    done = processed,
                    total = total,
                    added = added,
                    updated = updated,
                    unchanged = stableCount,
                    duplicates = duplicates,
                    failed = failed
                )
            )
            val group = if (dir.keepStructure) folderOf(doc.relativePath) else null
            when (item.action) {
                ScanAction.IMPORT_NEW -> when (
                    val imported =
                    importInternal(
                        doc.uri, doc.name, sourceDirId, doc.relativePath, group,
                        doc.size, doc.lastModified, shouldCancel,
                        sourceUri = sourceKeyOf(doc.uri)
                    )
                ) {
                    is ImportResult.Added -> {
                        added++
                        addedTitles.add(imported.title)
                    }
                    is ImportResult.Duplicate -> duplicates++
                    is ImportResult.Failed -> failed++
                    ImportResult.Cancelled -> {
                        cancelled = true
                    }
                }
                ScanAction.UPDATE_CHANGED -> {
                    val book = item.bookId?.let { booksById[it] }
                    if (book != null && refreshExisting(book, doc, shouldCancel)) {
                        updated++
                        updatedTitles.add(title)
                        fixGroup(book, sourceDirId, doc.relativePath, dir.keepStructure)
                    } else if (shouldCancel()) {
                        cancelled = true
                    } else {
                        failed++
                    }
                }
                else -> Unit
            }
            processed++
            if (cancelled) break
        }
        if (shouldCancel()) cancelled = true
        finishScan(sourceDirId, dir.keepStructure)
        ScanResult(
            found = enumeration.docs.size,
            added = added,
            updated = updated,
            unchanged = stableCount,
            duplicates = duplicates,
            failed = failed,
            missing = plan.missingPaths.size,
            failedFolders = enumeration.failedFolders,
            cancelled = cancelled,
            addedTitles = addedTitles,
            updatedTitles = updatedTitles
        )
    }

    /**
     * 打开书架 / 源目录页时自动做的「只读体检」：只枚举元数据并比对指纹，
     * 不复制、不写库。返回需要增量处理的目录（没有更新就返回空列表）。
     */
    suspend fun checkUpdates(
        shouldCancel: () -> Boolean = { false },
        onProgress: (ScanProgress) -> Unit = {}
    ): List<SourceUpdate> = withContext(Dispatchers.IO) {
        checkedEnumerations.clear()
        val dirs = db.sourceDirDao().all()
        if (dirs.isEmpty()) return@withContext emptyList()
        val updates = ArrayList<SourceUpdate>()
        for (dir in dirs) {
            currentCoroutineContext().ensureActive()
            if (shouldCancel()) break
            val enumeration = enumerate(Uri.parse(dir.treeUri), dir.name, onProgress, shouldCancel)
            if (shouldCancel()) break
            val books = db.bookDao().bySourceDir(dir.id)
            val indexed = books.mapNotNull { book ->
                val path = book.sourcePath ?: return@mapNotNull null
                IndexedBook(path, book.id, book.sourceSize, book.sourceLastModified)
            }
            val plan = ScanPlanner.plan(enumeration.docs.map { it.toScannedDoc() }, indexed)
            val newCount = plan.count(ScanAction.IMPORT_NEW)
            val changedCount = plan.count(ScanAction.UPDATE_CHANGED)
            if (newCount + changedCount > 0 || enumeration.failedFolders > 0) {
                if (newCount + changedCount > 0) {
                    checkedEnumerations[dir.id] =
                        CachedEnumeration(enumeration, System.currentTimeMillis())
                }
                val newTitles = plan.items
                    .filter { it.action == ScanAction.IMPORT_NEW }
                    .map { it.doc.title }
                val changedTitles = plan.items
                    .filter { it.action == ScanAction.UPDATE_CHANGED }
                    .map { it.doc.title }
                updates.add(
                    SourceUpdate(
                        dir.id, dir.name, newCount, changedCount, enumeration.failedFolders,
                        newTitles, changedTitles
                    )
                )
            }
        }
        updates
    }

    /** 「玄幻/完本/某书.txt」→「玄幻/完本」；根目录的散书返回 null。 */
    private fun folderOf(relativePath: String): String? {
        val index = relativePath.lastIndexOf('/')
        return if (index > 0) relativePath.substring(0, index) else null
    }

    private suspend fun fixGroup(
        book: BookEntity?,
        sourceDirId: Long,
        relativePath: String,
        keepStructure: Boolean
    ) {
        if (book == null) return
        val group = if (keepStructure) folderOf(relativePath) else null
        if (book.groupName != group) {
            db.bookDao().updateGroupName(sourceDirId, relativePath, group)
        }
    }

    /** 一次扫描结束后统一写回「上次扫描时间 / 书籍数 / 保留层级」设置。 */
    private suspend fun finishScan(sourceDirId: Long?, keepStructure: Boolean) {
        if (sourceDirId == null) return
        val count = db.bookDao().countBySourceDir(sourceDirId)
        db.sourceDirDao().updateScan(sourceDirId, System.currentTimeMillis(), count)
        db.sourceDirDao().updateKeepStructure(sourceDirId, keepStructure)
    }

    private fun reportComparing(
        dirName: String,
        enumeration: EnumerationResult,
        onProgress: (ScanProgress) -> Unit
    ) {
        onProgress(
            ScanProgress(
                stage = ScanStage.COMPARING,
                dirName = dirName,
                foldersScanned = enumeration.foldersScanned,
                found = enumeration.docs.size,
                failedFolders = enumeration.failedFolders
            )
        )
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

    // ---------------------------------------------------------------- 枚举

    private data class DocEntry(
        val uri: Uri,
        val documentId: String,
        val name: String,
        val relativePath: String,
        val size: Long,
        val lastModified: Long
    ) {
        fun toPreview() = DocPreview(name, relativePath, size, uri, lastModified, documentId)

        fun toScannedDoc() = ScannedDoc(relativePath, size, lastModified, guessTitle(name))
    }

    private class EnumerationResult(
        val docs: List<DocEntry>,
        val foldersScanned: Int,
        val failedFolders: Int
    )

    /**
     * 递归枚举目录下的 txt。只读光标，不打开任何文件内容。
     * 单个子目录读失败只记 [EnumerationResult.failedFolders]，不拖垮整次扫描。
     */
    private suspend fun enumerate(
        treeUri: Uri,
        dirName: String,
        onProgress: (ScanProgress) -> Unit,
        shouldCancel: () -> Boolean
    ): EnumerationResult {
        val label = dirName.ifEmpty { "源目录" }
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val docs = ArrayList<DocEntry>()
        var foldersScanned = 0
        var failedFolders = 0
        var currentFolder = label
        var lastReportAt = 0L

        suspend fun report(force: Boolean) {
            val now = System.currentTimeMillis()
            if (!force && now - lastReportAt < 80) return
            lastReportAt = now
            onProgress(
                ScanProgress(
                    stage = ScanStage.ENUMERATING,
                    dirName = dirName,
                    foldersScanned = foldersScanned,
                    found = docs.size,
                    failedFolders = failedFolders,
                    currentName = currentFolder
                )
            )
        }

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        suspend fun walk(parentId: String, prefix: String, folderLabel: String) {
            currentCoroutineContext().ensureActive()
            if (shouldCancel()) return
            currentFolder = folderLabel
            report(force = true)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            try {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        currentCoroutineContext().ensureActive()
                        if (shouldCancel()) return
                        val id = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        val size = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                        val lastModified = if (cursor.isNull(4)) 0L else cursor.getLong(4)
                        val relative = if (prefix.isEmpty()) name else "$prefix/$name"
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            walk(id, relative, name)
                            if (shouldCancel()) return
                        } else if (isSupported(name)) {
                            docs.add(
                                DocEntry(
                                    uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                                    documentId = id,
                                    name = name,
                                    relativePath = relative,
                                    size = size,
                                    lastModified = lastModified
                                )
                            )
                            if (docs.size % 64 == 0) report(force = false)
                        }
                    }
                }
                foldersScanned++
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failedFolders++
            }
            report(force = true)
        }

        walk(rootId, "", label)
        report(force = true)
        return EnumerationResult(docs, foldersScanned, failedFolders)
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
            // 旧版登记源目录时只持久化了读权限（删除源文件需要写权限）。
            // 真正补授权由 UI 在删除前用「需要重新授权」引导；这里再尝试一次读+写，失败则按失败数返回。
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Throwable) {
            }
            val documents = try {
                // 直接枚举，不走进度 / 取消（删除源文件是瞬时操作）
                enumerate(treeUri, dir.name, {}, { false }).docs
            } catch (t: Throwable) {
                continue
            }
            val byPath = documents.associateBy { it.relativePath }
            for (book in group) {
                val doc = byPath[book.sourcePath] ?: continue
                val ok = try {
                    DocumentsContract.deleteDocument(context.contentResolver, doc.uri)
                } catch (t: Throwable) {
                    android.util.Log.w("BookImporter", "delete source file failed: ${doc.uri}", t)
                    false
                }
                if (ok) deleted++ else failed++
            }
        }
        deleted to failed
    }

    // ---------------------------------------------------------------- 内部

    /** SAF 文档的稳定位置键：authority + documentId（单文件 URI 与 tree URI 得到的是同一个值）。 */
    private fun sourceKeyOf(uri: Uri): String {
        val documentId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        return if (documentId != null) "${uri.authority}|$documentId" else uri.toString()
    }

    /**
     * 单文件选择器选到的文档如果就在某个已登记源目录里：用它的 documentId 去掉 tree 前缀得到
     * 相对路径，再去 (sourceDirId, sourcePath) 找已有书 —— 仍然按位置判重，不看书名。
     */
    private suspend fun findBookByDocumentPath(uri: Uri): BookEntity? {
        val documentId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        for (dir in db.sourceDirDao().all()) {
            val treeId = runCatching {
                DocumentsContract.getTreeDocumentId(Uri.parse(dir.treeUri))
            }.getOrNull() ?: continue
            val prefix = treeId.trimEnd('/') + "/"
            if (!documentId.startsWith(prefix)) continue
            val relative = documentId.substring(prefix.length)
            if (relative.isEmpty()) continue
            db.bookDao().findBySourcePath(dir.id, relative)?.let { return it }
        }
        return null
    }

    private suspend fun importInternal(
        uri: Uri,
        displayName: String,
        sourceDirId: Long?,
        sourcePath: String?,
        groupName: String? = null,
        sourceSize: Long? = null,
        sourceLastModified: Long? = null,
        shouldCancel: () -> Boolean = { false },
        sourceUri: String? = null
    ): ImportResult {
        var target: File? = null
        return try {
            val booksDir = File(context.filesDir, "books").apply { mkdirs() }
            val out = File(booksDir, UUID.randomUUID().toString() + ".txt")
            target = out

            val copied = copySourceToFile(uri, out, shouldCancel)
            if (!copied) {
                out.delete()
                return if (shouldCancel()) ImportResult.Cancelled else ImportResult.Failed("无法读取文件")
            }

            val size = out.length()
            val existing = db.bookDao().findByUri(out.absolutePath)
            if (existing != null) {
                out.delete()
                return ImportResult.Duplicate(existing.id, existing.title)
            }

            val head = readHead(out, 4096)
            val guess = EncodingDetector.detect(head)
            val title = guessTitle(displayName)

            // 判重只看「文件位置」，不看书名：
            // - 目录扫描 / 增量同步已由 planner 按 (sourceDirId, sourcePath) 判过；
            // - 单文件「导入文件」没有相对路径参数：先按已记录的 SAF 文档位置键找同一个文档，
            //   再看选中的文档是否位于某个已登记源目录内（documentId 去掉 tree 前缀就是相对路径）。
            if (sourcePath == null) {
                val sameByUri = sourceUri?.let { db.bookDao().findBySourceUri(it) }
                val same = sameByUri ?: findBookByDocumentPath(uri)
                if (same != null) {
                    out.delete()
                    return ImportResult.Duplicate(same.id, same.title)
                }
            }

            val id = db.bookDao().insert(
                BookEntity(
                    title = title,
                    author = guessAuthor(displayName),
                    fileUri = out.absolutePath,
                    fileSize = size,
                    fileMtime = out.lastModified(),
                    format = FORMAT_TXT,
                    encoding = guess.charset.javaName,
                    addedAt = System.currentTimeMillis(),
                    sourceDirId = sourceDirId,
                    sourcePath = sourcePath,
                    groupName = groupName,
                    sourceSize = if (sourceDirId != null) sourceSize else null,
                    sourceLastModified = if (sourceDirId != null) sourceLastModified else null,
                    sourceUri = sourceUri
                )
            )
            ImportResult.Added(id, title)
        } catch (e: CancellationException) {
            target?.delete()
            throw e
        } catch (t: Throwable) {
            target?.delete()
            ImportResult.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    /**
     * 源文件变了：重新复制覆盖应用私有副本（先写临时文件 → 备份旧副本 → 原子替换），
     * 成功后刷新书籍信息并清掉旧的分页缓存。失败时旧副本原样保留。
     */
    private suspend fun refreshExisting(
        book: BookEntity,
        doc: DocEntry,
        shouldCancel: () -> Boolean
    ): Boolean {
        val target = File(book.fileUri)
        val booksDir = target.parentFile ?: File(context.filesDir, "books").apply { mkdirs() }
        val temp = File(booksDir, ".refresh-${UUID.randomUUID()}.tmp")
        val backup = File(booksDir, ".refresh-${UUID.randomUUID()}.bak")
        var replaced = false
        var hadTarget = false
        return try {
            val copied = copySourceToFile(doc.uri, temp, shouldCancel)
            if (!copied) {
                temp.delete()
                return false
            }
            val newSize = temp.length()
            val encoding = EncodingDetector.detect(readHead(temp, 4096)).charset.javaName
            hadTarget = target.exists()
            if (hadTarget && !target.renameTo(backup)) {
                temp.delete()
                return false
            }
            if (!temp.renameTo(target)) {
                if (hadTarget) backup.renameTo(target)
                temp.delete()
                return false
            }
            replaced = true
            // 副本已经换新：元数据更新必须一次性做完（不能被取消打断成「新文件 + 旧指纹」）
            withContext(NonCancellable) {
                db.bookDao().updateAfterRefresh(
                    id = book.id,
                    fileSize = newSize,
                    fileMtime = System.currentTimeMillis(),
                    encoding = encoding,
                    sourceSize = doc.size,
                    sourceLastModified = doc.lastModified
                )
                db.pageIndexDao().deleteForBook(book.id)
            }
            backup.delete()
            true
        } catch (e: CancellationException) {
            rollbackReplacement(target, backup, hadTarget, replaced)
            temp.delete()
            throw e
        } catch (t: Throwable) {
            rollbackReplacement(target, backup, hadTarget, replaced)
            temp.delete()
            false
        }
    }

    /** 刷新失败（或取消）时把旧副本换回来，下一次扫描还能重试。 */
    private fun rollbackReplacement(target: File, backup: File, hadTarget: Boolean, replaced: Boolean) {
        if (!replaced) return
        target.delete()
        if (hadTarget) backup.renameTo(target) else backup.delete()
    }

    /** 64KB 分块复制，每块都检查取消；返回 false 表示被取消或源文件打不开。 */
    private suspend fun copySourceToFile(
        uri: Uri,
        out: File,
        shouldCancel: () -> Boolean
    ): Boolean {
        val input = context.contentResolver.openInputStream(uri) ?: return false
        input.use { source ->
            out.outputStream().use { sink ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (shouldCancel()) return false
                    val read = source.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                }
            }
        }
        return true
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

    companion object {
        const val FORMAT_TXT = 2

        /** checkUpdates() 缓存的枚举结果可用于紧接着的增量添加的有效期。 */
        private const val CHECK_REUSE_MS = 5 * 60 * 1000L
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
