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
import cn.edu.ustc.scheduler.ui.components.FilterChips
import cn.edu.ustc.scheduler.ui.components.SegmentedControl
import cn.edu.ustc.scheduler.ui.components.ToggleRow

@Composable
internal fun RecordTaskDialog(request: TaskDialogs.Record, onDismiss: () -> Unit) {
    var analyze by rememberSaveable { mutableStateOf(request.initial.isNotBlank()) }
    var processImage by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf(request.initial) }
    var repeating by rememberSaveable { mutableStateOf(false) }
    var repeatSentence by rememberSaveable { mutableStateOf("") }
    val title = rememberSaveable { mutableStateOf("") }
    val drafts = rememberSaveableStateHolder()
    var preview by remember { mutableStateOf<AnalysisPreview?>(null) }

    FormWindow(onDismissRequest = { if (preview != null) preview = null else onDismiss() }) {
        val controls: @Composable () -> Unit = {
            SegmentedControl(
                listOf("手动日程", "AI 处理日程"), selected = if (analyze) 1 else 0,
                onSelect = {
                    analyze = it == 1
                    if (!analyze && request.initial.isNotBlank() && title.value.isBlank()) title.value = text.trim()
                },
            )
            if (analyze) {
                FilterChips(
                    listOf("文字处理", "图片处理"), selected = if (processImage) 1 else 0,
                    onSelect = { processImage = it == 1 }, modifier = Modifier.padding(top = 12.dp),
                )
            } else {
                ToggleRow("重复任务", repeating, { repeating = it }, modifier = Modifier.padding(vertical = 4.dp))
            }
        }
        when {
            analyze && processImage -> drafts.SaveableStateProvider("image") {
                ImageScheduleForm(onDismiss, controls)
            }
            analyze -> TextScheduleForm(
                text = text, onTextChange = { text = it },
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
