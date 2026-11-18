package cn.edu.ustc.scheduler.campus

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/** Endpoints, overridable so tests can point every service at one local fake server. */
data class CampusEndpoints(
    val cas: String = CasClient.DEFAULT_BASE,
    val eams: String = EamsClient.DEFAULT_BASE,
    val young: String = YoungClient.DEFAULT_BASE,
    val bb: String = BbClient.DEFAULT_BASE,
    val tam: String = TamClient.DEFAULT_BASE,
)

/**
 * Runs one sync. Each source is independent: a failure is recorded in [SourceStatus] and the
 * previous snapshot's events for that source are kept, so one broken site never empties the
 * calendar. An expired TGC stops everything with [NeedLoginException].
 */
class CampusSync(
    private val endpoints: CampusEndpoints = CampusEndpoints(),
    private val userAgent: String = CampusHttp.DEFAULT_USER_AGENT,
) {
    fun run(tgc: String, previous: CampusSnapshot?, today: LocalDate, now: Long, includeBb: Boolean = true, includeTam: Boolean = false): CampusSnapshot {
        val http = CampusHttp(userAgent)
        val cas = CasClient(http, tgc, endpoints.cas)
        if (!cas.isValid()) throw NeedLoginException()

        val sources = ArrayList<SourceStatus>()
        val events = ArrayList<CampusEvent>()
        var semester = previous?.semester

        val eams = EamsClient(http, cas, endpoints.eams)
        try {
            val knownStart = previous?.semester?.let { s -> s.firstMonday?.let { mapOf(s.id to it) } } ?: emptyMap()
            val timetable = eams.timetable(today, knownStart)
            semester = timetable.semester
            val firstMonday = timetable.semester.firstMonday
            val courses = if (firstMonday != null) EamsParser.expand(timetable.activities, firstMonday) else emptyList()
            events += courses
            sources += SourceStatus(
                CampusSnapshot.SOURCE_TEACH_WEEK, timetable.currentWeek != null,
                timetable.currentWeek?.let { "第 $it 周" } ?: "教务未返回当前教学周", timetable.currentWeek ?: 0,
            )
            sources += SourceStatus(
                CampusSnapshot.SOURCE_TIMETABLE, firstMonday != null,
                if (firstMonday != null) "${timetable.activities.size} 门次课程，${courses.size} 次上课" else "不知道第 1 周从哪天开始，暂时无法排进日历",
                courses.size,
            )
        } catch (e: NeedLoginException) {
            throw e
        } catch (e: Exception) {
            // Exams from the exam page are kept (or not) by their own source below.
            events += previous?.events.orEmpty().filter {
                (it.kind == EventKind.COURSE || it.kind == EventKind.EXAM) && !it.id.startsWith(Exam.KEY_PREFIX)
            }
            sources += SourceStatus(CampusSnapshot.SOURCE_TIMETABLE, false, describe(e))
        }

        try {
            val exams = eams.exams()
            val dated = exams.mapNotNull { it.event() }
            events += dated
            val undated = exams.size - dated.size
            sources += SourceStatus(
                CampusSnapshot.SOURCE_EXAM, true,
                "${dated.size} 场考试" + (if (undated > 0) "，$undated 场时间未定" else ""), dated.size,
            )
        } catch (e: NeedLoginException) {
            throw e
        } catch (e: Exception) {
            events += previous?.events.orEmpty().filter { it.kind == EventKind.EXAM && it.id.startsWith(Exam.KEY_PREFIX) }
            sources += SourceStatus(CampusSnapshot.SOURCE_EXAM, false, describe(e))
        }

        var youngKnown: Set<String>? = null
        try {
            val young = YoungClient(http, cas, endpoints.young)
            young.login()
            val records = young.participated(max = Int.MAX_VALUE)
            val activities = YoungClient.events(records)
            youngKnown = activities.mapTo(mutableSetOf()) { it.id } + records.mapNotNull { row ->
                row.optStringOrNull("id")?.let { "young:$it" }
            }
            events += activities
            sources += SourceStatus(CampusSnapshot.SOURCE_SECOND_CLASS, true, "${activities.size} 项活动", activities.size)
        } catch (e: NeedLoginException) {
            throw e
        } catch (e: Exception) {
            events += previous?.events.orEmpty().filter { it.kind == EventKind.SECOND_CLASS }
            sources += SourceStatus(CampusSnapshot.SOURCE_SECOND_CLASS, false, describe(e))
        }

        var bb = previous?.bb.orEmpty()
        // Only a fresh, complete BB read may tell the app which tasks BB no longer has.
        var bbKnown: Set<String>? = null
        if (includeBb) {
            try {
                val read = syncBb(http, cas, now, semester?.firstMonday)
                bb = read.items
                bbKnown = read.known
                val nowLocal = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), CAMPUS_ZONE)
                val open = bb.count { it.submitted != true && (it.due == null || it.due.isAfter(nowLocal)) }
                sources += SourceStatus(CampusSnapshot.SOURCE_BB, true, "${bb.size} 项作业，$open 项未截止且未确认提交", bb.size)
            } catch (e: NeedLoginException) {
                throw e
            } catch (e: Exception) {
                sources += SourceStatus(CampusSnapshot.SOURCE_BB, false, describe(e))
            }
        }

        var tam = previous?.tam
        var tamSyncedAt = previous?.tamSyncedAt ?: 0L
        if (includeTam) {
            try {
                tam = TamClient(http, cas, endpoints.tam).sync()
                tamSyncedAt = now
                val pending = tam.workItems.count { !it.done }
                sources += SourceStatus(CampusSnapshot.SOURCE_TAM, true, "${tam.courses.size} 门助教课程，$pending 项待办", pending)
            } catch (e: NeedLoginException) {
                throw e
            } catch (e: Exception) {
                // A failed or incomplete fetch must not erase the last complete TAM snapshot.
                // Unexpected transport/URI errors may include one-time tickets in their text.
                sources += SourceStatus(CampusSnapshot.SOURCE_TAM, false, "助教同步未完成，请检查网络、校园登录状态和助教账号权限。")
            }
        }

        return CampusSnapshot(now, semester, events.sortedBy { it.start }, sources, bb, tam, tamSyncedAt, bbKnown, youngKnown)
    }

    /**
     * The current term's assignments due from 7 days ago to 60 days ahead, plus recently posted
     * undated ones (see [BbClient.currentAssignments]). Submission status is checked for undated
     * items and for those due between 7 days ago and 30 days ahead (so a just-missed deadline
     * that was in fact submitted gets marked done), at most [MAX_STATUS_CHECKS] pages per sync.
     */
    private fun syncBb(http: CampusHttp, cas: CasClient, now: Long, firstTeachingMonday: LocalDate?): BbSync {
        val client = BbClient(http, cas, endpoints.bb)
        client.login()
        val zonedNow = java.time.Instant.ofEpochMilli(now).atZone(CAMPUS_ZONE)
        val nowLocal = zonedNow.toLocalDateTime()
        var checks = 0
        return client.currentAssignments(zonedNow, firstTeachingMonday) { item ->
            val due = item.due
            val near = due == null || (due.isAfter(nowLocal.minusDays(7)) && due.isBefore(nowLocal.plusDays(30)))
            near && checks++ < MAX_STATUS_CHECKS
        }
    }

    private companion object {
        const val MAX_STATUS_CHECKS = 15
    }

    private fun describe(e: Exception): String = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
}

/** JSON form of [CampusSnapshot] for the on-device cache. */
object SnapshotCodec {
    private const val VERSION = 1

    fun encode(snapshot: CampusSnapshot): String = JSONObject()
        .put("version", VERSION)
        .put("syncedAt", snapshot.syncedAt)
        .put("tamSyncedAt", snapshot.tamSyncedAt)
        .put("youngKnown", snapshot.youngKnown?.let { JSONArray(it.sorted()) })
        .put("semester", snapshot.semester?.let {
            JSONObject().put("id", it.id).put("name", it.name).put("firstMonday", it.firstMonday?.toString()).put("weekCount", it.weekCount)
        })
        .put("events", JSONArray().apply {
            snapshot.events.forEach { e ->
                put(
                    JSONObject().put("id", e.id).put("kind", e.kind.name).put("title", e.title)
                        .put("start", e.start.toString()).put("end", e.end.toString())
                        .put("location", e.location).put("detail", e.detail).put("done", e.done),
                )
            }
        })
        .put("sources", JSONArray().apply {
            snapshot.sources.forEach { s -> put(JSONObject().put("id", s.id).put("ok", s.ok).put("message", s.message).put("count", s.count)) }
        })
        .put("bb", JSONArray().apply {
            snapshot.bb.forEach { a ->
                put(
                    JSONObject().put("id", a.id).put("type", a.sourceType).put("title", a.title).put("course", a.course)
                        .put("due", a.due?.toString() ?: JSONObject.NULL).put("dueSource", a.dueSource.name)
                        .put("submitted", a.submitted ?: JSONObject.NULL),
                )
            }
        })
        .put("tam", snapshot.tam?.let(TamCacheCodec::encode))
        .put("bbKnown", snapshot.bbKnown?.let { JSONArray(it.sorted()) } ?: JSONObject.NULL)
        .toString()

    fun decode(text: String): CampusSnapshot? = runCatching {
        val root = JSONObject(text)
        if (root.optInt("version") != VERSION) return null
        val semester = root.optJSONObject("semester")?.let {
            SemesterInfo(it.getLong("id"), it.optString("name"), it.optStringOrNull("firstMonday")?.let(LocalDate::parse), it.optInt("weekCount", 18))
        }
        val events = root.optJSONArray("events") ?: JSONArray()
        val sources = root.optJSONArray("sources") ?: JSONArray()
        CampusSnapshot(
            syncedAt = root.optLong("syncedAt"),
            semester = semester,
            events = (0 until events.length()).map { index ->
                val e = events.getJSONObject(index)
                CampusEvent(
                    e.getString("id"), EventKind.valueOf(e.getString("kind")), e.optString("title"),
                    LocalDateTime.parse(e.getString("start")), LocalDateTime.parse(e.getString("end")),
                    e.optString("location"), e.optString("detail"), e.optBoolean("done"),
                )
            },
            sources = (0 until sources.length()).map { index ->
                val s = sources.getJSONObject(index)
                SourceStatus(s.getString("id"), s.optBoolean("ok"), s.optString("message"), s.optInt("count"))
            },
            bb = (root.optJSONArray("bb") ?: JSONArray()).let { array ->
                (0 until array.length()).map { index ->
                    val a = array.getJSONObject(index)
                    BbAssignment(
                        a.getString("id"), a.optString("type"), a.optString("title"), a.optString("course"),
                        if (a.isNull("due")) null else LocalDateTime.parse(a.getString("due")),
                        if (a.isNull("submitted")) null else a.optBoolean("submitted"),
                        runCatching { BbDueSource.valueOf(a.optString("dueSource")) }.getOrDefault(BbDueSource.BB),
                    )
                }
            },
            tam = root.optJSONObject("tam")?.let(TamCacheCodec::decode),
            tamSyncedAt = root.optLong("tamSyncedAt"),
            youngKnown = root.optJSONArray("youngKnown")?.let { array -> (0 until array.length()).map { array.getString(it) }.toSet() },
            bbKnown = root.optJSONArray("bbKnown")?.let { array -> (0 until array.length()).map { array.getString(it) }.toSet() },
        )
    }.getOrNull()
}
