package cn.edu.ustc.scheduler.feature.schedule

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.Intensity
import cn.edu.ustc.scheduler.campus.Urgency
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The three list filters; labels are also what the device UI checks tap. */
enum class TaskFilter(val label: String) { PENDING("待完成"), DONE("已完成"), ALL("全部") }

/** One task row in the 清单 view. */
data class TaskItem(
    val id: String,
    val title: String,
    val source: String,
    val done: Boolean,
    val urgency: Urgency,
    val overdue: Boolean,
    /** "今天 18:00", "明天 09:45", "周三 23:59", "已逾期 · 10月11日 12:00" (gently: "昨天 12:00 截止"), "截止时间待确认"… */
    val label: String,
)

data class TaskGroup(val title: String, val items: List<TaskItem>)

/**
 * Groups tasks by when they are due. Pure JVM so the grouping and labels are unit tested. With
 * [groups]' gentleOverdue the 已逾期 group is titled 过了截止 and says when each task was due.
 */
object ScheduleModel {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val WEEKDAY_TIME = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.CHINA)
    private val DATE_TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)
    private val DATE = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)

    fun groups(
        tasks: List<Task>,
        filter: TaskFilter,
        now: LocalDateTime,
        zone: ZoneId = CAMPUS_ZONE,
        gentleOverdue: Boolean = false,
    ): List<TaskGroup> {
        val today = now.toLocalDate()
        fun due(task: Task) = LocalDateTime.ofInstant(Instant.ofEpochMilli(task.dueAt), zone)
        val pending = tasks.filter { !it.completed }
            .sortedWith(compareBy<Task>({ if (it.dueAt > 0) it.dueAt else Long.MAX_VALUE }, { it.priority.coerceIn(1, 3) }, { it.createdAt }))
        val buckets = linkedMapOf<String, MutableList<TaskItem>>(
            "已逾期" to ArrayList(), "今天" to ArrayList(), "明天" to ArrayList(),
            "7 天内" to ArrayList(), "以后" to ArrayList(), "日期待确认" to ArrayList(),
        )
        if (filter != TaskFilter.DONE) {
            for (task in pending) {
                if (task.dueAt <= 0) {
                    buckets.getValue("日期待确认") += item(task, null, now, today, gentleOverdue = gentleOverdue)
                    continue
                }
                val d = due(task)
                val day = d.toLocalDate()
                val bucket = when {
                    !d.isAfter(now) -> "已逾期"
                    day == today -> "今天"
                    day == today.plusDays(1) -> "明天"
                    day.isBefore(today.plusDays(7)) -> "7 天内"
                    else -> "以后"
                }
                buckets.getValue(bucket) += item(task, d, now, today, gentleOverdue = gentleOverdue)
            }
        }
        val groups = buckets.map { (title, items) ->
            TaskGroup(if (gentleOverdue && title == "已逾期") Overdue.GROUP_TITLE else title, items)
        }.toMutableList()
        if (filter != TaskFilter.PENDING) {
            val done = tasks.filter { it.completed }
                .sortedByDescending { if (it.completedAt > 0) it.completedAt else it.createdAt }
                .map { task -> item(task, if (task.dueAt > 0) due(task) else null, now, today, completedAt = task.completedAt, zone = zone) }
            groups += TaskGroup("已完成", done)
        }
        return groups.filter { it.items.isNotEmpty() }
    }

    private fun item(
        task: Task,
        due: LocalDateTime?,
        now: LocalDateTime,
        today: LocalDate,
        completedAt: Long = 0,
        zone: ZoneId = CAMPUS_ZONE,
        gentleOverdue: Boolean = false,
    ): TaskItem {
        val overdue = !task.completed && due != null && !due.isAfter(now)
        val urgency = when {
            task.completed || due == null -> Urgency.CALM
            else -> Intensity.of(CampusEvent("task:" + task.id, EventKind.DEADLINE, task.title, due, due), now)
        }
        val label = when {
            task.completed && completedAt > 0 -> "完成于 " + LocalDateTime.ofInstant(Instant.ofEpochMilli(completedAt), zone).format(DATE)
            due == null -> "截止时间待确认"
            overdue && gentleOverdue -> Overdue.label(due, today)
            overdue -> "已逾期 · " + due.format(DATE_TIME)
            else -> dueLabel(due, today)
        }
        return TaskItem(task.id, task.title, task.source.orEmpty().ifBlank { "手动记录" }, task.completed, urgency, overdue, label)
    }

    fun dueLabel(due: LocalDateTime, today: LocalDate): String {
        val day = due.toLocalDate()
        return when {
            day == today -> "今天 " + due.format(TIME)
            day == today.plusDays(1) -> "明天 " + due.format(TIME)
            day.isAfter(today) && day.isBefore(today.plusDays(7)) -> due.format(WEEKDAY_TIME)
            else -> due.format(DATE_TIME)
        }
    }
}
