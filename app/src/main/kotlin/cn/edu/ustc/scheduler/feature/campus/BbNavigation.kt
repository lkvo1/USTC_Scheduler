package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import android.content.Intent
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.*
import java.time.Instant
import java.time.LocalDate
import java.text.Normalizer

internal data class BbTarget(
    val courseKey: String, val courseCode: String, val courseName: String, val date: LocalDate?,
    val assignmentId: String?, val noticeEvent: String?, val localTask: String?, val title: String, val meetingId: String?,
) {
    val direct get() = assignmentId != null || noticeEvent != null || courseName.isNotEmpty() || courseCode.isNotEmpty()
    fun matchesCode(course: BbCourse) = courseCode.isNotBlank() && (course.courseId.equals(courseCode, true) ||
        course.courseId.replace(Regex("""\.\d{4}(?:SP|SU|FA)$""", RegexOption.IGNORE_CASE), "").equals(courseCode, true))
    fun current(course: BbCourse) = date == null || course.courseId.substringAfterLast('.') in BbClient.currentTermCodes(date)
    fun matches(all: List<BbCourse>): List<BbCourse> {
        fun normal(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).filterNot(Char::isWhitespace).lowercase()
        if (courseKey.isNotBlank()) return all.filter { it.id == courseKey }
        val codes = all.filter(::matchesCode)
        val group = codes.ifEmpty { all.filter { courseName.isNotBlank() && normal(it.name) == normal(courseName) } }
        if (date == null) return group
        val terms = BbClient.currentTermCodes(date)
        return group.filter { it.courseId.substringAfterLast('.') in terms }.ifEmpty { group }
    }

    companion object {
        fun read(i: Intent) = BbTarget(i.getStringExtra("bb_course").orEmpty(), i.getStringExtra("bb_code").orEmpty(),
            i.getStringExtra("bb_name").orEmpty(), i.getStringExtra("bb_date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            i.getStringExtra("bb_assignment"), i.getStringExtra("bb_notice"), i.getStringExtra("bb_task"), i.getStringExtra("bb_title").orEmpty(), i.getStringExtra("bb_meeting"))
    }
}

object BbNavigation {
    @JvmStatic fun openTask(context: Context, store: TaskStore, task: Task): Boolean {
        val key = store.bbKey(task)?.removePrefix("bb:")
        if (key == null && task.source != "BB" && !task.source.orEmpty().startsWith("BB · ")) return false
        val snapshot = CampusRepository.load(context).snapshot
        val assignment = if (key != null) snapshot?.bb?.find { it.id == key } else snapshot?.bb?.singleOrNull {
            it.title == task.title && task.source == "BB · " + it.course &&
                (it.due?.atZone(CAMPUS_ZONE)?.toInstant()?.toEpochMilli() ?: 0L) == task.dueAt
        }
        val id = key ?: assignment?.id ?: return false
        val date = task.dueAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(CAMPUS_ZONE).toLocalDate() }
        context.startActivity(Intent(context, BbLibraryActivity::class.java)
            .putExtra("bb_assignment", id).putExtra("bb_title", assignment?.title ?: task.title).putExtra("bb_task", task.id)
            .putExtra("bb_course", assignment?.courseKey).putExtra("bb_code", assignment?.courseCode)
            .putExtra("bb_name", assignment?.course ?: task.source?.substringAfter("BB · ", "").orEmpty())
            .putExtra("bb_date", date?.toString()))
        return true
    }

    fun openEvent(context: Context, event: CampusEvent): Boolean {
        val intent = Intent(context, BbLibraryActivity::class.java)
        when (event.kind) {
            EventKind.COURSE -> intent.putExtra("bb_meeting", event.id).putExtra("bb_name", event.title)
                .putExtra("bb_code", event.id.removePrefix("course:").substringBefore(':')).putExtra("bb_date", event.start.toLocalDate().toString())
            EventKind.ANNOUNCEMENT -> {
                val source = event.bbNotice ?: return false
                intent.putExtra("bb_course", source.course.id).putExtra("bb_code", source.course.courseId)
                    .putExtra("bb_name", source.course.name).putExtra("bb_notice", event.id)
            }
            EventKind.DEADLINE -> return if (event.id.startsWith("task:")) TaskStore(context).use { store ->
                store.get(event.id.removePrefix("task:"))?.let { openTask(context, store, it) } ?: false
            } else false
            else -> return false
        }
        context.startActivity(intent)
        return true
    }
}
