package cn.edu.ustc.scheduler.feature.task

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

@Composable
internal fun HomeworkSheet(review: HomeworkReview, choice: HomeworkChoice, onDismiss: () -> Unit) {
    var selectedId by rememberSaveable { mutableStateOf(review.candidates.singleOrNull()?.id) }
    var groupTime by rememberSaveable(selectedId) { mutableStateOf<Boolean?>(null) }
    var bind by rememberSaveable(selectedId) { mutableStateOf(false) }
    val selected = review.candidates.find { it.id == selectedId }
    val conflict = selected != null && HomeworkMatch.conflicts(review.notice, selected)
    TaskSheet(onDismiss) { close ->
        SheetTitle("这条通知对应哪份作业？", review.notice.source)
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            Text(review.notice.originalText.ifBlank { review.notice.title })
            if (review.notice.dueAt > 0) Text("群通知截止 " + TaskText.due(review.notice.dueAt))
            review.candidates.forEach { bb ->
                val deadline = if (bb.dueAt > 0) TaskText.due(bb.dueAt) else "待定"
                Option("${bb.title}\n${bb.source} · 截止 $deadline", bb.id == selectedId) { selectedId = bb.id }
            }
            if (selected != null) {
                if (conflict) {
                    Text("保留哪个截止时间？", style = UstcTheme.typography.titleMedium)
                    Option("作业当前时间 " + TaskText.due(selected.dueAt), groupTime == false) { groupTime = false }
                    Option("群通知时间 " + TaskText.due(review.notice.dueAt), groupTime == true) { groupTime = true }
                }
                if (selected.source.startsWith("BB · ")) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = bind, onCheckedChange = { bind = it })
                    Text("记住这个群对应「${selected.source.substringAfter(" · ")}」")
                }
                PillButton("合并作业", onClick = { close { choice.choose(selected, conflict && groupTime == true, bind) } },
                    enabled = !conflict || groupTime != null, modifier = Modifier.fillMaxWidth())
            }
        }
        SheetAction("保留为独立任务") { close { choice.choose(null, false, false) } }
    }
}

@Composable
private fun Option(label: String, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 12.dp))
    }
}
