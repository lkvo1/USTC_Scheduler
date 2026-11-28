package cn.edu.ustc.scheduler.feature.triage

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import cn.edu.ustc.scheduler.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
internal fun RetrySection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version by RetryStore.changed.collectAsState()
    val info by produceState(0 to emptyList<AiRetries.Review>(), version) {
        value = withContext(Dispatchers.IO) { RetryStore.get(context).pending() to AiRetries.reviews(context) }
    }
    var clear by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<AiRetries.Review?>(null) }
    if (info.first == 0 && info.second.isEmpty() && open == null) return
    GroupedSection(header = "重新识别", footer = "联网后按原时间重试。识别完成后，在这里选择要添加的日程。", rows = buildList {
        if (info.first > 0) {
            add { InfoRow("等待 AI 重试", "${info.first} 条") }
            add { ActionRow("清除待重试内容", onClick = { clear = true }, destructive = true) }
        }
        info.second.forEach { review -> add {
            NavigationRow(review.tasks.firstOrNull()?.title ?: review.rules.firstOrNull()?.title ?: "没有识别到日程", value = "查看结果", onClick = { open = review })
        } }
    })
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("清除待重试内容？") },
        text = { Text("这些原文和图片将从本机移除。") },
        confirmButton = { TextButton(onClick = { clear = false; scope.launch(Dispatchers.IO) { RetryStore.get(context).clearPending() } }) { Text("清除") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("取消") } })
    open?.let { review ->
        ReviewDialog(review, onClose = { open = null }, onResult = { Feedback.show(it); open = null })
    }
}

@Composable
internal fun ReviewDialog(review: AiRetries.Review, onClose: () -> Unit, onResult: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var chosen by rememberSaveable(review.key) {
        mutableStateOf(ArrayList(if (review.image) emptyList() else review.tasks.indices.toList()))
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit(discard: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val message = withContext(Dispatchers.IO) {
                    if (discard) {
                        RetryStore.get(context).remove(review.key)
                        "已丢弃识别结果"
                    } else {
                        val added = AiRetries.confirm(context, review.key, chosen.toSet())
                        "已添加 ${added} 项日程" + if (added < chosen.size) "，其余已处理或重复" else ""
                    }
                }
                onResult(message)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "保存失败，请重试"
            } finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (review.count == 0) "没有识别到日程" else "识别到 ${review.count} 项日程") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (review.count > 0) TextButton(enabled = !busy, onClick = {
                    chosen = ArrayList(if (chosen.size == review.count) emptyList() else (0 until review.count).toList())
                }) { Text(if (chosen.size == review.count) "清空选择" else "全选") }
                for (i in 0 until review.count) {
                    val task = review.tasks.getOrNull(i)
                    val rule = if (task == null) review.rules[i-review.tasks.size] else null
                    val detail = if (task == null) rule!!.summary() else listOf(
                        if (task.dueAt > 0) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(task.dueAt)) else "时间待确认",
                        task.eventLocation.orEmpty(),
                        if (task.eventDurationMillis>0) "${task.eventDurationMillis / 60000} 分钟" else ""
                    ).filter(String::isNotBlank).joinToString(" · ")
                    Row(Modifier.fillMaxWidth().toggleable(i in chosen, enabled = !busy, role = Role.Checkbox) { checked ->
                        chosen = ArrayList(if (checked) chosen + i else chosen - i)
                    }.padding(vertical = 8.dp), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = i in chosen, onCheckedChange = null)
                        Column { Text(task?.title ?: rule!!.title); Text(detail, style=MaterialTheme.typography.bodySmall) }
                    }
                }
                if (!review.image && review.text.isNotBlank()) Text(review.text)
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            if (review.count > 0) TextButton(enabled = !busy && chosen.isNotEmpty(), onClick = { submit(false) }) { Text("添加所选（${chosen.size}）") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { submit(true) }) { Text(if (review.count == 0) "关闭" else "丢弃结果") } })
}
