package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.DayLayout
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.isSpan
import cn.edu.ustc.scheduler.feature.campus.SecondClassTasks
import cn.edu.ustc.scheduler.feature.campus.ExamTasks
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What one day holds. [score] is a weighted count, not a measurement of stress. */
data class DayLoad(
    val date: LocalDate,
    val courses: Int = 0,
    val exams: Int = 0,
    val deadlines: Int = 0,
    val activities: Int = 0,
) {
    val score: Int get() = exams * LoadModel.EXAM_WEIGHT + deadlines * LoadModel.DEADLINE_WEIGHT + courses + activities

    /** "1 场考试、2 项截止、3 节课". */
    fun parts(): String = listOfNotNull(
        exams.takeIf { it > 0 }?.let { "$it 场考试" },
        deadlines.takeIf { it > 0 }?.let { "$it 项截止" },
        courses.takeIf { it > 0 }?.let { "$it 节课" },
        activities.takeIf { it > 0 }?.let { "$it 项第二课堂" },
    ).joinToString("、")
}

/** The home page's 本周 card: Monday to Sunday, compared only with the user's own recent weeks. */
data class WeekLoad(
    val days: List<DayLoad>,
    val today: LocalDate,
    val total: Int,
    /** Median of the last four weeks; null until four whole weeks of data exist. */
    val usual: Double?,
    val busy: Boolean,
    val line: String,
    val suggestion: String?,
)

object LoadModel {
    const val EXAM_WEIGHT = 3
    const val DEADLINE_WEIGHT = 2
    const val BUSY_RATIO = 1.5
    const val LIGHT_RATIO = 0.5
    const val HISTORY_WEEKS = 4
    private val EVENING_START: LocalTime = LocalTime.of(19, 0)
    private val EVENING_END: LocalTime = LocalTime.of(21, 30)
    private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.CHINA)

    fun weekday(date: LocalDate): String = date.format(WEEKDAY)

    fun day(date: LocalDate, tasks: List<Task>, campus: List<CampusEvent>, zone: ZoneId = CAMPUS_ZONE): DayLoad {
        val timed = campus.filter { DayLayout.occursOn(it, date) && !it.isSpan() }
        var exams = timed.count { it.kind == EventKind.EXAM }
        var deadlines = timed.count { it.kind == EventKind.DEADLINE }
        for (task in tasks) {
            // First steps are part of a task already counted.
            if (task.dueAt <= 0 || task.source == FirstStep.SOURCE) continue
            val due = LocalDateTime.ofInstant(Instant.ofEpochMilli(task.dueAt), zone)
            if (due.toLocalDate() != date || ExamTasks.covered(task, due, campus) || SecondClassTasks.covered(task, due, campus)) continue
            if (task.source == ExamTasks.SOURCE) exams++ else deadlines++
        }
        return DayLoad(
            date = date,
            courses = timed.count { it.kind == EventKind.COURSE },
            exams = exams,
            deadlines = deadlines,
            activities = timed.count { it.kind == EventKind.SECOND_CLASS },
        )
    }

    /**
     * [dataSince]: the first day the app has complete data for (the later of the semester's first
     * Monday and the first task). Weeks starting before it do not count toward [WeekLoad.usual].
     */
    fun week(
        tasks: List<Task>,
        campus: List<CampusEvent>,
        now: LocalDateTime,
        dataSince: LocalDate?,
        zone: ZoneId = CAMPUS_ZONE,
    ): WeekLoad {
        val today = now.toLocalDate()
        val monday = today.with(DayOfWeek.MONDAY)
        val days = (0L until 7L).map { day(monday.plusDays(it), tasks, campus, zone) }
        val total = days.sumOf { it.score }
        val history = (1L..HISTORY_WEEKS.toLong()).map { monday.minusWeeks(it) }
            .filter { start -> dataSince != null && !start.isBefore(dataSince) }
        val usual = if (history.size == HISTORY_WEEKS) {
            median(history.map { start -> (0L until 7L).sumOf { day(start.plusDays(it), tasks, campus, zone).score } })
        } else {
            null
        }
        val busiest = days.maxByOrNull { it.score }?.takeIf { it.score > 0 }
        val busy = usual != null && usual > 0 && total >= usual * BUSY_RATIO
        val line = when {
            total == 0 -> "这周没有课程和截止"
            busy && busiest != null -> "这周比你平时忙，最满的是${weekday(busiest.date)}（${busiest.parts()}）"
            usual != null && usual > 0 && total <= usual * LIGHT_RATIO -> "这周比你平时轻松一些"
            else -> "本周 " + sum(days).parts() + (busiest?.let { "，最满的是${weekday(it.date)}" } ?: "")
        }
        val suggestion = if (busy && busiest != null) suggestion(busiest, tasks, campus, now, zone) else null
        return WeekLoad(days, today, total, usual, busy, line, suggestion)
    }

    /** "周一晚上没有课，可以先给“实验报告”开个头": a free evening before the busiest day. */
    private fun suggestion(busiest: DayLoad, tasks: List<Task>, campus: List<CampusEvent>, now: LocalDateTime, zone: ZoneId): String? {
        val today = now.toLocalDate()
        if (!busiest.date.isAfter(today)) return null
        val first = tasks.filter { it.dueAt > 0 && !it.completed && it.source != ExamTasks.SOURCE && it.source != FirstStep.SOURCE }
            .map { it to LocalDateTime.ofInstant(Instant.ofEpochMilli(it.dueAt), zone) }
            .filter { (_, due) -> due.toLocalDate() == busiest.date }
            .minByOrNull { (_, due) -> due }?.first ?: return null
        var d = today
        while (d.isBefore(busiest.date)) {
            val stillAhead = d != today || now.toLocalTime().isBefore(EVENING_START)
            if (stillAhead && eveningFree(d, campus)) {
                val name = if (d == today) "今晚" else weekday(d) + "晚上"
                return "${name}没有课，可以先给“${first.title}”开个头"
            }
            d = d.plusDays(1)
        }
        return null
    }

    private fun eveningFree(date: LocalDate, campus: List<CampusEvent>): Boolean {
        val from = date.atTime(EVENING_START)
        val to = date.atTime(EVENING_END)
        return campus.none { it.kind != EventKind.DEADLINE && !it.isSpan() && it.start.isBefore(to) && it.end.isAfter(from) }
    }

    private fun sum(days: List<DayLoad>) = DayLoad(
        date = days.first().date,
        courses = days.sumOf { it.courses },
        exams = days.sumOf { it.exams },
        deadlines = days.sumOf { it.deadlines },
        activities = days.sumOf { it.activities },
    )

    fun median(values: List<Int>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid].toDouble() else (sorted[mid - 1] + sorted[mid]) / 2.0
    }
}
