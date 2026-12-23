package com.yunchong.reader.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BookshelfEntity::class,
        BookEntity::class,
        ReadingProgressEntity::class,
        BookmarkEntity::class,
        NoteEntity::class,
        BookTextEntity::class,
        PageIndexEntity::class,
        SearchSessionEntity::class,
        TocRuleEntity::class,
        SourceDirEntity::class
    ],
    version = 5,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class ReaderDatabase : RoomDatabase() {

    abstract fun bookshelfDao(): BookshelfDao
    abstract fun bookDao(): BookDao
    abstract fun readingProgressDao(): ReadingProgressDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun noteDao(): NoteDao
    abstract fun bookTextDao(): BookTextDao
    abstract fun pageIndexDao(): PageIndexDao
    abstract fun searchSessionDao(): SearchSessionDao
    abstract fun tocRuleDao(): TocRuleDao
    abstract fun sourceDirDao(): SourceDirDao

    companion object {
        private const val NAME = "reader.db"

        /** v1 → v2：加源目录表，以及 book 的来源字段。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE book ADD COLUMN sourceDirId INTEGER")
                db.execSQL("ALTER TABLE book ADD COLUMN sourcePath TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS source_dir (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "treeUri TEXT NOT NULL, " +
                        "name TEXT NOT NULL, " +
                        "addedAt INTEGER NOT NULL, " +
                        "lastScanAt INTEGER, " +
                        "bookCount INTEGER NOT NULL)"
                )
            }
        }

        /** v2 → v3：保留文件夹层级（book.groupName、source_dir.keepStructure）。 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE book ADD COLUMN groupName TEXT")
                db.execSQL(
                    "ALTER TABLE source_dir ADD COLUMN keepStructure INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /** v3 → v4：记录源文件指纹（大小 + 修改时间），供增量扫描判断是否变化。 */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE book ADD COLUMN sourceSize INTEGER")
                db.execSQL("ALTER TABLE book ADD COLUMN sourceLastModified INTEGER")
            }
        }

        /** v4 → v5：记录来源文档 URI，单文件导入也按「文件位置」判重（不再靠书名）。 */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE book ADD COLUMN sourceUri TEXT")
            }
        }

        @Volatile
        private var instance: ReaderDatabase? = null

        fun get(context: Context): ReaderDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ReaderDatabase::class.java,
                    NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
