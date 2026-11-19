package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.feature.task.TaskMatch
import java.time.Instant
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Timetable blocks also count as existing schedules, even when they have no backing task row. */
object CampusTaskMatch {
    private val attendance = Regex("^(?:请|需要)?(?:去参加|参加|去听|去上|听课|上课)")

    fun event(title: String, due: LocalDateTime, events: List<CampusEvent>): CampusEvent? {
        val minute = due.truncatedTo(ChronoUnit.MINUTES)
        val original = TaskMatch.key(title)
        if (original.isEmpty()) return null
        val name = original.replaceFirst(attendance, "")
        return events.firstOrNull { event ->
            event.kind != EventKind.DEADLINE && event.kind != EventKind.ANNOUNCEMENT && event.start.truncatedTo(ChronoUnit.MINUTES) == minute &&
                TaskMatch.key(event.title).let { it == original || (name.isNotEmpty() && it == name) }
        }
    }

    @JvmStatic
    fun existing(context: Context, title: String, dueAt: Long): Task? {
        if (dueAt <= 0) return null
        val events = runCatching { CampusRepository.load(context).snapshot?.events }.getOrNull() ?: return null
        val entry = event(title, LocalDateTime.ofInstant(Instant.ofEpochMilli(dueAt), CAMPUS_ZONE), events) ?: return null
        // A preview or fresh form needs an existing identity. The campus snapshot owns this entry.
        return Task().also { it.id = "campus/" + entry.id; it.title = entry.title; it.dueAt = dueAt }
    }
}
