package com.yunchong.reader.core.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanPlannerTest {

    private fun doc(path: String, size: Long = 100, mtime: Long = 1000, title: String = path) =
        ScannedDoc(path, size, mtime, title)

    private fun book(path: String, id: Long = 1, size: Long? = 100, mtime: Long? = 1000) =
        IndexedBook(path, id, size, mtime)

    @Test
    fun `new file is imported and path present in shelf is not missing`() {
        val plan = ScanPlanner.plan(listOf(doc("a.txt")), emptyList())
        assertEquals(ScanAction.IMPORT_NEW, plan.items.single().action)
        assertTrue(plan.missingPaths.isEmpty())
    }

    @Test
    fun `same size and mtime is unchanged and carries book id`() {
        val plan = ScanPlanner.plan(listOf(doc("a.txt")), listOf(book("a.txt", id = 7)))
        val item = plan.items.single()
        assertEquals(ScanAction.UNCHANGED, item.action)
        assertEquals(7L, item.bookId)
    }

    @Test
    fun `changed size is update`() {
        val plan = ScanPlanner.plan(listOf(doc("a.txt", size = 101)), listOf(book("a.txt")))
        assertEquals(ScanAction.UPDATE_CHANGED, plan.items.single().action)
    }

    @Test
    fun `changed mtime with same size is update`() {
        val plan = ScanPlanner.plan(listOf(doc("a.txt", mtime = 2000)), listOf(book("a.txt")))
        assertEquals(ScanAction.UPDATE_CHANGED, plan.items.single().action)
    }

    @Test
    fun `unknown mtime falls back to size only`() {
        val same = ScanPlanner.plan(listOf(doc("a.txt", mtime = 0)), listOf(book("a.txt")))
        assertEquals(ScanAction.UNCHANGED, same.items.single().action)

        val changed = ScanPlanner.plan(
            listOf(doc("a.txt", size = 101, mtime = 0)),
            listOf(book("a.txt"))
        )
        assertEquals(ScanAction.UPDATE_CHANGED, changed.items.single().action)

        val storedUnknown = ScanPlanner.plan(
            listOf(doc("a.txt", mtime = 5000)),
            listOf(book("a.txt", mtime = 0))
        )
        assertEquals(ScanAction.UNCHANGED, storedUnknown.items.single().action)
    }

    @Test
    fun `legacy book without fingerprint is seeded not re-read`() {
        val plan = ScanPlanner.plan(
            listOf(doc("a.txt", size = 999, mtime = 9999)),
            listOf(book("a.txt", id = 3, size = null, mtime = null))
        )
        val item = plan.items.single()
        assertEquals(ScanAction.SEED_INDEX, item.action)
        assertEquals(3L, item.bookId)
    }

    @Test
    fun `same title and size at another path is new - dedupe is by path only`() {
        val plan = ScanPlanner.plan(
            listOf(doc("dir2/01.txt", size = 100, title = "01")),
            listOf(book("dir1/01.txt", id = 9, size = 100, mtime = 1000))
        )
        assertEquals(ScanAction.IMPORT_NEW, plan.items.single().action)
    }

    @Test
    fun `identical looking files in different folders are both imported`() {
        val plan = ScanPlanner.plan(
            listOf(
                doc("a/10.txt", size = 100, mtime = 1000, title = "10"),
                doc("b/10.txt", size = 100, mtime = 1000, title = "10")
            ),
            emptyList()
        )
        assertEquals(2, plan.count(ScanAction.IMPORT_NEW))
    }

    @Test
    fun `book present in shelf but absent from source is reported missing and kept`() {
        val plan = ScanPlanner.plan(
            listOf(doc("kept.txt")),
            listOf(book("kept.txt"), book("gone.txt", id = 2))
        )
        assertEquals(listOf("gone.txt"), plan.missingPaths)
        assertEquals(ScanAction.UNCHANGED, plan.items.single().action)
    }

    @Test
    fun `counts and toProcess aggregate actions`() {
        val plan = ScanPlanner.plan(
            listOf(
                doc("new1.txt"),
                doc("new2.txt"),
                doc("same.txt"),
                doc("changed.txt", mtime = 5555),
                doc("seed.txt"),
                doc("dup.txt", title = "dup")
            ),
            listOf(
                book("same.txt", id = 1),
                book("changed.txt", id = 2),
                book("seed.txt", id = 3, size = null, mtime = null),
                book("missing.txt", id = 4)
            )
        )
        assertEquals(3, plan.count(ScanAction.IMPORT_NEW))
        assertEquals(1, plan.count(ScanAction.UPDATE_CHANGED))
        assertEquals(1, plan.count(ScanAction.UNCHANGED))
        assertEquals(1, plan.count(ScanAction.SEED_INDEX))
        assertEquals(4, plan.toProcess.size)
        assertEquals(listOf("missing.txt"), plan.missingPaths)
        // 输入顺序保持不变，方便按文件名顺序逐个处理
        assertEquals(
            listOf("new1.txt", "new2.txt", "same.txt", "changed.txt", "seed.txt", "dup.txt"),
            plan.items.map { it.doc.relativePath }
        )
    }
}
