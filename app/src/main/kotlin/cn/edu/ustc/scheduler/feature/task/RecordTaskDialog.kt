package cn.edu.ustc.scheduler.feature.task

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.components.SegmentedControl
import cn.edu.ustc.scheduler.ui.components.ToggleRow

@Composable
internal fun RecordTaskDialog(request: TaskDialogs.Record, onDismiss: () -> Unit) {
    var analyze by rememberSaveable { mutableStateOf(request.initial.isNotBlank()) }
    var repeating by rememberSaveable { mutableStateOf(false) }
    var repeatSentence by rememberSaveable { mutableStateOf("") }
    val title = rememberSaveable { mutableStateOf("") }
    val drafts = rememberSaveableStateHolder()
    var preview by remember { mutableStateOf<AnalysisPreview?>(null) }

    FormWindow(onDismissRequest = { if (preview != null) preview = null else onDismiss() }) {
        val controls: @Composable () -> Unit = {
            SegmentedControl(
                listOf("手动记录", if (request.initial.isBlank()) "AI 图片日程" else "识别文字"), selected = if (analyze) 1 else 0,
                onSelect = {
                    analyze = it == 1
                    if (!analyze && title.value.isBlank()) title.value = request.initial.trim()
                },
            )
            if (!analyze) {
                ToggleRow("重复任务", repeating, { repeating = it }, modifier = Modifier.padding(vertical = 4.dp))
            }
        }
        when {
            analyze && request.initial.isBlank() -> ImageScheduleForm(onDismiss, controls)
            analyze -> SharedTextForm(
                text = request.initial,
                shown = preview, onPreview = { preview = it }, extractor = request.extractor,
                onSave = { raw, tasks -> onDismiss(); request.onImport.save(raw, tasks) },
                onRepeat = { sentence ->
                    repeatSentence = sentence
                    repeating = true
                    analyze = false
                },
                onDismiss = onDismiss, header = controls,
            )
            repeating -> drafts.SaveableStateProvider("repeat") {
                RecurringForm(
                    initial = repeatSentence, titleState = title, term = request.term,
                    onSave = { rule -> onDismiss(); request.onRepeat.accept(rule) }, onDismiss = onDismiss, header = controls,
                )
            }
            else -> drafts.SaveableStateProvider("single") {
                EditTaskForm(
                    null, title, onSave = { onDismiss(); request.onSave.accept(it) }, onDismiss = onDismiss, header = controls,
                )
            }
        }
    }
}
