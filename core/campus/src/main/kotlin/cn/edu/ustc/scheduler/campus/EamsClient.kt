package cn.edu.ustc.scheduler.campus

import java.net.URL
import java.time.LocalDate

/** Result of reading the current semester's timetable from EAMS. */
data class Timetable(
    val semester: SemesterInfo,
    val currentWeek: Int?,
    val activities: List<CourseActivity>,
)

/** jw.ustc.edu.cn student endpoints, signed in with a CAS ticket (pyustc eams/client.py). */
class EamsClient(
    private val http: CampusHttp,
    private val cas: CasClient,
    private val base: String = DEFAULT_BASE,
) {
    private var loggedIn = false

    fun login() {
        val ticket = cas.ticket("$base/ucas-sso/login")
        val result = http.get("$base/ucas-sso/login?ticket=" + CampusHttp.encode(ticket))
        if (!URL(result.url).path.endsWith("home")) throw CampusException("教务系统登录失败（HTTP ${result.code}）")
        loggedIn = true
    }

    /** The student's exam arrangements; reuses the timetable's session when there is one. */
    fun exams(): List<Exam> {
        if (!loggedIn) login()
        val page = http.get("$base/for-std/exam-arrange")
        if (page.code != 200) throw CampusException("打开考试安排页失败（HTTP ${page.code}）")
        return ExamParser.parse(page.body) ?: throw CampusException("考试安排页里没有考试表")
    }

    fun currentWeek(): Int? {
        val result = http.get("$base/home/get-current-teach-week")
        if (result.code != 200) throw CampusException("获取教学周失败（HTTP ${result.code}）")
        return EamsParser.teachWeek(result.body)
    }

    /**
     * Logs in, finds the current semester and reads its timetable. [today] anchors the teaching
     * week; [knownFirstMonday] is reused when EAMS reports no week (for example in vacation).
     */
    fun timetable(today: LocalDate, knownFirstMonday: Map<Long, LocalDate> = emptyMap()): Timetable {
        login()
        val page = http.get("$base/for-std/course-table")
        if (page.code != 200) throw CampusException("打开课表页失败（HTTP ${page.code}）")
        val studentId = EamsParser.studentId(page.url) ?: throw CampusException("课表页里没有学生编号")
        val semesters = EamsParser.semesters(page.body)
        val current = semesters.firstOrNull { it.selected } ?: semesters.firstOrNull()
            ?: throw CampusException("课表页里没有学期列表")
        val week = currentWeek()
        val firstMonday = week?.let { EamsParser.firstMonday(today, it) } ?: knownFirstMonday[current.id]

        val printUrl = "$base/for-std/course-table/semester/${current.id}/print-data/$studentId"
        val whole = http.get("$printUrl?weekIndex=")
        if (whole.code != 200) throw CampusException("读取课表失败（HTTP ${whole.code}）")
        val activities = if (EamsParser.needsPerWeekFetch(whole.body)) perWeek(printUrl) else EamsParser.courseTable(whole.body, null)
        val weekCount = maxOf(activities.flatMap { it.weeks }.maxOrNull() ?: 0, week ?: 0, MIN_WEEKS)
        return Timetable(SemesterInfo(current.id, current.name, firstMonday, weekCount), week, activities)
    }

    /** Asks week by week; stops after three empty weeks once classes have been seen. */
    private fun perWeek(printUrl: String): List<CourseActivity> {
        val all = ArrayList<CourseActivity>()
        var emptyRun = 0
        for (week in 1..MAX_WEEKS) {
            val result = http.get("$printUrl?weekIndex=$week")
            if (result.code != 200) throw CampusException("读取第 $week 周课表失败（HTTP ${result.code}）")
            val items = EamsParser.courseTable(result.body, week)
            all += items
            emptyRun = if (items.isEmpty()) emptyRun + 1 else 0
            if (all.isNotEmpty() && emptyRun >= 3) break
        }
        return EamsParser.merge(all)
    }

    companion object {
        const val DEFAULT_BASE = "https://jw.ustc.edu.cn"
        private const val MAX_WEEKS = 22
        private const val MIN_WEEKS = 18
    }
}
