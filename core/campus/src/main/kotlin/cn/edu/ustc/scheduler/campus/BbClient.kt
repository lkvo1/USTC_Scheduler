package cn.edu.ustc.scheduler.campus

import cn.edu.ustc.scheduler.RuleParser
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Where an assignment's deadline came from. */
enum class BbDueSource {
    /** The due date set in BB (gradebook column or calendar). */
    BB,
    /** Written in the assignment's instructions, e.g. “本次DDL为10月19号7：49”. */
    TEXT,
    /** Neither: the task waits for the user to set a time. */
    NONE,
}

/**
 * One BB assignment. [id] is the gradebook column id, which is also the calendar's
 * itemSourceId, so tasks keep the key `bb:<id>` whichever way the item was found. [due] is null
 * when neither BB nor the instructions give a deadline. [submitted] is null when unchecked or unclear.
 */
data class BbAssignment(
    val id: String,
    val sourceType: String,
    val title: String,
    val course: String,
    val due: LocalDateTime?,
    val submitted: Boolean?,
    val dueSource: BbDueSource = BbDueSource.BB,
    val courseKey: String = "",
    val courseCode: String = "",
    val contentId: String = "",
    val instructions: String = "",
)

/** A course of a current term. [id] is Learn's key (`_36136_1`), [courseId] the 课堂号 with term (`011040.01.2026FA`). */
data class BbCourse(val id: String, val courseId: String, val name: String, val term: BbTerm? = null, val courseRole: String = "") {
    val canCollectSubmissions get() = courseRole in setOf("TeachingAssistant", "Instructor", "Grader")
}
data class BbCourses(val courses: List<BbCourse>, val incomplete: Boolean)

/**
 * One BB sync. [known] holds the ids of every assignment the student can see in the current
 * term's courses, in the window or not, when every course was read; it is null after any failed
 * read or the calendar fallback, so nothing may be cleaned up on its basis.
 */
data class BbSync(val items: List<BbAssignment>, val known: Set<String>?, val roster: BbCourses? = null)

/**
 * www.bb.ustc.edu.cn (Blackboard Learn 3300, Original experience), following
 * docs/third party techniques/bb-assignments.md:
 * 1. off campus, pass the network center's gate with a CAS ticket for its own service URL;
 * 2. follow the CAS link on /webapps/login/ (passport → id.ustc.edu.cn → customLogin) to get a session;
 * 3. list the current term's courses and their gradebook columns through the public REST API,
 *    falling back to the calendar feed when that API is unusable;
 * 4. read submission status from the item's launch page title.
 */
class BbClient(
    private val http: CampusHttp,
    private val cas: CasClient,
    private val base: String = DEFAULT_BASE,
) {
    val library = BbLibrary(http, base)

    /** Previously enrolled courses can still contain downloadable materials. */
    fun enrolledCourses(checkActive: () -> Unit = {}): BbCourses {
        val read = RestRead()
        val periods = try { library.terms(checkActive) } catch (_: java.io.IOException) { emptyMap() }
        val courses = currentCourses(null, read, checkActive, periods) ?: throw CampusException("无法读取 BB 课程列表，请重新登录后重试")
        if (!read.complete && courses.isEmpty()) throw CampusException("未能读取课程详情，请重试")
        return BbCourses(courses, !read.complete)
    }

    fun submission(courseId: String, contentId: String, sourceType: String, gradeId: String): BbSubmission {
        val origin = URI(base)
        val url = (if (contentId.isNotBlank()) BbSubmission.page(origin, courseId, contentId)
            else BbSubmission.attempt(origin, sourceType, gradeId)).toString()
        return BbSubmission(url, http.webFormCookies(url))
    }

    fun login() {
        val home = http.get("$base/", followRedirects = false)
        if (home.location?.contains("nginx_auth") == true) passGate()
        val page = http.get("$base/webapps/login/")
        // BB hands guests an s_session_id too, so the cookie proves nothing; the page does. A signed-in
        // visit to /webapps/login/ is sent on to the portal, a guest sees the CAS link.
        val link = ssoLink(page.body)
        if (link == null) {
            if (onLoginPage(page.url)) throw CampusException("BB 登录页里没有统一身份认证入口")
            return
        }
        // CampusHttp carries the TGC for id.ustc.edu.cn, so CAS answers this chain with a ticket for BB.
        val result = http.get(URL(URL(page.url), link).toString())
        if (onLoginPage(result.url) || ssoLink(result.body) != null) {
            throw CampusException("BB 统一身份认证登录没有成功（停在 ${URL(result.url).path}）")
        }
    }

    private fun onLoginPage(url: String): Boolean = URL(url).path.startsWith("/webapps/login")

    /** The off-campus gate wants a ticket for `http://…/nginx_auth/login.php?next=<hex of the target>`. */
    private fun passGate() {
        val next = "$base/".toByteArray().joinToString("") { "%02x".format(it) }
        val gateService = "http://" + URL(base).host + "/nginx_auth/login.php?next=$next"
        val ticket = cas.ticket(gateService)
        http.get("$base/nginx_auth/login.php?next=$next&ticket=" + CampusHttp.encode(ticket))
    }

    /**
     * Assignments of the current term's courses due from [PAST_DAYS] days before [now] to
     * [FUTURE_DAYS] after it, plus undated ones posted within [UNDATED_DAYS] days. Courses of
     * other terms are left out entirely. A column without a BB due date takes the deadline written
     * in its instructions, resolved against the posting date (so “10月19号” lands in the right
     * year; [firstTeachingMonday] also resolves “第8周周三”). When the REST API cannot be used the
     * calendar feed is read instead, keeping only courses whose 课堂号 ends in a current term code.
     */
    fun currentAssignments(
        now: ZonedDateTime,
        firstTeachingMonday: LocalDate? = null,
        checkStatus: (BbAssignment) -> Boolean = { false },
    ): BbSync {
        val nowLocal = now.withZoneSameInstant(CAMPUS_ZONE).toLocalDateTime()
        val read = restAssignments(nowLocal, firstTeachingMonday)
            ?: return BbSync(assignments(now.minusDays(PAST_DAYS), now.plusDays(FUTURE_DAYS), checkStatus, currentTermCodes(nowLocal.toLocalDate())), null)
        return BbSync(
            read.items.map { item -> if (checkStatus(item)) item.copy(submitted = submitted(item)) else item },
            if (read.complete) read.known else null,
            read.roster,
        )
    }

    /** What one REST pass found; [complete] turns false on any read that could have hidden a current assignment. */
    private class RestRead {
        var roster: BbCourses? = null
        val items = ArrayList<BbAssignment>()
        val known = HashSet<String>()
        var complete = true
    }

    /** Null when the REST API is unusable (so the caller falls back to the calendar). */
    private fun restAssignments(now: LocalDateTime, firstMonday: LocalDate?): RestRead? {
        val terms = json("/learn/api/public/v1/terms?limit=200")?.let { parseCurrentTerms(it, now.toLocalDate()) } ?: return null
        val read = RestRead()
        // Between terms nothing is current; report it as incomplete so no task is cleaned up on that basis.
        if (terms.isEmpty()) return read.apply { complete = false }
        val courses = currentCourses(terms, read) ?: return null
        read.roster = BbCourses(courses, !read.complete)
        for (course in courses) {
            runCatching { courseAssignments(course, now, firstMonday, read) }.onFailure { read.complete = false }
        }
        return read
    }

    /**
     * Enrolled courses in [terms], newest first. Course ids grow with creation time, so the walk
     * stops after [MAX_OLD_COURSES] courses in a row from other terms instead of reading every
     * course the student ever took. With null [terms], manual browsing lists every accessible course.
     * A course that cannot be read makes [read] incomplete.
     */
    private fun currentCourses(terms: Set<String>?, read: RestRead, checkActive: () -> Unit = {}, periods: Map<String, BbTerm> = emptyMap()): List<BbCourse>? {
        val roles = LinkedHashMap<String, String>()
        val memberships = "/learn/api/public/v1/users/me/courses"
        val origin = URI(base)
        var next: String? = "$memberships?limit=100"
        val seenPages = HashSet<String>()
        while (next != null) {
            checkActive()
            val current = next
            if (!seenPages.add(current)) return null
            val page = json(current) ?: return null
            val results = page.optJSONArray("results") ?: return null
            for (i in 0 until results.length()) {
                val m = results.optJSONObject(i) ?: continue
                if (m.optJSONObject("availability")?.optString("available") == "No") continue
                m.optStringOrNull("courseId")?.let { roles[it] = m.optString("courseRoleId") }
            }
            next = page.optJSONObject("paging")?.optStringOrNull("nextPage")?.let { link ->
                bbNextPage(origin.resolve(current), link, origin, memberships)?.let { uri ->
                    uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: "")
                } ?: return null
            }
        }
        val courses = ArrayList<BbCourse>()
        var misses = 0
        for (id in roles.keys.sortedByDescending(::numericId)) {
            checkActive()
            val c = json("/learn/api/public/v1/courses/${CampusHttp.encode(id)}?fields=id,courseId,name,termId,availability")
            if (c == null) read.complete = false
            if (c != null && (terms == null || c.optStringOrNull("termId") in terms)) {
                misses = 0
                if (c.optJSONObject("availability")?.optString("available") != "No") {
                    courses += BbCourse(id, c.optStringOrNull("courseId").orEmpty(), c.optStringOrNull("name").orEmpty(), c.optStringOrNull("termId")?.let(periods::get), roles.getValue(id))
                }
            } else if (terms != null && ++misses >= MAX_OLD_COURSES) {
                break
            }
        }
        return courses
    }

    /**
     * One course's assignments inside the window go to [read]'s items; every assignment the
     * student can see, inside the window or not, goes to its known set. Content hidden from
     * students is skipped even when its column has a date: a course copied from last year carries
     * last year's assignments, dates shifted into this year, until the teacher releases them.
     */
    private fun courseAssignments(course: BbCourse, now: LocalDateTime, firstMonday: LocalDate?, read: RestRead) {
        val columns = try { library.columns(course) } catch (_: CampusException) { null }
        if (columns == null) {
            read.complete = false
            return
        }
        val from = now.minusDays(PAST_DAYS)
        val until = now.plusDays(FUTURE_DAYS)
        fun inWindow(due: LocalDateTime) = !due.isBefore(from) && !due.isAfter(until)
        for (column in columns) {
            fun assignment(due: LocalDateTime?, source: BbDueSource, content: JSONObject?) =
                BbAssignment(column.id, GRADABLE_ITEM, column.name, course.name, due, null, source,
                    course.id, course.courseId, column.contentId, HtmlText.plain(content?.optString("body").orEmpty()))
            val set = column.due?.let { LocalDateTime.ofInstant(it, CAMPUS_ZONE) }
            if (set != null && !inWindow(set)) {
                read.known += column.id
                continue
            }
            val content = json("/learn/api/public/v1/courses/${course.id}/contents/${column.contentId}")
            if (content?.optJSONObject("availability")?.optString("available") == "No") continue
            if (set != null) {
                // A dated item stays when its content cannot be read; it was listed to the student.
                read.known += column.id
                read.items += assignment(set, BbDueSource.BB, content)
                continue
            }
            if (content == null) {
                read.complete = false
                continue
            }
            read.known += column.id
            val posted = content.optStringOrNull("created")
                ?.let { runCatching { LocalDateTime.ofInstant(Instant.parse(it), CAMPUS_ZONE) }.getOrNull() }
                ?: continue
            val written = deadlineFromText(column.name, content.optString("body"), posted, firstMonday)
            when {
                written != null -> if (inWindow(written)) read.items += assignment(written, BbDueSource.TEXT, content)
                posted.isAfter(now.minusDays(UNDATED_DAYS)) -> read.items += assignment(null, BbDueSource.NONE, content)
            }
        }
    }

    /** A 200 JSON object from the REST API, or null for any other answer. */
    private fun json(path: String): JSONObject? {
        val r = runCatching { http.get(base + path, mapOf("Accept" to "application/json")) }.getOrNull() ?: return null
        if (r.code != 200) return null
        return runCatching { JSONObject(r.body) }.getOrNull()
    }

    /**
     * Assignments due between [from] and [until] from the calendar feed, each with its submission
     * status when [checkStatus] says so. With [termCodes], items whose course (`calendarId`, a
     * 课堂号 like `011040.01.2026FA`) carries another term's code are dropped.
     */
    fun assignments(
        from: ZonedDateTime,
        until: ZonedDateTime,
        checkStatus: (BbAssignment) -> Boolean = { false },
        termCodes: Set<String>? = null,
    ): List<BbAssignment> {
        val start = from.toInstant().toEpochMilli()
        val end = until.toInstant().toEpochMilli()
        val r = http.get("$base/webapps/calendar/calendarData/selectedCalendarEvents?start=$start&end=$end&course_id=&mode=personal")
        if (r.code != 200) throw CampusException("读取 BB 日程表失败（HTTP ${r.code}）")
        val items = parseCalendar(r.body) { item ->
            val code = item.optStringOrNull("calendarId")?.let { TERM_CODE.find(it)?.groupValues?.get(1) }
            termCodes == null || code == null || code in termCodes
        }
        return items.map { item -> if (checkStatus(item)) item.copy(submitted = submitted(item)) else item }
    }

    /** True when submitted, false when the upload page shows, null when the page is something else. */
    fun submitted(item: BbAssignment): Boolean? {
        val r = runCatching { http.get(BbSubmission.attempt(URI(base), item.sourceType, item.id).toString()) }.getOrNull() ?: return null
        if (r.code != 200) return null
        return parseStatus(r.body)
    }

    /** A gradebook column tied to an assignment. [due] is null when the teacher set none in BB. */
    data class Column(val id: String, val name: String, val contentId: String, val due: Instant?)

    companion object {
        const val DEFAULT_BASE = "https://www.bb.ustc.edu.cn"
        const val GRADABLE_ITEM = "blackboard.platform.gradebook2.GradableItem"

        /** Window around now for dated assignments, and how long an undated one stays interesting. */
        const val PAST_DAYS = 7L
        const val FUTURE_DAYS = 60L
        const val UNDATED_DAYS = 14L
        private const val MAX_OLD_COURSES = 8

        /** The unified-identity link on BB's login page (passport or id.ustc.edu.cn with a service). */
        fun ssoLink(html: String): String? = Regex("""href="([^"]+)"""").findAll(html)
            .map { it.groupValues[1].replace("&amp;", "&") }
            .firstOrNull { (it.contains("passport") || it.contains("cas/login")) && it.contains("service=") }

        /**
         * Ids of the terms that are current on [today]: from a week before a term starts (teachers
         * post early) to two weeks after it ends (late deadlines). Null when no term has dates, so
         * the term filter cannot be trusted.
         */
        fun parseCurrentTerms(json: JSONObject, today: LocalDate): Set<String>? {
            val results = json.optJSONArray("results") ?: return null
            var dated = 0
            val current = HashSet<String>()
            for (i in 0 until results.length()) {
                val term = results.optJSONObject(i) ?: continue
                val id = term.optStringOrNull("id") ?: continue
                val duration = term.optJSONObject("availability")?.optJSONObject("duration") ?: continue
                if (duration.optString("type") != "DateRange") continue
                val start = duration.optStringOrNull("start")?.let(::campusDate) ?: continue
                val end = duration.optStringOrNull("end")?.let(::campusDate) ?: continue
                dated++
                if (!today.isBefore(start.minusDays(7)) && !today.isAfter(end.plusDays(14))) current += id
            }
            return if (dated == 0) null else current
        }

        /** Columns tied to content (assignments); totals and manual columns have no contentId. */
        fun parseColumns(json: JSONObject): List<Column> {
            val results = json.optJSONArray("results") ?: return emptyList()
            return (0 until results.length()).mapNotNull { results.optJSONObject(it) }.mapNotNull { c ->
                val id = c.optStringOrNull("id") ?: return@mapNotNull null
                val contentId = c.optStringOrNull("contentId") ?: return@mapNotNull null
                val due = c.optJSONObject("grading")?.optStringOrNull("due")?.let { runCatching { Instant.parse(it) }.getOrNull() }
                Column(id, c.optStringOrNull("name") ?: "BB 作业", contentId, due)
            }
        }

        /**
         * The deadline written in an assignment's [title] and instructions [html], read as if on
         * the day it was [posted]. When several dates appear, ones next to a deadline word win, and
         * the latest of those is taken. Null when the text has no usable date.
         */
        fun deadlineFromText(title: String, html: String, posted: LocalDateTime, firstTeachingMonday: LocalDate? = null): LocalDateTime? {
            val text = listOf(title, HtmlText.plain(html)).filter { it.isNotBlank() }.joinToString("\n")
            // RuleParser works in the device's zone; give it the posting time as wall clock in that zone.
            val zone = ZoneId.systemDefault()
            val options = RuleParser.Options().apply {
                requireDate = true
                skipActionGate = true
                this.firstTeachingMonday = firstTeachingMonday
            }
            val dated = RuleParser.extract(text, "BB", posted.atZone(zone).toInstant().toEpochMilli(), options).filter { it.dueAt > 0 }
            if (dated.isEmpty()) return null
            val preferred = dated.filter { DEADLINE_WORD.containsMatchIn(it.originalText.orEmpty()) }.ifEmpty { dated }
            return preferred.map { task ->
                val due = Instant.ofEpochMilli(task.dueAt).atZone(zone).toLocalDateTime()
                // RuleParser puts a month-day in the posting year. A deadline cannot precede the
                // assignment, so “1月5日” posted in December means next January (unless a year is written).
                if (due.isBefore(posted.minusDays(1)) && !EXPLICIT_YEAR.containsMatchIn(task.originalText.orEmpty())) due.plusYears(1) else due
            }.max()
        }

        private val DEADLINE_WORD = Regex("截止|截至|ddl|deadline|due|之前|以前|前提交|前交|提交|上交|迟交", RegexOption.IGNORE_CASE)
        private val EXPLICIT_YEAR = Regex("""(?:19|20)\d{2}\s*[年/.\-]""")

        private fun campusDate(text: String): LocalDate? = runCatching { Instant.parse(text).atZone(CAMPUS_ZONE).toLocalDate() }.getOrNull()

        private fun numericId(id: String): Long = Regex("""_(\d+)_""").find(id)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

        private val TERM_CODE = Regex("""\.(\d{4}(?:FA|SP|SU))$""")

        /**
         * The term codes a USTC 课堂号 can end with on [today] (FA 秋季, SP 春季, SU 夏季), with the
         * same slack as [parseCurrentTerms]: fall runs into January, spring and summer overlap in
         * July, summer and fall in August. Used only when the term list itself is unavailable.
         */
        fun currentTermCodes(today: LocalDate): Set<String> {
            val y = today.year
            return when (today.monthValue) {
                1 -> setOf("${y - 1}FA")
                2 -> setOf("${y - 1}FA", "${y}SP")
                in 3..6 -> setOf("${y}SP")
                7 -> setOf("${y}SP", "${y}SU")
                8 -> setOf("${y}SU", "${y}FA")
                else -> setOf("${y}FA")
            }
        }

        /**
         * Items from the calendar feed that pass [keep]. Due time comes from `endDate` (UTC); BB puts
         * start and end at the due moment for gradable items. Items without an id or a time are skipped.
         */
        fun parseCalendar(json: String, keep: (JSONObject) -> Boolean = { true }): List<BbAssignment> {
            val array = runCatching { JSONArray(json) }.getOrElse { throw CampusException("BB 日程表返回的不是 JSON 数组") }
            return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.filter(keep).mapNotNull { item ->
                val id = item.optStringOrNull("itemSourceId") ?: item.optStringOrNull("id") ?: return@mapNotNull null
                val due = dueOf(item) ?: return@mapNotNull null
                BbAssignment(
                    id = id,
                    sourceType = item.optStringOrNull("itemSourceType") ?: GRADABLE_ITEM,
                    title = item.optStringOrNull("title") ?: "BB 作业",
                    course = item.optStringOrNull("calendarName") ?: "",
                    due = due,
                    submitted = null,
                    courseCode = item.optStringOrNull("calendarId").orEmpty(),
                )
            }.distinctBy { it.id }
        }

        private fun dueOf(item: JSONObject): LocalDateTime? {
            item.optStringOrNull("endDate")?.let { raw ->
                runCatching { LocalDateTime.ofInstant(Instant.parse(raw), CAMPUS_ZONE) }.getOrNull()?.let { return it }
            }
            return item.optStringOrNull("end")?.let { runCatching { LocalDateTime.parse(it.take(19)) }.getOrNull() }
        }

        /** "上载作业…" means not submitted; "复查提交历史记录…" means submitted (same rule as USTC Helper). */
        fun parseStatus(html: String): Boolean? {
            val document = org.jsoup.Jsoup.parse(html)
            val text = document.selectFirst("#pageTitleText")?.text()?.takeIf { it.isNotBlank() } ?: document.title()
            return when {
                text.startsWith("复查提交") || text.startsWith("Review Submission", true) -> true
                text.startsWith("上载作业") || text.startsWith("上传作业") || text.startsWith("Upload Assignment", true) -> false
                else -> null
            }
        }
    }
}
