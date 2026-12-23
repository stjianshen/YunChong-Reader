package com.yunchong.reader.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BookshelfDao {
    @Query("SELECT * FROM bookshelf ORDER BY sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<BookshelfEntity>>

    @Insert
    suspend fun insert(entity: BookshelfEntity): Long

    @Query("DELETE FROM bookshelf WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface BookDao {
    @Query("SELECT * FROM book ORDER BY lastReadAt DESC, addedAt DESC")
    fun observeAll(): Flow<List<BookEntity>>

    @Query("SELECT * FROM book WHERE id = :id")
    suspend fun getById(id: Long): BookEntity?

    @Query("SELECT * FROM book WHERE fileUri = :uri LIMIT 1")
    suspend fun findByUri(uri: String): BookEntity?

    @Insert
    suspend fun insert(entity: BookEntity): Long

    @Query("UPDATE book SET lastReadAt = :time WHERE id = :id")
    suspend fun updateLastRead(id: Long, time: Long)

    @Query("UPDATE book SET encoding = :encoding WHERE id = :id")
    suspend fun updateEncoding(id: Long, encoding: String)

    @Query("UPDATE book SET chapterCount = :count, wordCount = :words WHERE id = :id")
    suspend fun updateStats(id: Long, count: Int, words: Int)

    /** 源文件变化后重新复制了副本：更新文件信息并清空旧的统计（阅读器会重新计算）。 */
    @Query(
        "UPDATE book SET fileSize = :fileSize, fileMtime = :fileMtime, encoding = :encoding, " +
            "wordCount = 0, chapterCount = 0, sourceSize = :sourceSize, " +
            "sourceLastModified = :sourceLastModified WHERE id = :id"
    )
    suspend fun updateAfterRefresh(
        id: Long,
        fileSize: Long,
        fileMtime: Long,
        encoding: String?,
        sourceSize: Long,
        sourceLastModified: Long
    )

    /** 旧版本导入的书：首次扫描只补记源文件指纹，不重读文件。 */
    @Query("UPDATE book SET sourceSize = :sourceSize, sourceLastModified = :sourceLastModified WHERE id = :id")
    suspend fun updateSourceFingerprint(id: Long, sourceSize: Long, sourceLastModified: Long)

    @Query("DELETE FROM book WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM book WHERE sourceDirId = :dirId AND sourcePath = :path LIMIT 1")
    suspend fun findBySourcePath(dirId: Long, path: String): BookEntity?

    @Query("UPDATE book SET groupName = :group WHERE sourceDirId = :dirId AND sourcePath = :path")
    suspend fun updateGroupName(dirId: Long, path: String, group: String?)

    /** 单文件导入的判重：同一个来源文档 URI（即同一个文件位置）已经导入过。 */
    @Query("SELECT * FROM book WHERE sourceUri = :uri LIMIT 1")
    suspend fun findBySourceUri(uri: String): BookEntity?

    @Query("SELECT * FROM book WHERE id IN (:ids)")
    suspend fun allByIds(ids: List<Long>): List<BookEntity>

    @Query("DELETE FROM book WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM book WHERE sourceDirId = :dirId")
    suspend fun countBySourceDir(dirId: Long): Int

    @Query("UPDATE book SET sourceDirId = NULL, sourcePath = NULL WHERE sourceDirId = :dirId")
    suspend fun detachSourceDir(dirId: Long)

    @Query("SELECT * FROM book WHERE sourceDirId = :dirId")
    suspend fun bySourceDir(dirId: Long): List<BookEntity>

    @Query("DELETE FROM book WHERE sourceDirId = :dirId")
    suspend fun deleteBySourceDir(dirId: Long)

    @Query("SELECT fileUri FROM book")
    suspend fun allFileUris(): List<String>
}

@Dao
interface SourceDirDao {
    @Query("SELECT * FROM source_dir ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<SourceDirEntity>>

    @Query("SELECT * FROM source_dir ORDER BY addedAt DESC")
    suspend fun all(): List<SourceDirEntity>

    @Query("SELECT * FROM source_dir WHERE treeUri = :uri LIMIT 1")
    suspend fun findByUri(uri: String): SourceDirEntity?

    @Insert
    suspend fun insert(entity: SourceDirEntity): Long

    @Query("UPDATE source_dir SET lastScanAt = :time, bookCount = :count WHERE id = :id")
    suspend fun updateScan(id: Long, time: Long, count: Int)

    @Query("UPDATE source_dir SET bookCount = :count WHERE id = :id")
    suspend fun updateBookCount(id: Long, count: Int)

    @Query("UPDATE source_dir SET keepStructure = :keep WHERE id = :id")
    suspend fun updateKeepStructure(id: Long, keep: Boolean)

    @Query("UPDATE source_dir SET treeUri = :uri WHERE id = :id")
    suspend fun updateTreeUri(id: Long, uri: String)

    @Query("DELETE FROM source_dir WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ReadingProgressDao {
    @Query("SELECT * FROM reading_progress WHERE bookId = :bookId")
    suspend fun get(bookId: Long): ReadingProgressEntity?

    @Query("SELECT * FROM reading_progress")
    fun observeAll(): Flow<List<ReadingProgressEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ReadingProgressEntity)

    @Query("DELETE FROM reading_progress WHERE bookId = :bookId")
    suspend fun delete(bookId: Long)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmark WHERE bookId = :bookId ORDER BY chapterIndex ASC, charOffset ASC")
    fun observeByBook(bookId: Long): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmark WHERE bookId = :bookId AND chapterIndex = :chapter AND charOffset = :offset LIMIT 1")
    suspend fun find(bookId: Long, chapter: Int, offset: Int): BookmarkEntity?

    @Insert
    suspend fun insert(entity: BookmarkEntity): Long

    @Query("DELETE FROM bookmark WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM note WHERE bookId = :bookId ORDER BY chapterIndex ASC, startOffset ASC")
    fun observeByBook(bookId: Long): Flow<List<NoteEntity>>

    @Query("SELECT * FROM note WHERE bookId = :bookId AND chapterIndex = :chapter")
    suspend fun byChapter(bookId: Long, chapter: Int): List<NoteEntity>

    @Insert
    suspend fun insert(entity: NoteEntity): Long

    @Query("UPDATE note SET content = :content, updatedAt = :time WHERE id = :id")
    suspend fun updateContent(id: Long, content: String?, time: Long)

    @Query("DELETE FROM note WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface BookTextDao {
    @Query("SELECT * FROM book_text WHERE bookId = :bookId")
    suspend fun get(bookId: Long): BookTextEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BookTextEntity)

    @Query("DELETE FROM book_text WHERE bookId = :bookId")
    suspend fun delete(bookId: Long)
}

@Dao
interface PageIndexDao {
    @Query("SELECT * FROM page_index WHERE bookId = :bookId AND layoutHash = :layoutHash")
    suspend fun get(bookId: Long, layoutHash: String): PageIndexEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PageIndexEntity)

    @Query("DELETE FROM page_index WHERE bookId = :bookId AND layoutHash <> :keepHash")
    suspend fun deleteOtherLayouts(bookId: Long, keepHash: String)

    @Query("DELETE FROM page_index WHERE bookId = :bookId")
    suspend fun deleteForBook(bookId: Long)
}

@Dao
interface SearchSessionDao {
    @Query("SELECT * FROM search_session WHERE bookId = :bookId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(bookId: Long, limit: Int): List<SearchSessionEntity>

    @Query("SELECT * FROM search_session WHERE bookId = :bookId ORDER BY createdAt DESC LIMIT 1")
    suspend fun latest(bookId: Long): SearchSessionEntity?

    @Insert
    suspend fun insert(entity: SearchSessionEntity): Long

    @Query("UPDATE search_session SET cursorIndex = :cursor WHERE id = :id")
    suspend fun updateCursor(id: Long, cursor: Int)

    @Query(
        "DELETE FROM search_session WHERE bookId = :bookId AND id NOT IN " +
            "(SELECT id FROM search_session WHERE bookId = :bookId ORDER BY createdAt DESC LIMIT :keep)"
    )
    suspend fun trimOld(bookId: Long, keep: Int)
}

@Dao
interface TocRuleDao {
    @Query("SELECT * FROM toc_rule WHERE bookId = :bookId OR bookId = -1 ORDER BY bookId DESC, id ASC")
    suspend fun forBook(bookId: Long): List<TocRuleEntity>

    @Query("SELECT COUNT(*) FROM toc_rule")
    suspend fun count(): Int

    @Insert
    suspend fun insert(entity: TocRuleEntity): Long

    @Query("UPDATE toc_rule SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM toc_rule WHERE id = :id")
    suspend fun delete(id: Long)
}
