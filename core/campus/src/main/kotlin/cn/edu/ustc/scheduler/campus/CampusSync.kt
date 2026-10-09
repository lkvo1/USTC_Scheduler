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
    fun run(tgc: String, previous: CampusSnapshot?, today: LocalDate, now: Long): CampusSnapshot {
        val http = CampusHttp(userAgent)
        val cas = CasClient(http, tgc, endpoints.cas)
        if (!cas.isValid()) throw NeedLoginException()

        val sources = ArrayList<SourceStatus>()
        val events = ArrayList<CampusEvent>()
        var semester = previous?.semester

        try {
            val knownStart = previous?.semester?.let { s -> s.firstMonday?.let { mapOf(s.id to it) } } ?: emptyMap()
            val timetable = EamsClient(http, cas, endpoints.eams).timetable(today, knownStart)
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
            events += previous?.events.orEmpty().filter { it.kind == EventKind.COURSE || it.kind == EventKind.EXAM }
            sources += SourceStatus(CampusSnapshot.SOURCE_TIMETABLE, false, describe(e))
        }

        try {
            val young = YoungClient(http, cas, endpoints.young)
            young.login()
            val activities = YoungClient.events(young.participated())
            events += activities
            sources += SourceStatus(CampusSnapshot.SOURCE_SECOND_CLASS, true, "${activities.size} 项活动", activities.size)
        } catch (e: NeedLoginException) {
            throw e
        } catch (e: Exception) {
            events += previous?.events.orEmpty().filter { it.kind == EventKind.SECOND_CLASS }
            sources += SourceStatus(CampusSnapshot.SOURCE_SECOND_CLASS, false, describe(e))
        }

        return CampusSnapshot(now, semester, events.sortedBy { it.start }, sources)
    }

    private fun describe(e: Exception): String = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
}

/** JSON form of [CampusSnapshot] for the on-device cache. */
object SnapshotCodec {
    private const val VERSION = 1

    fun encode(snapshot: CampusSnapshot): String = JSONObject()
        .put("version", VERSION)
        .put("syncedAt", snapshot.syncedAt)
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
        )
    }.getOrNull()
}
