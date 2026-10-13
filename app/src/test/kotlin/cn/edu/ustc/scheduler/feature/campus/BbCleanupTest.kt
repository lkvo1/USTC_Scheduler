package cn.edu.ustc.scheduler.feature.campus

import cn.edu.ustc.scheduler.campus.BbAssignment
import cn.edu.ustc.scheduler.campus.BbDueSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class BbCleanupTest {
    private val day = 86_400_000L
    private val synced = 1_791_900_000_000L
    private val known = setOf("_1_1", "_2_1")

    private fun removable(key: String, completed: Boolean = false, dueAt: Long = synced + day) =
        BbCleanup.removable(key, completed, dueAt, known, synced)

    @Test fun missingOpenTaskInsideTheWindowIsRemoved() {
        // Last year's assignment imported with this year's date, or a copied one still hidden.
        assertTrue(removable("bb:_9_1"))
        assertTrue(removable("bb:_9_1", dueAt = synced - 6 * day))
        assertTrue(removable("bb:_9_1", dueAt = synced + 59 * day))
        // Undated and gone from BB.
        assertTrue(removable("bb:_9_1", dueAt = 0))
    }

    @Test fun assignmentsBbStillShowsStay() {
        assertFalse(removable("bb:_1_1"))
        assertFalse(removable("bb:_2_1", dueAt = 0))
    }

    @Test fun listRowSaysWhereTheDeadlineCameFrom() {
        val hw5 = BbAssignment("_4_1", "t", "HW5", "图论", LocalDateTime.of(2026, 10, 19, 7, 49), false, BbDueSource.TEXT)
        assertEquals("图论 · 截止 10月19日 07:49 · 说明识别 · 未提交", bbDetail(hw5))
        assertEquals("截止时间待确认 · 未写时间", bbDetail(hw5.copy(course = "", due = null, submitted = null, dueSource = BbDueSource.NONE)))
    }

    @Test fun historyAndOtherSourcesStay() {
        assertFalse(removable("bb:_9_1", completed = true))
        // Older deadlines are outside what the sync read; they may be real past work.
        assertFalse(removable("bb:_9_1", dueAt = synced - 8 * day))
        assertFalse(removable("bb:_9_1", dueAt = synced + 61 * day))
        assertFalse(removable("tam:notice:1"))
        assertFalse(removable("_9_1"))
    }
}
