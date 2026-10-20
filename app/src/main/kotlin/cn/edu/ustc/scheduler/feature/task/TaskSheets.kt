package cn.edu.ustc.scheduler.feature.task

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingCopy
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.util.Locale

/**
 * A task's details in a bottom sheet: source, deadline and calendar state, notes and the text it
 * came from, "先做一小步" while it is not done, and 删除 / 编辑. Swiping down or Back closes it.
 */
@Composable
internal fun DetailSheet(task: Task, actions: DetailActions, onDismiss: () -> Unit) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    TaskSheet(onDismiss) { close ->
        Text(
            task.title,
            style = type.headlineSmall,
            color = colors.onSurface,
            modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
        )
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp)) {
            Fact("来源", task.source.orEmpty().ifBlank { "手动记录" })
            Fact("截止", if (task.dueAt == 0L) "待确认" else TaskText.due(task.dueAt), numerals = task.dueAt != 0L)
            Fact("日历", if (task.calendarEventId > 0) "已同步系统日历" else "尚未同步")
        }
        if (!task.notes.isNullOrBlank()) {
            Text(task.notes, style = type.bodyLarge, color = colors.onSurface, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp))
        }
        if (!task.originalText.isNullOrBlank()) {
            FormLabel("原始文字", Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 4.dp))
            Text(task.originalText, style = type.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp))
        }
        if (!task.completed) {
            // 先做一小步 (docs/modules/wellbeing.md) opens its own page.
            Row(
                Modifier
                    .padding(start = 20.dp, top = 12.dp)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(UstcDimens.fieldCorner))
                    .clickable(role = Role.Button) { close { actions.firstStep() } }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(WellbeingCopy.FIRST_STEP_LINK, style = type.labelLarge, color = colors.primary)
                Icon(UstcIcons.ChevronRight, contentDescription = null, tint = colors.primary, modifier = Modifier.padding(start = 2.dp).size(18.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { close { actions.delete() } }) { Text("删除", style = type.labelLarge, color = colors.urgent) }
            Spacer(Modifier.weight(1f))
            PillButton("编辑", onClick = { close { actions.edit() } }, modifier = Modifier.widthIn(min = 112.dp))
        }
    }
}

/** A label and its value on one line; the label column keeps the values aligned. */
@Composable
private fun Fact(label: String, value: String, numerals: Boolean = false) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Text(label, style = type.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.widthIn(min = 56.dp).padding(top = 1.dp, end = 12.dp))
        Text(
            value,
            style = if (numerals) type.bodyLarge.copy(fontFeatureSettings = "tnum") else type.bodyLarge,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * For a task past its deadline: when it was due, then 改到… / 已经交了 / 不做了 / 查看详情.
 * The wording says when it was due rather than how late it is (docs/modules/wellbeing.md).
 */
@Composable
internal fun OverdueSheet(task: Task, actions: OverdueActions, onDismiss: () -> Unit) {
    val now = remember { System.currentTimeMillis() }
    val choices = remember { Overdue.choices(task.dueAt, now) }
    TaskSheet(onDismiss) { close ->
        SheetTitle(task.title, supporting = Overdue.label(task.dueAt, now))
        Spacer(Modifier.height(8.dp))
        choices.forEach { choice -> SheetAction("改到" + choice.label) { close { actions.reschedule(choice) } } }
        SheetAction("改到别的时间…") { close { actions.pickTime() } }
        SheetAction("已经交了") { close { actions.submitted() } }
        SheetAction("不做了") { close { actions.drop() } }
        HorizontalDivider(Modifier.padding(horizontal = 24.dp), thickness = UstcDimens.hairline, color = UstcTheme.colors.hairline)
        SheetAction("查看详情") { close { actions.details() } }
    }
}

/**
 * The morning plan or evening review: the planner's text set as headings, numbered tasks and
 * notes, then 知道了 (and 记一下今天 in the evening when check-ins are on).
 */
@Composable
internal fun PlanSheet(title: String, summary: String, checkIn: Runnable?, onDismiss: () -> Unit) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    val lines = remember(summary) { PlanText.lines(summary) }
    TaskSheet(onDismiss) { close ->
        SheetTitle(title)
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp)) {
            lines.forEachIndexed { index, line ->
                when (line.kind) {
                    PlanLineKind.Heading -> FormLabel(line.text, Modifier.padding(top = if (index == 0) 0.dp else 16.dp, bottom = 4.dp))
                    PlanLineKind.Item -> Text(line.text, style = type.bodyLarge, color = colors.onSurface, modifier = Modifier.padding(vertical = 2.dp))
                    PlanLineKind.Note -> Text(line.text, style = type.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = if (index == 0) 0.dp else 8.dp))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (checkIn != null) PillButton("记一下今天", onClick = { close { checkIn.run() } }, modifier = Modifier.weight(1f), primary = false)
            PillButton("知道了", onClick = { close {} }, modifier = Modifier.weight(1f))
        }
    }
}

/**
 * The hour of the morning plan or evening review notice: the 24 hours as a grid of chips, the
 * current one filled; one tap sets it and closes the sheet.
 */
@Composable
internal fun HourSheet(evening: Boolean, current: Int, onChoose: (Int) -> Unit, onDismiss: () -> Unit) {
    val columns = if (LocalWideWindow.current) 6 else 4
    TaskSheet(onDismiss) { close ->
        SheetTitle(
            if (evening) "晚间复盘时间" else "早间计划时间",
            supporting = if (evening) "每天这个时间提醒复盘今天、安排明天。" else "每天这个时间推送今天的任务和优先级。",
        )
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) {
            (0 until 24).chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { hour -> HourChip(hour, hour == current, Modifier.weight(1f)) { close { onChoose(hour) } } }
                }
            }
        }
    }
}

/** A 40dp chip like the filter chips (the chosen hour tonal, the others outlined); the touch area still reaches 48dp. */
@Composable
private fun HourChip(hour: Int, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = UstcTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Box(modifier.minimumInteractiveComponentSize().padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Text(
            String.format(Locale.CHINA, "%02d:00", hour),
            style = UstcTheme.typography.numerals,
            color = if (on) colors.onTonal else colors.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clip(shape)
                .then(if (on) Modifier.background(colors.tonal) else Modifier.border(UstcDimens.hairline, colors.outline, shape))
                .semantics { selected = on }
                .clickable(role = Role.RadioButton, onClick = onClick)
                .padding(vertical = 9.dp),
        )
    }
}
