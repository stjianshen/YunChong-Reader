package com.yunchong.reader.core.scan

/**
 * 源目录增量扫描的纯判定逻辑（不依赖 Android，可在 JVM 单测里跑）。
 *
 * 思路参考成熟的文件扫描器：先只枚举元数据，再和上次扫描记下的「指纹」比较，
 * 只有新增或确实发生变化的文件才去读内容 / 复制；未变化的直接跳过。
 * 指纹 = 文件大小 + 修改时间（SAF 不提供修改时间时退化为只比大小）。
 *
 * 判重只看「源目录 + 相对路径」：同一个位置才是同一本书。书名、大小都不参与判重，
 * 所以不同子目录里的同名文件、同名同大小的两本书都会各自导入，不会被误跳过。
 */

/** 源目录里发现的一个文件（只含元数据，不读内容）。 */
data class ScannedDoc(
    val relativePath: String,
    val size: Long,
    /** 源文件修改时间（毫秒）；0 表示该 SAF 提供方不提供。 */
    val lastModified: Long,
    /** 由文件名解析出的标题，用于兼容此前「单文件导入」留下的同名同大小去重。 */
    val title: String
)

/** 书架里一本来自该源目录的书，以及上次成功扫描时记下的源文件指纹。 */
data class IndexedBook(
    val relativePath: String,
    val bookId: Long,
    /** null 表示旧版本导入的书还没有记过指纹（首次扫描只补记，不重读文件）。 */
    val sourceSize: Long?,
    val sourceLastModified: Long?
)

enum class ScanAction {
    /** 书架里没有 → 复制并入库。 */
    IMPORT_NEW,
    /** 已有书，但源文件大小/修改时间变了 → 重新复制覆盖副本。 */
    UPDATE_CHANGED,
    /** 已有书且指纹一致 → 不读文件，直接跳过。 */
    UNCHANGED,
    /** 已有书但还没有指纹（旧版本导入）→ 只补记当前指纹，不重读文件。 */
    SEED_INDEX
}

data class PlannedDoc(
    val doc: ScannedDoc,
    val action: ScanAction,
    /** 已有书的 id（UNCHANGED / UPDATE_CHANGED / SEED_INDEX 时有值）。 */
    val bookId: Long? = null
)

data class ScanPlan(
    val items: List<PlannedDoc>,
    /** 书架里来自该源目录、但本次在源目录里已经找不到的文件（相对路径）。 */
    val missingPaths: List<String>
) {
    fun count(action: ScanAction): Int = items.count { it.action == action }

    /** 真正需要读源文件的条目（新增 + 变化）。 */
    val toProcess: List<PlannedDoc>
        get() = items.filter {
            it.action == ScanAction.IMPORT_NEW || it.action == ScanAction.UPDATE_CHANGED
        }
}

object ScanPlanner {

    /**
     * 把本次枚举到的文件和书架里的书按相对路径做比对。
     *
     * @param books 书架里 sourceDirId 等于当前目录的书（需带 sourcePath 与上次的指纹）
     */
    fun plan(
        docs: List<ScannedDoc>,
        books: List<IndexedBook>
    ): ScanPlan {
        val byPath = HashMap<String, IndexedBook>(books.size * 2)
        for (book in books) byPath[book.relativePath] = book

        val docPaths = HashSet<String>(docs.size * 2)
        val items = ArrayList<PlannedDoc>(docs.size)
        for (doc in docs) {
            docPaths.add(doc.relativePath)
            val book = byPath[doc.relativePath]
            if (book != null) {
                val action = when {
                    book.sourceSize == null || book.sourceLastModified == null -> ScanAction.SEED_INDEX
                    sameFingerprint(doc, book.sourceSize, book.sourceLastModified) -> ScanAction.UNCHANGED
                    else -> ScanAction.UPDATE_CHANGED
                }
                items.add(PlannedDoc(doc, action, book.bookId))
            } else {
                items.add(PlannedDoc(doc, ScanAction.IMPORT_NEW))
            }
        }
        val missing = books.map { it.relativePath }.filter { it !in docPaths }.sorted()
        return ScanPlan(items, missing)
    }

    /** 大小必须一致；修改时间两边都知道时必须一致（未知时间只比大小）。 */
    private fun sameFingerprint(doc: ScannedDoc, size: Long, lastModified: Long): Boolean =
        doc.size == size &&
            (doc.lastModified == 0L || lastModified == 0L || doc.lastModified == lastModified)
}
