package cn.edu.ustc.scheduler.feature.recurring

import android.content.Context
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.feature.task.HomeworkMatch
import cn.edu.ustc.scheduler.triage.KeywordJudge
import cn.edu.ustc.scheduler.triage.TriageMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID
import java.util.function.BooleanSupplier

object NotificationSchedules {
    data class Delivery(val added: Int, val explanation: String)
    private val needsTerm = Regex("单周|双周|(?:这|本|整个)学期|第[\\s零〇一二两三四五六七八九十0-9]+周")
    private val withdrawn = Regex("取消|暂停|不再|无需|不用|已经结束|已结束|[?？]")
    private val sections = Regex("[。；;\\n]+|[，,](?=\\s*(?:明天|后天|每周|每天|每两周|下周[一二三四五六日天]))")

    fun rule(sentence: String, receivedAt: Long, source: String, term: Term?): RecurringRule? {
        if (withdrawn.containsMatchIn(sentence) || (term == null && needsTerm.containsMatchIn(sentence))) return null
        val day = Instant.ofEpochMilli(receivedAt).atZone(CAMPUS_ZONE).toLocalDate()
        val draft = RecurrenceParser.parse(sentence, day, term) ?: return null
        if (draft.title.isBlank() || draft.days.isEmpty()) return null
        return RecurringRule(
            id = UUID.randomUUID().toString(), title = draft.title.take(120), days = draft.days,
            time = draft.time ?: LocalTime.of(23, 59), start = draft.start,
            end = if (draft.endNote == "本学期结束" && !needsTerm.containsMatchIn(sentence)) null else draft.end,
            everyWeeks = draft.everyWeeks, anchor = draft.anchor ?: RecurringRule.monday(draft.start),
            cycleName = draft.cycleName, text = sentence, origin = source, createdAt = receivedAt,
        ).takeIf { it.next(LocalDateTime.now(CAMPUS_ZONE)) != null }
    }

    @JvmStatic
    @JvmOverloads
    fun receive(context: Context, store: TaskStore, text: String, source: String, at: Long, allowed: BooleanSupplier,
                requireAiSuccess: Boolean = false, retry: Boolean = false, sourceNotes: (String) -> String = { it }): Delivery {
        val key = TaskStore.deliveryKey(source, text, at)
        if (!allowed.asBoolean) return Delivery(0, "已停止导入")
        if (store.importedDelivery(key)) return Delivery(0, "这条消息已处理")
        val result = recognize(context, text, source, at, allowed, requireAiSuccess, retry, sourceNotes)
        if (!allowed.asBoolean) return Delivery(0, "已停止导入")
        if (result.tasks.isEmpty() && result.rules.isEmpty() && HomeworkMatch.chatSource(source) &&
            '交' in text && CampusRepository.bbEnabled(context)) {
            val config = TriageService.load(context)
            if (config.mode == TriageMode.KEYWORD && config.keyword.requireDate) {
                // Keep the user's trigger/exclusion rules. Undated homework can supplement BB
                // in either arrival order without adding unrelated messages to their schedule.
                val undated = KeywordJudge.judge(config.keyword.copy(requireDate = false), text, source, at, config.firstTeachingMonday)
                    .tasks.filter { it.dueAt == 0L && HomeworkMatch.isNotice(it) }
                if (undated.isNotEmpty() && allowed.asBoolean) {
                    store.finishDelivery(key, undated, text, source, true)
                    return Delivery(0, "群通知已交给 BB 作业匹配")
                }
            }
        }
        val added = result.rules.count { RecurringTasks.save(context, store, it, automatic = true).added }
        return Delivery(added + store.finishDelivery(key, result.tasks, text, source), result.explanation)
    }

    internal data class Candidates(val tasks: List<Task>, val rules: List<RecurringRule>, val explanation: String)

    internal fun recognize(context: Context, text: String, source: String, at: Long, allowed: BooleanSupplier,
                           requireAiSuccess: Boolean, retry: Boolean, sourceNotes: (String) -> String = { it }): Candidates {
        val repeating = RecurrenceParser.looksRecurring(text)
        val term = if (repeating) RecurringTasks.term(context) else null
        val parts = if (repeating) {
            val (patterns, ordinary) = text.split(sections).map(String::trim).filter(String::isNotBlank)
                .partition(RecurrenceParser::looksRecurring)
            patterns.distinct() + listOfNotNull(ordinary.joinToString("\n").takeIf(String::isNotBlank))
        } else listOf(text)
        val rules = mutableListOf<RecurringRule>()
        val tasks = mutableListOf<Task>()
        val explanations = linkedSetOf<String>()
        for (part in parts) {
            if (!allowed.asBoolean) return Candidates(emptyList(), emptyList(), "已停止导入")
            val isRepeat = RecurrenceParser.looksRecurring(part)
            val parsedRule = if (isRepeat) rule(part, at, source, term) ?: continue else null
            val decision = TriageService.judge(context, part, source, at, isRepeat, requireAiSuccess, retry)
            if (decision.error != null && (requireAiSuccess || !decision.fallback)) throw IllegalStateException("识别模型暂时不可用")
            explanations += if (parsedRule != null && decision.isTask) parsedRule.summary() else decision.explanation
            if (!decision.isTask) continue
            if (parsedRule != null) rules += parsedRule.copy(notes = sourceNotes(parsedRule.notes))
            else decision.tasks.forEach { task ->
                task.notes = sourceNotes(task.notes)
                tasks += task
            }
        }
        return Candidates(tasks, rules, explanations.joinToString("；").take(200).ifBlank { "没有可添加的日程" })
    }
}
