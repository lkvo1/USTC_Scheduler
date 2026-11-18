package cn.edu.ustc.scheduler.feature.task

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingCopy
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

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
