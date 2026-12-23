package com.yunchong.reader.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionQueryTest {

    @Test
    fun collapsesNewlinesTabsAndFullWidthSpaces() {
        val raw = "  他抬起头，\n\t看向\r\n远方。\u3000\u3000云虫阅读器  "
        assertEquals("他抬起头， 看向 远方。 云虫阅读器", SelectionQuery.normalize(raw))
    }

    @Test
    fun keepsSingleWordUntouched() {
        assertEquals("云虫阅读器", SelectionQuery.normalize("云虫阅读器"))
        assertEquals("", SelectionQuery.normalize("   \n\t "))
    }

    @Test
    fun longSelectionIsCappedAndCutAtSentenceEnd() {
        val raw = "甲".repeat(80) + "。" + "乙".repeat(300)
        val query = SelectionQuery.normalize(raw)
        assertTrue(query.length <= SelectionQuery.MAX_LENGTH)
        assertTrue(query.endsWith("。"))
        assertTrue(query.startsWith("甲".repeat(80)))
    }

    @Test
    fun longSelectionWithoutPunctuationIsStillCapped() {
        val query = SelectionQuery.normalize("字".repeat(500))
        assertEquals(SelectionQuery.MAX_LENGTH, query.length)
        assertFalse(query.isBlank())
    }
}
