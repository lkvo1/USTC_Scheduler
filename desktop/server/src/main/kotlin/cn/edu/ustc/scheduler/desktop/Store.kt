package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.feature.task.TaskMatch
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal fun obj(vararg values: Pair<String, Any?>) =
    JSONObject().apply { values.forEach { (k, v) -> put(k, v) } }

internal fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

internal val zone: ZoneId = ZoneId.of("Asia/Shanghai")

internal fun local(ms: Long): String =
    if (ms <= 0) ""
    else
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime().withSecond(0).withNano(0).toString()

internal fun Task.entry() =
    obj(
        "title" to title,
        "start" to local(dueAt),
        "minutes" to (eventDurationMillis / 60000),
        "location" to eventLocation,
        "source" to source,
        "notes" to originalText,
        "kind" to if (eventDurationMillis > 0) "活动" else "截止",
    )

/**
 * One connection; each public operation, including import receipts, commits under the same lock.
 */
internal class Store(val directory: Path) : AutoCloseable {
    @Volatile
    var generation: Long = 0
        private set

    private val file = directory.resolve("scheduler.sqlite")
    private val db = DriverManager.getConnection("jdbc:sqlite:${file.toAbsolutePath()}")

    init {
        db.createStatement().use { s ->
            s.execute("PRAGMA busy_timeout=5000")
            val version =
                s.executeQuery("PRAGMA user_version").use {
                    it.next()
                    it.getInt(1)
                }
            require(version <= 1) { "数据库由更新版本创建" }
            if (version == 0 && Files.size(file) > 0)
                Files.copy(
                    file,
                    directory.resolve("scheduler-before-v1-${System.currentTimeMillis()}.sqlite"),
                )
            transaction {
                s.execute(
                    "CREATE TABLE IF NOT EXISTS records (bucket TEXT NOT NULL, id TEXT NOT NULL, body TEXT NOT NULL, PRIMARY KEY(bucket,id))"
                )
                s.execute("PRAGMA user_version=1")
            }
        }
    }

    @Synchronized
    fun <T> transaction(f: () -> T): T {
        if (!db.autoCommit) return f()
        db.autoCommit = false
        try {
            val value = f()
            db.commit()
            return value
        } catch (e: Throwable) {
            db.rollback()
            throw e
        } finally {
            db.autoCommit = true
        }
    }

    @Synchronized
    fun list(bucket: String): List<JSONObject> =
        db.prepareStatement("SELECT body FROM records WHERE bucket=? ORDER BY id").use { q ->
            q.setString(1, bucket)
            q.executeQuery().use { rows ->
                buildList { while (rows.next()) add(JSONObject(rows.getString(1))) }
            }
        }

    @Synchronized
    fun get(bucket: String, id: String): JSONObject? =
        db.prepareStatement("SELECT body FROM records WHERE bucket=? AND id=?").use { q ->
            q.setString(1, bucket)
            q.setString(2, id)
            q.executeQuery().use { if (it.next()) JSONObject(it.getString(1)) else null }
        }

    @Synchronized
    fun put(bucket: String, id: String, value: JSONObject): JSONObject {
        value.put("id", id)
        db.prepareStatement("INSERT OR REPLACE INTO records VALUES(?,?,?)").use {
            it.setString(1, bucket)
            it.setString(2, id)
            it.setString(3, value.toString())
            it.executeUpdate()
        }
        return value
    }

    @Synchronized
    fun remove(bucket: String, id: String) {
        db.prepareStatement("DELETE FROM records WHERE bucket=? AND id=?").use {
            it.setString(1, bucket)
            it.setString(2, id)
            it.executeUpdate()
        }
    }

    fun event(data: JSONObject, id: String = UUID.randomUUID().toString()): JSONObject {
        val start = data.optString("start")
        val title = data.optString("title").trim()
        require(title.length in 1..500) { "请填写日程标题（最多 500 字）" }
        if (start.isNotEmpty())
            require(runCatching { LocalDateTime.parse(start) }.isSuccess) { "日期或时间无效" }
        val interval = data.optString("repeat", "none")
        require(
            interval in setOf("none", "daily", "weekly", "custom") &&
                (start.isNotEmpty() || interval == "none")
        ) {
            "重复日程需要开始日期"
        }
        val pattern = data.optJSONObject("pattern")?.takeIf { interval == "custom" }
        if (interval == "custom") {
            require(pattern != null && pattern.getInt("every") in 1..2)
            val days = pattern.getJSONArray("days")
            require(
                days.length() in 1..7 && (0 until days.length()).all { days.getInt(it) in 1..7 }
            )
            LocalDate.parse(pattern.getString("anchor"))
            if (!pattern.isNull("end")) LocalDate.parse(pattern.getString("end"))
        }
        val minutes = data.optInt("minutes")
        require(minutes in 0..10080) { "时长超出范围" }
        val kind = data.optString("kind", "活动")
        require(kind in setOf("活动", "课程", "截止", "考试"))
        return put(
            "events",
            id,
            obj(
                "title" to title,
                "start" to start,
                "minutes" to minutes,
                "location" to data.optString("location").take(500),
                "kind" to kind,
                "repeat" to interval,
                "pattern" to pattern,
                "notes" to data.optString("notes").take(32000),
                "source" to data.optString("source", "手动记录").take(1024),
                "updated" to System.currentTimeMillis(),
            ),
        )
    }

    fun importRows(rows: List<JSONObject>): JSONObject = transaction {
        fun due(row: JSONObject) =
            row.optString("start").takeIf(String::isNotEmpty)?.let {
                LocalDateTime.parse(it).atZone(zone).toInstant().toEpochMilli()
            } ?: 0
        val existing =
            list("events")
                .groupBy { TaskMatch.minute(due(it)) }
                .mapValuesTo(mutableMapOf()) { (_, rows) ->
                    rows.mapTo(mutableListOf()) { it.getString("title") }
                }
        var added = 0
        for (row in rows) {
            val stamp = due(row)
            val title = row.getString("title").trim()
            val titles = existing.getOrPut(TaskMatch.minute(stamp)) { mutableListOf() }
            if (titles.any { TaskMatch.same(it, stamp, title, stamp) }) continue
            event(row)
            titles += title
            added++
        }
        obj("added" to added, "skipped" to rows.size - added)
    }

    fun backup(): JSONObject = transaction {
        obj(
            "version" to 1,
            "buckets" to
                JSONObject().apply { backupBuckets.forEach { put(it, JSONArray(list(it))) } },
        )
    }

    fun restore(input: JSONObject): JSONObject = transaction {
        require(input.getInt("version") == 1) { "备份版本不支持" }
        val buckets = input.getJSONObject("buckets")
        backupBuckets.forEach { bucket ->
            val rows =
                (if (bucket == "sourceCache") buckets.optJSONArray(bucket) ?: JSONArray()
                    else buckets.getJSONArray(bucket))
                    .objects()
            require(rows.map { it.getString("id") }.toSet().size == rows.size)
            list(bucket).forEach { remove(bucket, it.getString("id")) }
            rows.forEach {
                if (bucket == "events") event(it, it.getString("id"))
                else put(bucket, it.getString("id"), it)
            }
        }
        list("jobs").forEach { remove("jobs", it.getString("id")) }
        generation++
        obj("count" to list("events").size)
    }

    @Synchronized override fun close() = db.close()

    companion object {
        val backupBuckets =
            listOf("events", "states", "sources", "receipts", "settings", "sourceCache")
    }
}

internal fun calendar(events: List<JSONObject>, states: List<JSONObject>): ByteArray {
    val lines =
        mutableListOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Woke//Scheduler//ZH-CN",
            "CALSCALE:GREGORIAN",
        )
    fun escape(s: String) =
        s.replace("\\", "\\\\")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\n", "\\n")
            .replace(",", "\\,")
            .replace(";", "\\;")
    val utc = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    events
        .filter { it.optString("start").isNotBlank() }
        .forEach { e ->
            val first = LocalDateTime.parse(e.getString("start"))
            val custom = e.optJSONObject("pattern")?.takeIf { e.optString("repeat") == "custom" }
            val start =
                if (custom == null) first
                else {
                    val anchor = LocalDate.parse(custom.getString("anchor"))
                    val days =
                        custom.getJSONArray("days").let { a -> (0 until a.length()).map(a::getInt) }
                    val interval = custom.getInt("every")
                    val until =
                        if (custom.isNull("end")) null else LocalDate.parse(custom.getString("end"))
                    (0L until interval * 7L).map(first::plusDays).firstOrNull { occurrence ->
                        val date = occurrence.toLocalDate()
                        val week =
                            date.with(
                                java.time.temporal.TemporalAdjusters.previousOrSame(
                                    DayOfWeek.MONDAY
                                )
                            )
                        date.dayOfWeek.value in days &&
                            (until == null || date <= until) &&
                            java.time.temporal.ChronoUnit.WEEKS.between(anchor, week) % interval ==
                                0L
                    } ?: return@forEach
                }
            val id = e.getString("id")
            val exceptions =
                states.filter { it.optString("event") == id && it.optString("state") == "skip" }
            if (
                e.optString("repeat") == "none" &&
                    exceptions.any { it.optString("date") == start.toLocalDate().toString() }
            )
                return@forEach
            lines +=
                listOfNotNull(
                    "BEGIN:VEVENT",
                    "UID:${escape(id)}@woke.local",
                    "DTSTAMP:${utc.format(Instant.ofEpochMilli(e.getLong("updated")))}",
                    "DTSTART:${utc.format(start.atZone(zone))}",
                    e.getLong("minutes")
                        .takeIf { it > 0 }
                        ?.let { "DTEND:${utc.format(start.plusMinutes(it).atZone(zone))}" },
                    "SUMMARY:${escape(e.getString("title"))}",
                    "LOCATION:${escape(e.optString("location"))}",
                    "DESCRIPTION:${escape(e.optString("notes"))}",
                )
            if (e.optString("repeat") in listOf("daily", "weekly", "custom")) {
                val pattern = e.optJSONObject("pattern")
                if (e.optString("repeat") == "custom" && pattern != null) {
                    val days = pattern.getJSONArray("days")
                    val labels = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
                    val weekdays =
                        (0 until days.length()).joinToString(",") { labels[days.getInt(it) - 1] }
                    val until =
                        pattern
                            .optString("end")
                            .takeIf { !pattern.isNull("end") && it.isNotBlank() }
                            ?.let {
                                ";UNTIL=" +
                                    utc.format(LocalDate.parse(it).atTime(23, 59, 59).atZone(zone))
                            }
                            .orEmpty()
                    lines +=
                        "RRULE:FREQ=WEEKLY;INTERVAL=${pattern.getInt("every")};BYDAY=$weekdays$until"
                } else lines += "RRULE:FREQ=${e.getString("repeat").uppercase()}"
                exceptions.forEach {
                    lines +=
                        "EXDATE:${utc.format(LocalDate.parse(it.getString("date")).atTime(start.toLocalTime()).atZone(zone))}"
                }
            }
            lines += "END:VEVENT"
        }
    lines += "END:VCALENDAR"
    return buildString {
            for (line in lines) {
                var bytes = 0
                line.codePoints().forEach { cp ->
                    val s = String(Character.toChars(cp))
                    val n = s.toByteArray().size
                    if (bytes + n > 75) {
                        append("\r\n ")
                        bytes = 1
                    }
                    append(s)
                    bytes += n
                }
                append("\r\n")
            }
        }
        .toByteArray()
}
