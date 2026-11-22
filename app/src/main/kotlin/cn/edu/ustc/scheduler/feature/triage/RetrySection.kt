package cn.edu.ustc.scheduler.feature.triage

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.TaskStore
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
    if (info.first == 0 && info.second.isEmpty()) return
    GroupedSection(header = "重新识别", footer = "联网后按原接收时间重试。手动输入和选图的结果等你确认后才添加。", rows = buildList {
        if (info.first > 0) {
            add { InfoRow("等待 AI 重试", "${info.first} 条") }
            add { ActionRow("清除待重试内容", onClick = { clear = true }, destructive = true) }
        }
        info.second.forEach { review -> add {
            NavigationRow(review.tasks.firstOrNull()?.title ?: "没有识别到日程", value = "查看结果", onClick = { open = review })
        } }
    })
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("清除待重试内容？") },
        text = { Text("这些原文和图片将从本机移除。") },
        confirmButton = { TextButton(onClick = { clear = false; scope.launch(Dispatchers.IO) { RetryStore.get(context).clearPending() } }) { Text("清除") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("取消") } })
    open?.let { review ->
        AlertDialog(onDismissRequest = { open = null }, title = { Text("重新识别结果") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                review.tasks.forEach { task ->
                    Text(task.title)
                    Text(if (task.dueAt > 0) DateFormat.getDateTimeInstance().format(Date(task.dueAt)) else "日期待确认")
                }
                Text(review.text)
            }
        }, confirmButton = {
            if (review.tasks.isNotEmpty()) TextButton(onClick = {
                open = null
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        val db = RetryStore.get(context)
                        if (!db.exists(review.key)) return@withContext 0
                        TaskStore(context).use { it.importParsedText(review.tasks, review.text, review.source).size }.also { db.remove(review.key) }
                    }
                    Feedback.show("已添加 $saved 项日程")
                }
            }) { Text("确认添加") }
        }, dismissButton = { TextButton(onClick = { open = null; scope.launch(Dispatchers.IO) { RetryStore.get(context).remove(review.key) } }) { Text("丢弃结果") } })
    }
}
