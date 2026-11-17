package cn.edu.ustc.scheduler.feature.task

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.recurring.RecurrenceParser
import cn.edu.ustc.scheduler.feature.recurring.RecurringRule
import cn.edu.ustc.scheduler.feature.recurring.Term
import cn.edu.ustc.scheduler.ui.components.SegmentedControl
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Without a time in the sentence a repeating task is due at the end of the day, like other deadlines. */
private val END_OF_DAY: LocalTime = LocalTime.of(23, 59)
private val NEXT = DateTimeFormatter.ofPattern("M月d日 EEE HH:mm", Locale.CHINA)
private val END_DATE = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)

/**
 * "记录重复任务": one sentence ("这学期每周一上午9:45交电磁学C作业") fills the name, the weekdays,
 * every week / every other week, the time and the end; each field can then be changed, and a field
 * changed by hand no longer follows the sentence. The line under the sentence says how many times
 * it will come and when the next one is. A full-screen dialog on phones, like the task form.
 */
@Composable
internal fun RecurringForm(
    initial: String,
    titleState: MutableState<String>,
    term: Term?,
    onSave: (RecurringRule) -> Unit,
    onDismiss: () -> Unit,
    header: @Composable () -> Unit,
) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    val today = remember { LocalDate.now(CAMPUS_ZONE) }
    val termEnd = term?.last?.takeIf { !it.isBefore(today) }
    var sentence by rememberSaveable { mutableStateOf(initial) }
    var title by titleState
    var days by rememberSaveable { mutableStateOf(emptySet<DayOfWeek>()) }
    var time by rememberSaveable { mutableStateOf<LocalTime?>(null) }
    // 0 每周, 1 每两周, 2 单周, 3 双周 (the last two only when the semester's weeks are known).
    var cycle by rememberSaveable { mutableIntStateOf(0) }
    var start by rememberSaveable { mutableStateOf(today) }
    var end by rememberSaveable { mutableStateOf(termEnd) }
    var endNote by rememberSaveable { mutableStateOf(if (termEnd != null) "本学期结束" else null) }
    var pinned by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var missing by rememberSaveable { mutableStateOf<String?>(null) }
    var picker by remember { mutableIntStateOf(NONE) }

    fun follow(text: String) {
        val draft = RecurrenceParser.parse(text, today, term) ?: return
        if ("title" !in pinned) title = draft.title
        if ("days" !in pinned) days = draft.days
        if ("time" !in pinned) time = draft.time
        if ("cycle" !in pinned) cycle = when {
            draft.everyWeeks <= 1 -> 0
            draft.cycleName == "单周" && term != null -> 2
            draft.cycleName == "双周" && term != null -> 3
            else -> 1
        }
        if ("end" !in pinned && draft.end != null) {
            end = draft.end
            endNote = draft.endNote
        }
        start = draft.start
    }
    var appliedInitial by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(initial) {
        if (initial != appliedInitial) {
            appliedInitial = initial
            sentence = initial
            follow(initial)
        }
    }

    val rule = remember(title, days, time, cycle, start, end, sentence) {
        end?.takeIf { title.isNotBlank() && days.isNotEmpty() }?.let { last ->
            val firstDay = (0L..6L).map { start.plusDays(it) }.first { it.dayOfWeek in days }
            RecurringRule(
                id = UUID.randomUUID().toString(),
                title = title.trim(),
                days = days,
                time = time ?: END_OF_DAY,
                start = start,
                end = last,
                everyWeeks = if (cycle == 0) 1 else 2,
                anchor = when {
                    cycle == 2 && term != null -> term.firstMonday
                    cycle == 3 && term != null -> term.firstMonday.plusWeeks(1)
                    else -> RecurringRule.monday(firstDay)
                },
                cycleName = when (cycle) {
                    2 -> "单周"
                    3 -> "双周"
                    else -> "每两周"
                },
                text = sentence.trim(),
                createdAt = System.currentTimeMillis(),
            )
        }
    }
    val now = LocalDateTime.now(CAMPUS_ZONE)
    val next = rule?.next(now)
    // What the sentence was understood as, right under it; a missing part once 保存 was tapped.
    val summary = when {
        missing != null -> missing
        rule == null -> null
        next == null -> "结束日期前没有符合的日子"
        else -> "共 ${rule.remaining(now)} 次，下一次 ${next.format(NEXT)}"
    }

    FormLayout(
        title = "记录任务",
        onDismiss = onDismiss,
        confirm = "保存",
        onConfirm = {
            missing = when {
                title.isBlank() -> "请填写任务名称"
                days.isEmpty() -> "选好每周哪几天"
                end == null -> "选好到哪天结束"
                next == null -> "结束日期前没有符合的日子"
                else -> null
            }
            if (missing == null && rule != null) onSave(rule)
        },
    ) {
        header()
        OutlinedTextField(
            value = sentence,
            onValueChange = {
                sentence = it
                missing = null
                follow(it)
            },
            label = { Text("一句话描述") },
            placeholder = { Text("例如：这学期每周一上午9:45交电磁学C作业") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth().testTag("repeat_text"),
        )
        if (summary != null) {
            Text(
                summary,
                style = type.titleSmall,
                color = if (missing != null || next == null) colors.urgent else colors.primary,
                modifier = Modifier.padding(top = 8.dp),
            )
        } else {
            Text(
                "写清星期、时间和到什么时候，下面会自动填好，也可以直接改。",
                style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
        }

        OutlinedTextField(
            value = title,
            onValueChange = {
                title = it
                pinned = pinned + "title"
                missing = null
            },
            label = { Text("要完成什么？") },
            singleLine = true,
            isError = missing == "请填写任务名称",
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).testTag("repeat_title"),
        )

        FormLabel("重复", Modifier.padding(top = 20.dp, bottom = 8.dp))
        DayToggles(days) { day ->
            days = if (day in days) days - day else days + day
            pinned = pinned + "days"
            missing = null
        }
        SegmentedControl(
            if (term != null) listOf("每周", "每两周", "单周", "双周") else listOf("每周", "每两周"),
            selected = cycle,
            onSelect = {
                cycle = it
                pinned = pinned + "cycle"
            },
            modifier = Modifier.padding(top = 12.dp),
        )

        FormLabel("时间", Modifier.padding(top = 20.dp, bottom = 8.dp))
        PickerField(
            (time ?: END_OF_DAY).toString(),
            onClick = { picker = TIME },
            modifier = Modifier.fillMaxWidth(),
            description = "时间：" + (time ?: END_OF_DAY),
            style = type.bodyLarge.copy(fontFeatureSettings = "tnum"),
        )
        if (time == null) {
            Text("句子里没写时刻，先按 23:59。", style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }

        FormLabel("到哪天结束", Modifier.padding(top = 20.dp, bottom = 8.dp))
        val endText = end?.let { it.format(END_DATE) + (endNote?.let { note -> "（$note）" } ?: "") } ?: "选择结束日期"
        PickerField(endText, onClick = { picker = END }, modifier = Modifier.fillMaxWidth(), description = "结束：$endText")
        if (end == null && term == null) {
            Text(
                "登录统一身份认证并同步课表后，可以直接写“这学期”。",
                style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }

    when (picker) {
        TIME -> DueTimePicker(
            start = time ?: LocalTime.of(9, 0),
            onPick = {
                time = it
                pinned = pinned + "time"
                picker = NONE
            },
            onDismiss = { picker = NONE },
            title = "选择时间",
        )
        END -> DueDatePicker(
            start = end ?: today.plusWeeks(8),
            onPick = {
                end = it
                endNote = null
                pinned = pinned + "end"
                missing = null
                picker = NONE
            },
            onDismiss = { picker = NONE },
            title = "选择结束日期",
        )
    }
}

private const val NONE = 0
private const val TIME = 1
private const val END = 2

/** The seven weekdays as round toggles, chosen ones tonal; each reads as "周一" and so on. */
@Composable
private fun DayToggles(days: Set<DayOfWeek>, onToggle: (DayOfWeek) -> Unit) {
    val colors = UstcTheme.colors
    Row(Modifier.fillMaxWidth()) {
        RecurringRule.DAY_ORDER.forEach { day ->
            val on = day in days
            val name = RecurringRule.DAY_NAMES.getValue(day)
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = UstcDimens.touchTarget)
                    .toggleable(value = on, role = Role.Checkbox) { onToggle(day) }
                    .semantics { contentDescription = "周$name" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .then(if (on) Modifier.background(colors.tonal) else Modifier.border(UstcDimens.hairline, colors.outline, CircleShape)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(name, style = UstcTheme.typography.labelLarge, color = if (on) colors.onTonal else colors.onSurface)
                }
            }
        }
    }
}
