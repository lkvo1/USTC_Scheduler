package cn.edu.ustc.scheduler.feature.home

import cn.edu.ustc.scheduler.DailyPlanner
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.DayLayout
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.Intensity
import cn.edu.ustc.scheduler.campus.SemesterInfo
import cn.edu.ustc.scheduler.campus.Urgency
import cn.edu.ustc.scheduler.campus.isSpan
import cn.edu.ustc.scheduler.feature.campus.SecondClassTasks
import cn.edu.ustc.scheduler.feature.campus.ExamTasks
import cn.edu.ustc.scheduler.feature.campus.CampusTaskMatch
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class EntryKind { COURSE, EXAM, ACTIVITY, DEADLINE, ANNOUNCEMENT }

enum class EntryStatus { PAST, ONGOING, UPCOMING, OVERDUE, DONE }

/** One row on the home timeline: a class, an exam, a second-classroom activity or a deadline. */
data class TimelineEntry(
    val key: String,
    val kind: EntryKind,
    val title: String,
    val detail: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val status: EntryStatus,
    val urgency: Urgency,
    /** Set for deadlines that come from a task, so a tap can open it. */
    val taskId: String? = null,
    /** The parser guessed 23:59 because the text named a day but no time. */
    val tentativeTime: Boolean = false,
)

/** A pending task that is not due today; today's deadlines are already on the timeline. */
data class TodoItem(
    val taskId: String,
    val title: String,
    val source: String,
    val due: LocalDateTime,
    val urgency: Urgency,
    val overdue: Boolean,
    /** Ticked off today: it stays in the list, struck through, until the day ends. */
    val done: Boolean = false,
)

/** A pending task without a usable date; the user either sets a time or drops it. */
data class ConfirmItem(
    val taskId: String,
    val title: String,
    val source: String,
    val text: String,
    val note: String,
)

/** Everything the home page shows, computed from tasks and the campus snapshot. */
data class HomeState(
    val today: LocalDate,
    val dateLine: String,
    /** "10月21日 周三", the header's large line. */
    val dayTitle: String,
    /** Teaching week from the campus sync, or null before it is known. */
    val week: Int?,
    val headline: String,
    val next: String?,
    /** The class or deadline in progress, else the next one today; the header leads with it. */
    val nextEntry: TimelineEntry?,
    val courseCount: Int,
    val dueCount: Int,
    val confirmCount: Int,
    val confirms: List<ConfirmItem>,
    val spans: List<TimelineEntry>,
    val timeline: List<TimelineEntry>,
    /** Where the "now" line goes: before timeline[nowIndex], or after the last row when equal to its size. */
    val nowIndex: Int,
    val todos: List<TodoItem>,
    val todoTotal: Int,
    val tomorrow: List<TimelineEntry>,
    val tomorrowLine: String,
    /** From 18:00 tomorrow's items are listed; before that they fold into one line. */
    val tomorrowExpanded: Boolean,
    val loggedIn: Boolean,
    /** No tasks at all, so the page offers the example import. */
    val noTasks: Boolean,
    /** Past-deadline wording says when it was due rather than "已逾期" (docs/modules/wellbeing.md). */
    val gentleOverdue: Boolean = false,
)

/**
 * Builds [HomeState]. Pure JVM so the summary wording and grouping are unit tested; see
 * docs/modules/home-and-daily-plan.md for the layout this feeds.
 */
object HomeModel {
    const val MAX_CONFIRMS = 3
    const val MAX_TODOS = 5
    const val MAX_TOMORROW = 5
    private const val EVENING_HOUR = 18
    // RuleParser adds this note when a text names a day but no time and 23:59 is assumed.
    private const val TENTATIVE_NOTE = "原文未给具体时刻"
    private val DATE_LINE = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)
    private const val DAY_MILLIS = 86_400_000L
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    fun build(
        tasks: List<Task>,
        campus: List<CampusEvent>,
        semester: SemesterInfo?,
        loggedIn: Boolean,
        now: LocalDateTime,
        zone: ZoneId = CAMPUS_ZONE,
        gentleOverdue: Boolean = false,
    ): HomeState {
        val today = now.toLocalDate()
        val tomorrowDate = today.plusDays(1)
        val nowMillis = now.atZone(zone).toInstant().toEpochMilli()
        fun dueOf(task: Task): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(task.dueAt), zone)

        val todayCampus = campus.filter { DayLayout.occursOn(it, today) }
        val spans = todayCampus.filter { it.isSpan() }.map { campusEntry(it, now) }
        val timed = todayCampus.filterNot { it.isSpan() }.map { campusEntry(it, now) }
        // An exam already on the timeline as an exam is not repeated as its task's deadline.
        fun deadlineShown(task: Task): Boolean {
            val due = dueOf(task)
            return !ExamTasks.covered(task, due, campus) && !SecondClassTasks.covered(task, due, campus)
                && CampusTaskMatch.event(task.title, due, campus) == null
        }
        val todayDeadlines = tasks.filter { it.dueAt > 0 && dueOf(it).toLocalDate() == today && deadlineShown(it) }.map { deadlineEntry(it, dueOf(it), now) }
        val timeline = (timed + todayDeadlines).sortedWith(compareBy<TimelineEntry>({ it.start }, { it.kind != EntryKind.DEADLINE }, { it.title }))
        val nowIndex = timeline.indexOfFirst { it.start.isAfter(now) }.let { if (it < 0) timeline.size else it }

        val startOfToday = today.atStartOfDay(zone).toInstant().toEpochMilli()
        // A past exam is not overdue work; the next sync marks its task done.
        val pending = DailyPlanner.sorted(tasks, nowMillis).filterNot { it.source == ExamTasks.SOURCE && it.dueAt in 1L until startOfToday }
        val undated = pending.filter { it.dueAt <= 0 }.sortedByDescending { it.createdAt }
        val overdueEarlier = pending.count { it.dueAt in 1L until startOfToday }
        val laterTodos = pending.filter { it.dueAt > 0 && dueOf(it).toLocalDate() != today }
        // Done today and not due today (today's deadlines already stay on the timeline as done).
        val doneToday = tasks.filter {
            it.completed && it.completedAt in startOfToday until startOfToday + DAY_MILLIS && it.dueAt > 0 && dueOf(it).toLocalDate() != today
        }.sortedBy { it.dueAt }

        val courseCount = timed.count { it.kind == EntryKind.COURSE }
        val examCount = timed.count { it.kind == EntryKind.EXAM }
        val activityCount = timed.count { it.kind == EntryKind.ACTIVITY }
        val dueCount = todayDeadlines.count { it.status != EntryStatus.DONE }

        val tomorrowCampus = campus.filter { DayLayout.occursOn(it, tomorrowDate) && !it.isSpan() }.map { campusEntry(it, now) }
        val tomorrowDeadlines = pending.filter { it.dueAt > 0 && dueOf(it).toLocalDate() == tomorrowDate && deadlineShown(it) }.map { deadlineEntry(it, dueOf(it), now) }
        val tomorrow = (tomorrowCampus + tomorrowDeadlines).sortedBy { it.start }

        val week = semester?.weekOf(today)
        return HomeState(
            today = today,
            dateLine = today.format(DATE_LINE) + (week?.let { " · 第${it}周" } ?: ""),
            dayTitle = today.format(DATE_LINE),
            week = week,
            headline = headline(courseCount, examCount, activityCount, dueCount, overdueEarlier, gentleOverdue),
            next = nextLine(timeline),
            nextEntry = timeline.firstOrNull { it.status == EntryStatus.ONGOING } ?: timeline.firstOrNull { it.status == EntryStatus.UPCOMING },
            courseCount = courseCount + examCount,
            dueCount = dueCount,
            confirmCount = undated.size,
            confirms = undated.take(MAX_CONFIRMS).map { confirmItem(it) },
            spans = spans,
            timeline = timeline,
            nowIndex = nowIndex,
            todos = laterTodos.take(MAX_TODOS).map { todoItem(it, dueOf(it), now) } +
                doneToday.map { todoItem(it, dueOf(it), now).copy(overdue = false, done = true) },
            todoTotal = laterTodos.size,
            tomorrow = tomorrow.take(MAX_TOMORROW),
            tomorrowLine = tomorrowLine(tomorrowCampus, tomorrowDeadlines.size),
            tomorrowExpanded = now.hour >= EVENING_HOUR,
            loggedIn = loggedIn,
            noTasks = tasks.isEmpty(),
            gentleOverdue = gentleOverdue,
        )
    }

    /** "3 节课，2 项截止，1 项已逾期"; the short summary shown on the home page. */
    fun headline(courses: Int, exams: Int, activities: Int, due: Int, overdue: Int, gentleOverdue: Boolean = false): String {
        val parts = listOfNotNull(
            exams.takeIf { it > 0 }?.let { "$it 场考试" },
            courses.takeIf { it > 0 }?.let { "$it 节课" },
            activities.takeIf { it > 0 }?.let { "$it 项第二课堂" },
            due.takeIf { it > 0 }?.let { "$it 项截止" },
            overdue.takeIf { it > 0 }?.let { if (gentleOverdue) Overdue.count(it) else "$it 项已逾期" },
        )
        return if (parts.isEmpty()) "今天没有课程和截止" else parts.joinToString("，")
    }

    private fun nextLine(timeline: List<TimelineEntry>): String? {
        val ongoing = timeline.firstOrNull { it.status == EntryStatus.ONGOING }
        if (ongoing != null) return "进行中：${ongoing.title}，${ongoing.end.format(TIME)} 结束"
        val upcoming = timeline.firstOrNull { it.status == EntryStatus.UPCOMING }
        if (upcoming != null) {
            val what = if (upcoming.kind == EntryKind.DEADLINE) "${upcoming.title} 截止" else upcoming.title
            val where = upcoming.detail.takeIf { upcoming.kind != EntryKind.DEADLINE && it.isNotBlank() }
            return "接下来 ${upcoming.start.format(TIME)} " + listOfNotNull(what, where).joinToString(" · ")
        }
        return if (timeline.isEmpty()) null else "今天的安排都结束了"
    }

    private fun tomorrowLine(campus: List<TimelineEntry>, deadlines: Int): String {
        val parts = listOfNotNull(
            campus.count { it.kind == EntryKind.EXAM }.takeIf { it > 0 }?.let { "$it 场考试" },
            campus.count { it.kind == EntryKind.COURSE }.takeIf { it > 0 }?.let { "$it 节课" },
            campus.count { it.kind == EntryKind.ACTIVITY }.takeIf { it > 0 }?.let { "$it 项第二课堂" },
            deadlines.takeIf { it > 0 }?.let { "$it 项截止" },
        )
        return if (parts.isEmpty()) "明天没有课程和截止" else "明天：" + parts.joinToString(" · ")
    }

    private fun campusEntry(event: CampusEvent, now: LocalDateTime): TimelineEntry {
        val kind = when (event.kind) {
            EventKind.COURSE -> EntryKind.COURSE
            EventKind.EXAM -> EntryKind.EXAM
            EventKind.SECOND_CLASS -> EntryKind.ACTIVITY
            EventKind.DEADLINE -> EntryKind.DEADLINE
            EventKind.ANNOUNCEMENT -> EntryKind.ANNOUNCEMENT
        }
        val status = when {
            kind == EntryKind.ANNOUNCEMENT -> EntryStatus.PAST
            kind == EntryKind.DEADLINE && event.done -> EntryStatus.DONE
            kind == EntryKind.DEADLINE -> if (event.end.isAfter(now)) EntryStatus.UPCOMING else EntryStatus.OVERDUE
            !event.end.isAfter(now) -> EntryStatus.PAST
            !event.start.isAfter(now) -> EntryStatus.ONGOING
            else -> EntryStatus.UPCOMING
        }
        val label = when (kind) { EntryKind.ACTIVITY -> "第二课堂"; EntryKind.ANNOUNCEMENT -> "BB 公告"; else -> "" }
        val detail = listOf(label, event.location).filter(String::isNotBlank).joinToString(" · ")
        return TimelineEntry(event.id, kind, event.title, detail, event.start, event.end, status, Intensity.of(event, now))
    }

    private fun deadlineEntry(task: Task, due: LocalDateTime, now: LocalDateTime): TimelineEntry {
        val status = when {
            task.completed -> EntryStatus.DONE
            due.isAfter(now) -> EntryStatus.UPCOMING
            else -> EntryStatus.OVERDUE
        }
        val event = CampusEvent("task:" + task.id, EventKind.DEADLINE, task.title, due, due, done = task.completed)
        return TimelineEntry(
            key = event.id,
            kind = EntryKind.DEADLINE,
            title = task.title,
            detail = task.source.orEmpty().ifBlank { "手动记录" },
            start = due,
            end = due,
            status = status,
            urgency = Intensity.of(event, now),
            taskId = task.id,
            tentativeTime = task.notes.orEmpty().contains(TENTATIVE_NOTE),
        )
    }

    private fun todoItem(task: Task, due: LocalDateTime, now: LocalDateTime): TodoItem {
        val event = CampusEvent("task:" + task.id, EventKind.DEADLINE, task.title, due, due)
        return TodoItem(task.id, task.title, task.source.orEmpty().ifBlank { "手动记录" }, due, Intensity.of(event, now), !due.isAfter(now))
    }

    private fun confirmItem(task: Task): ConfirmItem {
        val raw = task.originalText.orEmpty().ifBlank { task.title }.replace(Regex("\\s+"), " ").trim()
        val text = if (raw.length > 60) raw.take(59) + "…" else raw
        val note = task.notes.orEmpty().split('；', '\n').map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "原文里没有读到日期"
        return ConfirmItem(task.id, task.title, task.source.orEmpty().ifBlank { "手动记录" }, text, note)
    }
}
