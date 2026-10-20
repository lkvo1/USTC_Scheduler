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
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/** The previewed result and the exact text it was judged from, which is saved with it. */
private class Preview(val text: String, val tasks: List<Task>)

/**
 * "从文字提取日程": the text (pasted, shared or selected elsewhere), judged with the saved
 * recognition mode by [extractor]; then "识别到 N 项日程" with each task and its deadline, saved
 * only on "保存日程". "返回修改", the back arrow and Back return to the text.
 */
@Composable
internal fun ExtractDialog(initial: String, extractor: Extractor, onSave: (String, List<Task>) -> Unit, onDismiss: () -> Unit) {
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
                                if (outcome.tasks.isEmpty()) problem = outcome.problem else preview = Preview(raw, outcome.tasks)
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
        } else {
            shown.tasks.forEachIndexed { index, task ->
                if (index > 0) HorizontalDivider(thickness = UstcDimens.hairline, color = colors.hairline)
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    Text(task.title, style = type.bodyLarge, color = colors.onSurface)
                    Text(
                        if (task.dueAt == 0L) "待确认截止时间" else TaskText.due(task.dueAt),
                        style = type.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    if (!task.notes.isNullOrBlank()) {
                        Text(task.notes, style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            PillButton("保存日程", onClick = { onSave(shown.text, shown.tasks) }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
            PillButton("返回修改", onClick = { preview = null }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), primary = false)
        }
    }
}
