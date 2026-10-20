package cn.edu.ustc.scheduler.feature.task

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.feature.recurring.RecurrenceParser
import cn.edu.ustc.scheduler.ui.components.CardTone
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/** The previewed result, which tasks the schedule already has, and the exact text it was judged from. */
private class Preview(val text: String, val tasks: List<Task>, val existing: List<Boolean>) {
    val fresh: Int get() = tasks.indices.count { !existing.getOrElse(it) { false } }
}

/**
 * "从文字提取日程": the text (pasted, shared or selected elsewhere), judged with the saved
 * recognition mode by [extractor]; then "识别到 N 项日程" with each task and its deadline, saved
 * only on "保存日程". A task the schedule already has (same task, same time) is marked and not
 * saved again. "返回修改", the back arrow and Back return to the text. Text that repeats ("每周一…")
 * also offers "记成重复任务", which moves it to the repeating-task form.
 */
@Composable
internal fun ExtractDialog(
    initial: String,
    extractor: Extractor,
    onSave: (String, List<Task>) -> Unit,
    onRepeat: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    var text by remember { mutableStateOf(initial) }
    var judging by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Preview?>(null) }
    // An AI judge can answer after the dialog has closed; that answer is dropped.
    val open = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { open[0] = false } }

    val shown = preview
    FormDialog(
        title = if (shown == null) "从文字提取日程" else "识别到 ${shown.tasks.size} 项日程",
        onDismiss = onDismiss,
        onBack = if (shown == null) null else ({ preview = null }),
    ) {
        if (shown == null) {
            Text("粘贴群通知、作业要求或活动安排。先预览，再保存。", style = type.bodyMedium, color = colors.onSurfaceVariant)
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    problem = null
                },
                placeholder = { Text("例如：明天下午3点前提交实验报告") },
                minLines = 4,
                maxLines = 12,
                isError = problem != null,
                supportingText = problem?.let { message -> { Text(message) } },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("extract_text"),
            )
            if (RecurrenceParser.looksRecurring(text)) {
                SurfaceCard(Modifier.padding(top = 12.dp), tone = CardTone.Notice) {
                    Text("这是重复的安排", style = type.titleMedium, color = colors.onHoneyContainer)
                    Text(
                        "记成重复任务后，每一次都会自动加进日程并提醒，不用每周再记。",
                        style = type.bodyMedium, color = colors.onHoneyContainer, modifier = Modifier.padding(top = 2.dp),
                    )
                    PillButton("记成重复任务", onClick = { onRepeat(text.trim()) }, modifier = Modifier.padding(top = 12.dp))
                }
            }
            PillButton(
                if (judging) "正在识别…" else "提取并预览",
                enabled = !judging,
                onClick = {
                    val raw = text.trim()
                    if (raw.isEmpty()) {
                        problem = "先输入一段文字"
                    } else {
                        judging = true
                        extractor.extract(raw) { outcome ->
                            if (open[0]) {
                                judging = false
                                if (outcome.tasks.isEmpty()) problem = outcome.problem else preview = Preview(raw, outcome.tasks, outcome.existing)
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
        } else {
            shown.tasks.forEachIndexed { index, task ->
                val existing = shown.existing.getOrElse(index) { false }
                if (index > 0) HorizontalDivider(thickness = UstcDimens.hairline, color = colors.hairline)
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    Text(task.title, style = type.bodyLarge, color = if (existing) colors.onSurfaceVariant else colors.onSurface)
                    Text(
                        if (task.dueAt == 0L) "待确认截止时间" else TaskText.due(task.dueAt),
                        style = type.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    if (!task.notes.isNullOrBlank()) {
                        Text(task.notes, style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (existing) {
                        Text("日程里已经有了，不会重复保存", style = type.labelMedium, color = colors.primary, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            // Duplicates are passed along too: TaskStore skips them again under its lock and counts them.
            PillButton(
                if (shown.fresh == 0) "都已在日程里" else "保存日程",
                onClick = { onSave(shown.text, shown.tasks) },
                enabled = shown.fresh > 0,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            PillButton("返回修改", onClick = { preview = null }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), primary = false)
        }
    }
}
