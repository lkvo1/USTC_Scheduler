package cn.edu.ustc.scheduler.feature.recurring

import android.content.Context
import androidx.core.content.edit
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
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
 * app opens, before the morning and evening plans, after boot and after a rule is added.
 */
object RecurringTasks {
    /** The source label of every occurrence; also how the delete dialog recognises one. */
    const val SOURCE = "重复任务"
    const val KEY_PREFIX = "repeat:"
    private const val HORIZON_DAYS = 7L
    private const val FILE = "recurring"
    private val KEY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
    private val lock = Any()

    @JvmStatic
    fun rules(context: Context): List<RecurringRule> =
        RecurringRule.fromJson(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("rules", "[]"))

    /** The current semester from the timetable sync, for "这学期", "第16周" and 单周 / 双周. */
    @JvmStatic
    fun term(context: Context): Term? {
        val semester = CampusRepository.load(context).snapshot?.semester ?: return null
        val first = semester.firstMonday ?: return null
        return if (semester.weekCount > 0) Term(first, semester.weekCount) else null
    }

    /** Saves [rule] and creates its first occurrences; returns the next one, if any is left. */
    @JvmStatic
    fun add(context: Context, store: TaskStore, rule: RecurringRule): LocalDateTime? {
        synchronized(lock) { write(context, rules(context).filter { it.id != rule.id } + rule) }
        sync(context, store)
        return rule.next(now())
    }

    /** Stops [ruleId]: deletes its occurrences not done and not yet due, keeps the rest. */
    @JvmStatic
    fun remove(context: Context, store: TaskStore, ruleId: String) {
        synchronized(lock) { write(context, rules(context).filter { it.id != ruleId }) }
        val now = System.currentTimeMillis()
        store.removeExternal(KEY_PREFIX + ruleId + ":") { _, completed, dueAt -> !completed && dueAt > now }
    }

    /** Creates the occurrences now due to appear. Safe to call often: existing keys are left alone. */
    @JvmStatic
    fun sync(context: Context, store: TaskStore) {
        val now = now()
        val tasks = ArrayList<Task>()
        val keys = ArrayList<String>()
        for (rule in rules(context)) {
            val soon = rule.occurrences(now, now.plusDays(HORIZON_DAYS)).ifEmpty { listOfNotNull(rule.next(now)) }
            for (at in soon) {
                val key = key(rule, at)
                // Already created (maybe edited by the user since), or the same task was recorded another way.
                if (store.getExternal(key) != null) continue
                val task = occurrence(rule, at)
                if (store.findDuplicate(task) != null) continue
                tasks += task
                keys += key
            }
        }
        if (tasks.isNotEmpty()) store.upsertExternal(tasks, keys, false, true)
    }

    fun key(rule: RecurringRule, at: LocalDateTime): String = KEY_PREFIX + rule.id + ":" + at.format(KEY_TIME)

    private fun occurrence(rule: RecurringRule, at: LocalDateTime) = Task().apply {
        title = rule.title
        source = SOURCE
        notes = rule.notes
        originalText = rule.text
        dueAt = at.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
    }

    private fun write(context: Context, rules: List<RecurringRule>) {
        // commit(): the device checks add and remove rules in a process that may end right after.
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) {
            putString("rules", RecurringRule.toJson(rules))
        }
    }

    private fun now(): LocalDateTime = LocalDateTime.ofInstant(Instant.now(), CAMPUS_ZONE)
}
