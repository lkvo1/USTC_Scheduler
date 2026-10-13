package cn.edu.ustc.scheduler.feature.campus

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.Exam
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Exams from the EAMS exam page become tasks keyed by [Exam.key] and due at the start, so they get
 * the app reminder, the system calendar and a place in 待办. Where the campus exam itself is on
 * screen (home timeline, calendar), its task is left out so the exam is not listed twice.
 */
object ExamTasks {
    const val SOURCE = "教务 · 考试"
    private val DAY = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    fun isExamEvent(event: CampusEvent): Boolean = event.kind == EventKind.EXAM && event.id.startsWith(Exam.KEY_PREFIX)

    /** "11月12日 周四 08:30-10:30"; a single time when the page gave no end. */
    fun timeRange(event: CampusEvent): String =
        event.start.format(DAY) + " " + event.start.format(TIME) +
            (if (event.end.isAfter(event.start)) "-" + event.end.format(TIME) else "")

    fun task(event: CampusEvent, now: Long): Task = Task().apply {
        val range = timeRange(event)
        title = "考试：" + event.title
        source = SOURCE
        originalText = listOf(event.title, range, event.location, event.detail).filter { it.isNotBlank() }.joinToString("\n")
        notes = listOf(
            "来自教务系统的考试安排：$range",
            event.location.takeIf { it.isNotBlank() }?.let { "地点：$it" },
            "考试时间或考场有变化时，下次同步会更新",
        ).filterNotNull().joinToString("；")
        dueAt = event.start.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
        createdAt = now
        // An exam that is over needs no reminder; a later sync completes one imported earlier.
        if (!event.end.isAfter(LocalDateTime.ofInstant(Instant.ofEpochMilli(now), CAMPUS_ZONE))) {
            completed = true
            completedAt = now
        }
    }

    /** Whether [task] is the task of an exam that [campus] already shows at [due]. */
    fun covered(task: Task, due: LocalDateTime, campus: List<CampusEvent>): Boolean =
        task.source == SOURCE && campus.any { isExamEvent(it) && it.start == due }

    /** Exam tasks to drop after a successful exam sync: open ones the page no longer lists. */
    fun removable(key: String, completed: Boolean, current: Set<String>): Boolean =
        key.startsWith(Exam.KEY_PREFIX) && !completed && key !in current
}
