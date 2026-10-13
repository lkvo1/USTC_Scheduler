package cn.edu.ustc.scheduler.feature.campus

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ExamTasksTest {
    private val start = LocalDateTime.of(2026, 11, 12, 8, 30)
    private val exam = CampusEvent(
        "exam:CS1001.01:算法基础:期末考试", EventKind.EXAM, "算法基础（期末考试）",
        start, start.plusHours(2), "3C201 · 第三教学楼 · 东区", "期末考试",
    )
    private fun millis(t: LocalDateTime) = t.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()

    @Test fun upcomingExamBecomesAnOpenTaskDueAtTheStart() {
        val task = ExamTasks.task(exam, millis(start.minusDays(3)))
        assertEquals("考试：算法基础（期末考试）", task.title)
        assertEquals(ExamTasks.SOURCE, task.source)
        assertEquals(millis(start), task.dueAt)
        assertFalse(task.completed)
        assertEquals("来自教务系统的考试安排：11月12日 周四 08:30-10:30；地点：3C201 · 第三教学楼 · 东区；考试时间或考场有变化时，下次同步会更新", task.notes)
        assertTrue(task.originalText.contains("期末考试"))
    }

    @Test fun finishedExamIsCompleted() {
        assertTrue(ExamTasks.task(exam, millis(start.plusHours(2))).completed)
        assertFalse(ExamTasks.task(exam, millis(start.plusHours(1))).completed)
    }

    @Test fun singleTimeExamShowsOneTime() {
        assertEquals("11月12日 周四 08:30", ExamTasks.timeRange(exam.copy(end = start)))
    }

    @Test fun onlyTheSameExamCoversItsTask() {
        val task = ExamTasks.task(exam, 0)
        assertTrue(ExamTasks.covered(task, start, listOf(exam)))
        assertFalse(ExamTasks.covered(task, start, emptyList()))
        // A timetable block named like an exam is not from the exam page.
        assertFalse(ExamTasks.covered(task, start, listOf(exam.copy(id = "course:x"))))
        assertFalse(ExamTasks.covered(task, start.plusHours(1), listOf(exam)))
        val other = Task().apply { source = "QQ · 课程群"; dueAt = millis(start) }
        assertFalse(ExamTasks.covered(other, start, listOf(exam)))
    }

    @Test fun removesOnlyOpenExamTasksThePageDropped() {
        val current = setOf(exam.id)
        assertTrue(ExamTasks.removable("exam:GONE:课程:期末考试", completed = false, current = current))
        assertFalse(ExamTasks.removable("exam:GONE:课程:期末考试", completed = true, current = current))
        assertFalse(ExamTasks.removable(exam.id, completed = false, current = current))
        assertFalse(ExamTasks.removable("bb:_1_1", completed = false, current = current))
    }

    @Test fun taskEventsSkipCoveredExams() {
        val tasks = listOf(ExamTasks.task(exam, 0), Task().apply { title = "作业"; dueAt = millis(start) })
        assertEquals(listOf("作业"), CampusRepository.taskEvents(tasks, listOf(exam)).map { it.title })
        assertEquals(2, CampusRepository.taskEvents(tasks).size)
    }
}
