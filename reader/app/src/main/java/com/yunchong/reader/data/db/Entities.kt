package com.yunchong.reader.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** 书架分组。 */
@Entity(tableName = "bookshelf")
data class BookshelfEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int = 0,
    val createdAt: Long
)

/** 书籍元数据。`format`：2 = TXT。`bookshelfId = 0` 表示「全部」。 */
@Entity(
    tableName = "book",
    indices = [
        Index(value = ["fileUri"], unique = true),
        Index("bookshelfId")
    ]
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String? = null,
    val fileUri: String,
    val fileSize: Long,
    val fileMtime: Long,
    val format: Int,
    val encoding: String? = null,
    val coverPath: String? = null,
    val coverColor: Int = 0,
    val bookshelfId: Long = 0,
    val wordCount: Int = 0,
    val chapterCount: Int = 0,
    val addedAt: Long,
    val lastReadAt: Long? = null,
    /** 来自哪个源目录（null = 单文件导入）。 */
    val sourceDirId: Long? = null,
    /** 源目录内的相对路径，用于重新扫描时去重。 */
    val sourcePath: String? = null,
    /** 保留文件夹层级时的分组名（相对子目录，如「玄幻/完本」）。 */
    val groupName: String? = null,
    /** 上次导入 / 更新时源文件的大小，用于增量扫描；null = 旧版本导入，尚未建立指纹。 */
    val sourceSize: Long? = null,
    /** 上次导入 / 更新时源文件的修改时间（毫秒）；null = 尚未建立指纹。 */
    val sourceLastModified: Long? = null,
    /** 来源文档的 SAF URI：单文件导入按「同一个文件位置」判重（目录导入用 sourceDirId + sourcePath）。 */
    val sourceUri: String? = null
)

/** 源目录：用户授权过的文件夹，可重新扫描以增量导入。 */
@Entity(tableName = "source_dir")
data class SourceDirEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val treeUri: String,
    val name: String,
    val addedAt: Long,
    val lastScanAt: Long? = null,
    val bookCount: Int = 0,
    /** 该目录是否默认保留子文件夹层级作为分组。 */
    val keepStructure: Boolean = false
)

/** 阅读进度：位置 = (章索引, 章内字符偏移) + 百分比（0..10000）。 */
@Entity(
    tableName = "reading_progress",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ReadingProgressEntity(
    @PrimaryKey val bookId: Long,
    val chapterIndex: Int = 0,
    val charOffset: Int = 0,
    val percent: Int = 0,
    val updatedAt: Long
)

@Entity(
    tableName = "bookmark",
    indices = [Index(value = ["bookId", "chapterIndex", "charOffset"])],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val chapterIndex: Int,
    val charOffset: Int,
    val chapterName: String? = null,
    val excerpt: String? = null,
    val createdAt: Long
)

/** 划线 + 笔记。`content` 为空表示纯划线。`color`：0 琥珀 / 1 青 / 2 珊瑚。 */
@Entity(
    tableName = "note",
    indices = [Index(value = ["bookId", "chapterIndex", "startOffset"])],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val chapterIndex: Int,
    val startOffset: Int,
    val endOffset: Int,
    val excerpt: String,
    val content: String? = null,
    val color: Int = 0,
    val createdAt: Long,
    val updatedAt: Long
)

/** 文本版本：`source` = original / repaired；`deletedMap` 为换行修复删除的位置表。 */
@Entity(
    tableName = "book_text",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class BookTextEntity(
    @PrimaryKey val bookId: Long,
    val source: String,
    val encoding: String,
    val deletedMap: IntArray? = null,
    val textSha256: String,
    val repairedAt: Long? = null
)

/** 页表缓存：主键 (bookId, layoutHash)。 */
@Entity(
    tableName = "page_index",
    primaryKeys = ["bookId", "layoutHash"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class PageIndexEntity(
    val bookId: Long,
    val layoutHash: String,
    val textSha256: String,
    val data: ByteArray,
    val pageCount: Int,
    val chapterCount: Int,
    val createdAt: Long
)

/** 搜索会话：只存命中偏移与游标，片段在打开时重建。 */
@Entity(
    tableName = "search_session",
    indices = [Index(value = ["bookId", "createdAt"])],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class SearchSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val keywords: String,
    val options: String,
    val hits: IntArray,
    val hitCount: Int,
    val cursorIndex: Int = 0,
    val textSha256: String,
    val createdAt: Long
)

/** 目录规则：`bookId = -1` 表示全局规则。 */
@Entity(tableName = "toc_rule")
data class TocRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long = -1,
    val pattern: String,
    val minGap: Int = 200,
    val maxLineLen: Int = 64,
    val enabled: Boolean = true,
    val hitCount: Int = 0,
    val createdAt: Long
)
