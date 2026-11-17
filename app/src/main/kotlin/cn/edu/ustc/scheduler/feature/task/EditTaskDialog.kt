package cn.edu.ustc.scheduler.feature.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.ui.components.LinkText
import cn.edu.ustc.scheduler.ui.components.SegmentedControl
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.LocalDate
import java.time.LocalTime

/** Which picker is open over the form; [chained] means the date picker goes on to the time. */
private sealed interface DuePicker {
    data class Date(val chained: Boolean) : DuePicker
    data class Time(val date: LocalDate) : DuePicker
}

/**
 * The single-task form: the name, the deadline (Material date and time pickers, a new
 * one starting at tomorrow 18:00), the priority and notes. A full-screen dialog on phones.
 */
@Composable
internal fun EditTaskForm(
    task: Task?,
    titleState: MutableState<String>,
    onSave: (TaskEdit) -> Unit,
    onDismiss: () -> Unit,
    header: @Composable () -> Unit = {},
) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    var title by titleState
    var notes by rememberSaveable { mutableStateOf(task?.notes.orEmpty()) }
    var due by rememberSaveable { mutableLongStateOf(task?.dueAt ?: 0L) }
    var priority by rememberSaveable { mutableIntStateOf((task?.priority ?: 2).coerceIn(1, 3)) }
    var missingTitle by rememberSaveable { mutableStateOf(false) }
    var picker by remember { mutableStateOf<DuePicker?>(null) }

    FormLayout(
        title = if (task == null) "记录任务" else "编辑日程",
        onDismiss = onDismiss,
        confirm = "保存",
        onConfirm = {
            if (title.isBlank()) missingTitle = true
            else onSave(TaskEdit(title.trim(), notes.trim(), due, priority))
        },
    ) {
        header()
        OutlinedTextField(
            value = title,
            onValueChange = {
                title = it
                missingTitle = false
            },
            label = { Text("要完成什么？") },
            singleLine = true,
            isError = missingTitle,
            supportingText = if (missingTitle) ({ Text("请填写任务名称") }) else null,
            modifier = Modifier.fillMaxWidth().testTag("task_title"),
        )

        FormLabel("截止时间", Modifier.padding(top = 20.dp, bottom = 8.dp))
        if (due == 0L) {
            PickerField("选择截止日期与时间", onClick = { picker = DuePicker.Date(chained = true) }, modifier = Modifier.fillMaxWidth())
            Text(
                "没有截止时间的日程不写入日历，也不会提醒。",
                style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickerField(
                    TaskText.date(due), onClick = { picker = DuePicker.Date(chained = false) },
                    modifier = Modifier.weight(1.5f), description = "截止日期：" + TaskText.date(due),
                )
                PickerField(
                    TaskText.time(due), onClick = { picker = DuePicker.Time(TaskText.pickerStart(due, 0L)) },
                    modifier = Modifier.weight(1f), description = "截止时间：" + TaskText.time(due), style = type.bodyLarge.copy(fontFeatureSettings = "tnum"),
                )
            }
            // Shifted by the link's own 4dp padding so its text lines up with the fields.
            LinkText("暂不设置截止时间", onClick = { due = 0L }, modifier = Modifier.offset(x = (-4).dp))
        }

        // The link above already brings its 48dp touch height.
        FormLabel("优先级", Modifier.padding(top = if (due == 0L) 20.dp else 8.dp, bottom = 8.dp))
        SegmentedControl(TaskText.PRIORITIES, selected = priority - 1, onSelect = { priority = it + 1 })
        Text(TaskText.priorityNote(priority), style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))

        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("补充说明（可选）") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).testTag("task_notes"),
        )
    }

    when (val open = picker) {
        is DuePicker.Date -> DueDatePicker(
            start = TaskText.pickerStart(due, System.currentTimeMillis()),
            onPick = { date ->
                // A new deadline goes on to its time; a changed date keeps the time already set.
                if (open.chained) picker = DuePicker.Time(date)
                else {
                    due = TaskText.millis(date, TaskText.timeStart(due))
                    picker = null
                }
            },
            onDismiss = { picker = null },
        )
        is DuePicker.Time -> DueTimePicker(
            start = TaskText.timeStart(due),
            onPick = { time ->
                due = TaskText.millis(open.date, time)
                picker = null
            },
            onDismiss = { picker = null },
        )
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DueDatePicker(start: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit, title: String = "选择截止日期") {
    val state = rememberDatePickerState(initialSelectedDateMillis = TaskText.pickerMillis(start))
    val pickerColors = DatePickerDefaults.colors(containerColor = UstcTheme.colors.surfaceHigh)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { state.selectedDateMillis?.let { onPick(TaskText.pickerDate(it)) } }, enabled = state.selectedDateMillis != null) {
                Text("确定", style = UstcTheme.typography.labelLarge)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", style = UstcTheme.typography.labelLarge) } },
        colors = pickerColors,
    ) {
        DatePicker(
            state = state,
            colors = pickerColors,
            title = { Text(title, modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)) },
        )
    }
}

/**
 * Material's time picker in a dialog, 24-hour, with the dial or (via the keyboard button) typed
 * hours and minutes, as Material's own time picker dialog offers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DueTimePicker(start: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit, title: String = "选择截止时间") {
    val colors = UstcTheme.colors
    val state = rememberTimePickerState(initialHour = start.hour, initialMinute = start.minute, is24Hour = true)
    var typing by remember { mutableStateOf(false) }
    // The default maps both time boxes and the dial to one tonal fill here; keep them apart.
    val pickerColors = TimePickerDefaults.colors(
        clockDialColor = colors.background,
        selectorColor = colors.primary,
        containerColor = colors.surfaceHigh,
        timeSelectorSelectedContainerColor = colors.tonal,
        timeSelectorUnselectedContainerColor = colors.background,
        timeSelectorSelectedContentColor = colors.onTonal,
        timeSelectorUnselectedContentColor = colors.onSurface,
    )
    BasicAlertDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // As wide as the picker itself, as Material's time picker dialog is.
        Surface(shape = RoundedCornerShape(28.dp), color = colors.surfaceHigh, contentColor = colors.onSurface, modifier = Modifier.width(IntrinsicSize.Min)) {
            Column(Modifier.padding(top = 24.dp, start = 24.dp, end = 24.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    title,
                    style = UstcTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Start).padding(bottom = 20.dp),
                )
                if (typing) TimeInput(state, colors = pickerColors) else TimePicker(state, colors = pickerColors)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { typing = !typing }, modifier = Modifier.semantics { contentDescription = if (typing) "用表盘选择" else "输入时间" }) {
                        Icon(if (typing) UstcIcons.Clock else UstcIcons.Keyboard, contentDescription = null, tint = colors.onSurfaceVariant)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消", style = UstcTheme.typography.labelLarge) }
                    TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)) }) { Text("确定", style = UstcTheme.typography.labelLarge) }
                }
            }
        }
    }
}
