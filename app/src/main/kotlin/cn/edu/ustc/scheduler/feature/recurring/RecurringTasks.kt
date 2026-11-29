package cn.edu.ustc.scheduler.feature.recurring

import android.content.Context
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.feature.task.TaskMatch
import cn.edu.ustc.scheduler.feature.sync.DriveSync
import java.time.temporal.ChronoUnit
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Repeating tasks: the rules live in SharedPreferences("recurring"), and each occurrence becomes an
 * ordinary task keyed `repeat:<rule id>:<date>T<time>` through [TaskStore.upsertExternal], so it
 * gets a calendar event and a reminder and is completed on its own. Only what is near is created:
 * every occurrence in the next [HORIZON_DAYS] days, or else the rule's next one, so the lists show
 * this week's homework rather than a whole semester of it.
 *
 * Deleting one occurrence skips that week (its key is remembered like a deleted import); removing
 * the rule deletes its occurrences still to come and keeps those done or past. [sync] runs when the
 * app opens, during overnight maintenance, after boot and after a rule is added.
 */
object RecurringTasks {
    /** The source label of every occurrence; also how the delete dialog recognises one. */
    const val SOURCE = "重复任务"
    const val KEY_PREFIX = "repeat:"
    private const val HORIZON_DAYS = 7L
    private const val FILE = "recurring"
    private val KEY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
    private val lock = Any()
    internal fun preferences(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @JvmStatic
    fun rules(context: Context): List<RecurringRule> =
        RecurringRule.fromJson(preferences(context).getString("rules", "[]"))

    /** The current semester from the timetable sync, for "这学期", "第16周" and 单周 / 双周. */
    @JvmStatic
    fun term(context: Context): Term? {
        val semester = CampusRepository.load(context).snapshot?.semester ?: return null
        val first = semester.firstMonday ?: return null
        return if (semester.weekCount > 0) Term(first, semester.weekCount) else null
    }

    data class Saved(val added: Boolean, val next: LocalDateTime?)

    private val singleCount = Regex("一次(?=进度|报告|作业|组会|例会|总结|签到|汇报|记录|$)")

    private fun patternKey(rule: RecurringRule): String {
        val title = TaskMatch.key(rule.title).replace(singleCount, "")
        val phase = Math.floorMod(ChronoUnit.WEEKS.between(RecurringRule.monday(java.time.LocalDate.ofEpochDay(0)),
            RecurringRule.monday(rule.anchor)), rule.everyWeeks.toLong())
        val days = rule.days.map { it.value }.sorted().joinToString(",")
        return TaskStore.deliveryKey("repeat", "$title/$days/${rule.time}/${rule.everyWeeks}/$phase", 0L)
    }

    private fun overlaps(a: RecurringRule, b: RecurringRule): Boolean =
        (a.end == null || !a.end.isBefore(b.start)) && (b.end == null || !b.end.isBefore(a.start))

    @JvmStatic
    fun add(context: Context, store: TaskStore, rule: RecurringRule): LocalDateTime? = save(context, store, rule, false).next

    @JvmStatic
    fun save(context: Context, store: TaskStore, rule: RecurringRule, automatic: Boolean): Saved = synchronized(lock) {
        val prefs = preferences(context)
        val stopped = prefs.getStringSet("stopped", emptySet()).orEmpty()
        val key = patternKey(rule)
        if (automatic && key in stopped) return@synchronized Saved(false, null)
        val existing = rules(context)
        val same = existing.firstOrNull { it.id == rule.id || (patternKey(it) == key && overlaps(it, rule)) }
        if (same == null) {
            // Keep the commit result before materializing occurrences.
            @Suppress("UseKtx")
            val written = prefs.edit().putString("rules", RecurringRule.toJson(existing + rule))
                .putStringSet("stopped", stopped - key).commit()
            check(written)
            DriveSync.localChange(context)
        }
        val effective = same ?: rule
        syncRule(context,store, effective, now())
        Saved(same == null, effective.next(now()))
    }

    @JvmStatic
    fun remove(context: Context, store: TaskStore, ruleId: String) = synchronized(lock) {
        val prefs = preferences(context)
        val rules = rules(context)
        val rule = rules.firstOrNull { it.id == ruleId } ?: return@synchronized
        val stopped = prefs.getStringSet("stopped", emptySet()).orEmpty() + patternKey(rule)
        val now = System.currentTimeMillis()
        store.removeExternal(KEY_PREFIX + ruleId + ":") { _, completed, dueAt -> !completed && dueAt > now }
        @Suppress("UseKtx")
        val written = prefs.edit().putString("rules", RecurringRule.toJson(rules.filter { it.id != ruleId }))
            .putStringSet("stopped", stopped).commit()
        check(written)
        DriveSync.localChange(context)
    }

    @JvmStatic
    fun sync(context: Context, store: TaskStore) = synchronized(lock) {
        val now = now()
        rules(context).forEach { syncRule(context,store, it, now) }
    }

    internal fun <T> lockedForSync(block: () -> T) = synchronized(lock, block)

    internal fun replaceFromSync(context: Context, store: TaskStore, rule: RecurringRule) = synchronized(lock) {
        val rules=rules(context)
        val prefix=KEY_PREFIX+rule.id+":"
        store.removeExternal(prefix) { key, done, due ->
            val time=runCatching { LocalDateTime.parse(key.removePrefix(prefix)) }.getOrNull()
            !done && due>System.currentTimeMillis() && time!=null && (!rule.occursOn(time.toLocalDate()) || time.toLocalTime()!=rule.time)
        }
        check(preferences(context).edit().putString("rules",RecurringRule.toJson(rules.filterNot { it.id==rule.id }+rule)).commit())
        syncRule(context, store, rule, now(), refreshExisting = true)
    }

    private fun syncRule(context: Context, store: TaskStore, rule: RecurringRule, now: LocalDateTime, refreshExisting: Boolean = false) {
        val times = rule.occurrences(now, now.plusDays(HORIZON_DAYS)).ifEmpty { listOfNotNull(rule.next(now)) }
        val pending = times.filter { time ->
            val existing = store.getExternal(key(rule, time))
            existing == null || (refreshExisting && !existing.completed)
        }
        if (pending.isEmpty()) return
        val mirror = context.getSharedPreferences("sync_attributes", Context.MODE_PRIVATE)
        val attrs = mirror.getString("event/${rule.id}", null)?.let { org.json.JSONObject(it) }
        val tasks = pending.map { time ->
            occurrence(rule, time).apply {
                eventDurationMillis = (attrs?.optLong("minutes") ?: 0) * 60000
                eventLocation = attrs?.optString("location").orEmpty()
                val state = mirror.getString("state/${rule.id}@${time.toLocalDate()}", null)
                completed = state != null && org.json.JSONObject(state).optString("state") in setOf("skip", "done")
                if (completed) completedAt = System.currentTimeMillis()
            }
        }
        store.upsertExternal(tasks, pending.map { key(rule, it) })
    }

    fun key(rule: RecurringRule, at: LocalDateTime): String = KEY_PREFIX + rule.id + ":" + at.format(KEY_TIME)

    private fun occurrence(rule: RecurringRule, at: LocalDateTime) = Task().apply {
        title = rule.title
        source = SOURCE
        notes = listOf(rule.notes, rule.origin).filter(String::isNotBlank).joinToString("\n")
        originalText = rule.text
        dueAt = at.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
    }

    private fun now(): LocalDateTime = LocalDateTime.ofInstant(Instant.now(), CAMPUS_ZONE)
}
