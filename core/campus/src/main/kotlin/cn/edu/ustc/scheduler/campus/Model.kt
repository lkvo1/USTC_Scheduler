package cn.edu.ustc.scheduler.campus

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Campus data is always interpreted in Beijing time, whatever the phone's time zone. */
val CAMPUS_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

enum class EventKind { COURSE, EXAM, SECOND_CLASS, DEADLINE, ANNOUNCEMENT }

/** One block on the calendar: a class meeting, a second-classroom activity or a task deadline. */
data class CampusEvent(
    val id: String,
    val kind: EventKind,
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val location: String = "",
    val detail: String = "",
    val done: Boolean = false,
    val bbNotice: BbNoticeEntry? = null,
)

data class SemesterOption(val id: Long, val name: String, val selected: Boolean)

/**
 * The semester the timetable belongs to. [firstMonday] is the Monday of teaching week 1, derived
 * from the current teaching week; it is null when EAMS did not report a usable week.
 */
data class SemesterInfo(
    val id: Long,
    val name: String,
    val firstMonday: LocalDate?,
    val weekCount: Int,
) {
    /** Teaching week of [date], or null outside the semester or when the start is unknown. */
    fun weekOf(date: LocalDate): Int? {
        val monday = firstMonday ?: return null
        val days = java.time.temporal.ChronoUnit.DAYS.between(monday, date)
        if (days < 0) return null
        val week = (days / 7 + 1).toInt()
        return if (week in 1..weekCount) week else null
    }
}

/** A recurring class from the EAMS timetable, before it is expanded to dated meetings. */
data class CourseActivity(
    val code: String,
    val name: String,
    val place: String,
    val teachers: List<String>,
    val weekday: Int,
    val startTime: String,
    val endTime: String,
    val startUnit: Int,
    val endUnit: Int,
    val weeks: List<Int>,
)

data class SourceStatus(val id: String, val ok: Boolean, val message: String, val count: Int = 0)

/** Everything one sync produced; cached on the phone and read by the calendar screens. */
data class CampusSnapshot(
    val syncedAt: Long,
    val semester: SemesterInfo?,
    val events: List<CampusEvent>,
    val sources: List<SourceStatus>,
    /** BB assignments; the app turns them into tasks (with reminders) rather than calendar-only events. */
    val bb: List<BbAssignment> = emptyList(),
    /** Teaching assistant courses and work, separate from the student's own timetable. */
    val tam: TamSnapshot? = null,
    /** TAM runs independently; it must not make the timetable cache appear fresh. */
    val tamSyncedAt: Long = 0,
    /**
     * Ids of every assignment visible in the current term's BB courses, when this snapshot's BB sync
     * read them all; null otherwise. The app removes BB tasks that are missing from it.
     */
    val bbKnown: Set<String>? = null,
    /** All participated IDs from a complete read, including activities with no usable start yet. */
    val youngKnown: Set<String>? = null,
    val bbCourses: List<BbCourse> = emptyList(),
) {
    fun eventsOn(date: LocalDate): List<CampusEvent> = events.filter { DayLayout.occursOn(it, date) }

    companion object {
        const val SOURCE_TIMETABLE = "eams_timetable"
        const val SOURCE_EXAM = "eams_exam"
        const val SOURCE_TEACH_WEEK = "eams_week"
        const val SOURCE_SECOND_CLASS = "young"
        const val SOURCE_BB = "bb"
        const val SOURCE_BB_NOTICES = "bb_notices"
        const val SOURCE_TAM = "tam"
    }
}
