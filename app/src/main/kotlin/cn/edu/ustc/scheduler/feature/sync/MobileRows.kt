package cn.edu.ustc.scheduler.feature.sync

import android.content.Context
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.campus.CourseCache
import cn.edu.ustc.scheduler.feature.mail.MailRepository
import cn.edu.ustc.scheduler.feature.recurring.*
import cn.edu.ustc.scheduler.feature.watch.*
import cn.edu.ustc.scheduler.sync.*
import java.time.*
import org.json.JSONArray
import org.json.JSONObject

internal class MobileRows(private val app: Context, private val store: TaskStore) {
    private val mirror = app.getSharedPreferences("sync_attributes", Context.MODE_PRIVATE)
    private val courses = CourseCache(app).prefs

    private fun at(ms: Long) =
        if (ms <= 0) ""
        else
            Instant.ofEpochMilli(ms)
                .atZone(CAMPUS_ZONE)
                .toLocalDateTime()
                .withSecond(0)
                .withNano(0)
                .toString()

    private fun attributes(key: String) = JSONObject(mirror.getString(key, "{}") ?: "{}")

    private fun schoolActivity(key: String?) =
        key?.startsWith("exam:") == true || key?.startsWith("young:") == true

    private fun taskId(t: Task) =
        when {
            schoolActivity(t.importKey) -> "campus:" + t.importKey
            t.importKey?.startsWith("bb:") == true -> t.importKey
            else -> t.id
        }

    fun rows(): Rows = buildMap {
        for ((key, value) in courses.all) if (
            key.startsWith("course/") || key.startsWith("section/")
        )
            put(key, JSONObject(value as String))
        for ((key, value) in mirror.all) if (key.startsWith("state/") || key.startsWith("source/"))
            put(key, JSONObject(value as String))
        for (t in store.all()) {
            val repeat = t.importKey?.startsWith(RecurringTasks.KEY_PREFIX) == true
            val id =
                if (repeat) t.importKey.removePrefix(RecurringTasks.KEY_PREFIX).dropLast(17)
                else taskId(t)
            val start = at(t.dueAt)
            if (!repeat && !schoolActivity(t.importKey)) {
                val key = "event/$id"
                val fields =
                    attributes(key)
                        .put("title", t.title)
                        .put("start", start)
                        .put("source", t.source)
                        .put("notes", t.notes)
                        .put("minutes", t.eventDurationMillis / 60000)
                        .put("location", t.eventLocation)
                        .put("repeat", "none")
                        .put("pattern", JSONObject.NULL)
                        .put("priority", t.priority)
                if (!fields.has("kind"))
                    fields.put("kind", if (t.eventDurationMillis > 0) "活动" else "截止")
                put(key, fields)
            }
            val day = start.substringBefore('T')
            val key = "state/$id@$day"
            if (t.completed || containsKey(key))
                put(
                    key,
                    JSONObject()
                        .put("event", id)
                        .put("date", day)
                        .put(
                            "state",
                            if (t.completed)
                                if (get(key)?.optString("state") == "skip") "skip" else "done"
                            else "open",
                        ),
                )
        }
        for (rule in RecurringTasks.rules(app)) {
            val pattern =
                patternFields(JSONArray(RecurringRule.toJson(listOf(rule))).getJSONObject(0))
            val key = "event/" + rule.id
            val attrs = attributes(key)
            val mode =
                when {
                    rule.everyWeeks != 1 || rule.end != null -> "custom"
                    attrs.optString("repeat") == "daily" && rule.days.size == 7 -> "daily"
                    attrs.optString("repeat") == "weekly" &&
                        rule.days == setOf(rule.start.dayOfWeek) -> "weekly"
                    else -> "custom"
                }
            val start = rule.start.atTime(rule.time).toString()
            put(
                key,
                attrs
                    .put("repeat", mode)
                    .put("pattern", if (mode == "custom") pattern else JSONObject.NULL)
                    .put("minutes", attrs.optInt("minutes"))
                    .put("kind", attrs.optString("kind", "截止"))
                    .put("location", attrs.optString("location"))
                    .put("source", attrs.optString("source", "重复任务"))
                    .put("title", rule.title)
                    .put("notes", rule.notes)
                    .put("start", start),
            )
        }
        for (w in PageSubscriptions.all(app)) {
            val key = "source/" + fingerprint("page:" + w.url)
            put(
                key,
                JSONObject()
                    .put("type", "page")
                    .put("address", w.url)
                    .put("name", w.name)
                    .put("enabled", w.enabled)
                    .put("frequency", w.minutes),
            )
        }
        val email = MailRepository.load(app).address
        if (email.isNotBlank()) {
            val key = "source/" + fingerprint("mail:$email")
            put(
                key,
                (get(key) ?: JSONObject()).put("type", "mail").put("address", email).also {
                    if (!it.has("name")) it.put("name", email)
                    if (!it.has("frequency")) it.put("frequency", 120)
                },
            )
        }
    }

    fun apply(key: String, row: JSONObject?) {
        val id = key.substringAfter('/')
        when (key.substringBefore('/')) {
            "course",
            "section" -> courses.edit().putString(key, row?.toString()).apply()
            "source" -> source(key, id, row)
            "event" -> event(key, id, row)
            "state" -> {
                mirror.edit().putString(key, row?.toString()).apply()
                val event = id.substringBeforeLast('@')
                val target =
                    find(event)
                        ?: RecurringTasks.rules(app)
                            .firstOrNull { it.id == event }
                            ?.let { rule ->
                                val day = id.substringAfterLast('@')
                                if (day.isEmpty()) null
                                else
                                    store.getExternal(
                                        RecurringTasks.key(
                                            rule,
                                            LocalDate.parse(day).atTime(rule.time),
                                        )
                                    )
                            }
                if (
                    target != null &&
                        id.substringAfterLast('@') == at(target.dueAt).substringBefore('T')
                )
                    store.setCompleted(target.id, row?.optString("state") in listOf("skip", "done"))
            }
        }
    }

    private fun find(id: String) = store.get(id) ?: store.getExternal(id.removePrefix("campus:"))

    private fun event(key: String, id: String, row: JSONObject?) {
        val rule = RecurringTasks.rules(app).firstOrNull { it.id == id }
        val task = find(id)
        if (row == null) {
            if (rule != null) RecurringTasks.remove(app, store, id)
            if (task != null) store.delete(task.id)
            mirror.edit().remove(key).apply()
            return
        }
        mirror.edit().putString(key, row.toString()).apply()
        if (row.optString("repeat", "none") != "none") {
            val data = patternFor(row).put("id", id)
            val next =
                RecurringRule.fromJson(JSONArray().put(data).toString())
                    .single()
                    .copy(
                        text = rule?.text.orEmpty(),
                        origin = rule?.origin.orEmpty(),
                        createdAt = rule?.createdAt ?: 0,
                    )
            RecurringTasks.replaceFromSync(app, store, next)
            if (task != null) store.delete(task.id, false)
        } else {
            if (rule != null) RecurringTasks.remove(app, store, id)
            val t = task ?: Task().also { it.id = id }
            t.title = row.getString("title")
            t.source = row.optString("source")
            t.notes = row.optString("notes")
            t.eventLocation = row.optString("location")
            t.eventDurationMillis = row.optLong("minutes") * 60000
            t.dueAt =
                row.optString("start").takeIf(String::isNotEmpty)?.let {
                    LocalDateTime.parse(it).atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
                } ?: 0
            t.priority = row.optInt("priority", t.priority)
            if (task == null && id.startsWith("bb:")) store.upsertExternal(listOf(t), listOf(id))
            else store.save(t)
        }
    }

    private fun source(key: String, id: String, row: JSONObject?) {
        val existing = PageSubscriptions.all(app).find { fingerprint("page:" + it.url) == id }
        if (row == null) {
            if (existing != null) {
                PageSubscriptions.delete(app, existing.id)
                PageJobs.schedule(app, existing.id)
            }
            val address = MailRepository.load(app).address
            if (address.isNotBlank() && fingerprint("mail:$address") == id)
                MailRepository.applySyncedAddress(app, "")
            mirror.edit().remove(key).apply()
        } else if (row.getString("type") == "page") {
            val minutes = row.optInt("frequency", 60)
            val hours = PageSubscriptions.intervals.minBy { kotlin.math.abs(it * 60 - minutes) }
            val w =
                PageSubscriptions.save(
                    app,
                    existing,
                    row.optString("name"),
                    row.getString("address"),
                    hours,
                    row.optBoolean("enabled", true),
                    minutes,
                )
            PageJobs.schedule(app, w.id)
        } else {
            mirror.edit().putString(key, row.toString()).apply()
            if (MailRepository.load(app).address.isEmpty())
                MailRepository.applySyncedAddress(app, row.getString("address"))
        }
    }
}
