package cn.edu.ustc.scheduler.feature.campus

import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.TamWorkItem
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class TamTaskTest {
    @Test fun missingDeadlineStaysUndatedAndRetainsReportDateAsEvidence() {
        val work = TamWorkItem("tam:weekly:1", "助教周汇报", "合成课程", "汇报日：2026-10-12")
        val task = CampusRepository.tamTask(work, 123L)
        assertEquals(0L, task.dueAt)
        assertFalse(task.completed)
        assertTrue(task.notes.contains("汇报日：2026-10-12"))
        assertTrue(task.notes.contains("系统未提供明确截止时间"))
        assertEquals("助教管理 · 合成课程", task.source)
        assertEquals("tam:weekly:1", CampusRepository.tamKey(work.id))
    }

    @Test fun datedNoticeUsesBeijingTimeAndNormalReminderTask() {
        val due = LocalDateTime.of(2026, 10, 20, 18, 0)
        val task = CampusRepository.tamTask(TamWorkItem("tam:notice:1", "提交总结", due = due), 456L)
        assertEquals(due.atZone(CAMPUS_ZONE).toInstant().toEpochMilli(), task.dueAt)
        assertEquals(456L, task.createdAt)
        assertEquals("助教管理", task.source)
    }

    @Test fun submittedReportCarriesCompletionIntoExistingTask() {
        val task = CampusRepository.tamTask(TamWorkItem("tam:weekly:1", "助教周汇报", done = true), 789L)
        assertTrue(task.completed)
        assertEquals(789L, task.completedAt)
    }

    @Test fun withdrawnReportReopensOnceAndKeepsLaterManualCompletion() {
        val submitted = TamWorkItem("tam:weekly:1", "助教周汇报", done = true)
        val withdrawn = submitted.copy(done = false, resubmissionRequired = true)
        assertTrue(CampusRepository.tamShouldReopen(withdrawn, submitted))
        assertFalse(CampusRepository.tamShouldReopen(withdrawn, null))
        assertFalse(CampusRepository.tamShouldReopen(withdrawn, withdrawn))
        assertFalse(CampusRepository.tamShouldReopen(submitted, withdrawn))
        assertFalse(CampusRepository.tamShouldReopen(submitted.copy(done = false), submitted))
    }
}
