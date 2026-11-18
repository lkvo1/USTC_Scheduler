package cn.edu.ustc.scheduler.feature.campus

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object SecondClassTasks {
    const val SOURCE = "第二课堂"
    const val PREFIX = "young:"

    private val dateTime = DateTimeFormatter.ofPattern("M月d日 HH:mm")

    fun task(event: CampusEvent, now: Long): Task = Task().apply {
        title = "去参加：" + event.title
        source = SOURCE
        importKey = event.id
        dueAt = event.start.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
        eventDurationMillis = Duration.between(event.start, event.end).toMillis()
        eventLocation = event.location
        val end = if (event.start.toLocalDate() == event.end.toLocalDate()) event.end.toLocalTime().toString() else event.end.format(dateTime)
        notes = listOfNotNull(event.detail, event.start.format(dateTime) + " 至 " + end,
            event.location.takeIf(String::isNotBlank)?.let { "地点：$it" }).filter(String::isNotBlank).joinToString("\n")
        originalText = event.title + "\n" + notes
        createdAt = now
        completed = event.end.atZone(CAMPUS_ZONE).toInstant().toEpochMilli() <= now
        if (completed) completedAt = now
    }

    /** A complete list allows withdrawal cleanup; a failed read leaves existing entries alone. */
    fun sync(store: TaskStore, events: List<CampusEvent>, known: Set<String>?, now: Long) {
        val tasks = ArrayList<Task>()
        val keys = ArrayList<String>()
        for (event in events) {
            val incoming = task(event, now)
            // Past activities are history. Only close a task that was already imported.
            if (incoming.completed && store.getExternal(event.id) == null) continue
            store.adoptPathActivity(event.id, incoming.title, incoming.dueAt, SOURCE, true)
            tasks += incoming
            keys += event.id
        }
        store.upsertExternal(tasks, keys)
        if (known != null) store.removeExternal(PREFIX) { key, completed, due -> !completed && due > now && key !in known }
    }

    /** An explicit add can restore an activity the user previously removed. */
    fun add(store: TaskStore, event: CampusEvent, now: Long): Task {
        val task = task(event, now)
        store.adoptPathActivity(event.id, task.title, task.dueAt, SOURCE, false)
        store.upsertExternal(listOf(task), listOf(event.id), false, false)
        return checkNotNull(store.getExternal(event.id))
    }

    fun covered(task: Task, due: LocalDateTime, campus: List<CampusEvent>): Boolean =
        task.source == SOURCE && campus.any { it.kind == EventKind.SECOND_CLASS && it.id == task.importKey && it.start == due }
}
