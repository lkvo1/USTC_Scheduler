package cn.edu.ustc.scheduler.feature.inbox

import android.content.Intent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.feature.settings.SystemStatus
import cn.edu.ustc.scheduler.feature.triage.TriageLogEntry
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.feature.triage.TriageSettingsActivity
import cn.edu.ustc.scheduler.ui.components.TabPage
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The paste box and chat analysis; the cloud request, its cancellation and the dialogs live in MainActivity. */
interface InboxActions {
    /** Keystrokes: store the draft, cancel a cloud request for older text. Must not rebuild the page. */
    fun draftChanged(text: String)
    fun analyzeLocal(text: String)
    fun analyzeCloud(text: String)
    fun copyAnalysis()
    /** Runs the existing "从文字提取日程" preview dialog on [text]. */
    fun extract(text: String)
}

/** Entry point for MainActivity's 收件箱 tab. */
object InboxEmbed {
    @JvmStatic
    fun create(activity: ComponentActivity, draft: String, analysis: String, cloudBusy: Boolean, actions: InboxActions): View =
        ComposeView(activity).apply {
            val log = TriageService.log(activity)
            val listening = SystemStatus.read(activity).let { it.notificationAccess && it.listenerConnected }
            setContent {
                UstcTheme {
                    InboxScreen(
                        initialDraft = draft,
                        analysis = analysis,
                        cloudBusy = cloudBusy,
                        log = log,
                        listening = listening,
                        actions = actions,
                        openTriage = { activity.startActivity(Intent(activity, TriageSettingsActivity::class.java)) },
                    )
                }
            }
        }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InboxScreen(
    initialDraft: String,
    analysis: String,
    cloudBusy: Boolean,
    log: List<TriageLogEntry>,
    listening: Boolean,
    actions: InboxActions,
    openTriage: () -> Unit,
) {
    val colors = UstcTheme.colors
    var draft by remember { mutableStateOf(initialDraft) }
    var busy by remember(cloudBusy) { mutableStateOf(cloudBusy) }
    var showAnalysis by remember { mutableStateOf(analysis.isNotEmpty() || cloudBusy) }
    TabPage(title = "收件箱", subtitle = "把通知里的任务，整理成日程") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("从文字提取日程", style = UstcTheme.typography.title2, color = colors.label)
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    draft = it
                    // MainActivity cancels a cloud request for the old text; mirror that here.
                    busy = false
                    actions.draftChanged(it)
                },
                label = { Text("通知或消息") },
                placeholder = { Text("粘贴群通知、作业要求，或者对方发来的消息…") },
                supportingText = { Text("在本机识别任务与时间，确认后再加入日程。") },
                minLines = 4,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { actions.extract(draft) },
                enabled = draft.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("提取日程") }
        }
        Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            HorizontalDivider(color = colors.separator)
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("沟通辅助", style = UstcTheme.typography.headline, color = colors.label,
                    modifier = Modifier.padding(vertical = 13.dp))
                TextButton(onClick = { showAnalysis = !showAnalysis }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (showAnalysis) "收起分析工具" else "展开分析工具")
                }
            }
            Text("需要整理沟通要点时，使用上方文字进行分析。",
                style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
            if (showAnalysis) {
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = { actions.analyzeLocal(draft) }, enabled = draft.isNotBlank(),
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("本地分析") }
                    OutlinedButton(
                        onClick = { actions.analyzeCloud(draft) },
                        enabled = draft.isNotBlank() && !busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(if (busy) "正在分析…" else "云模型分析") }
                }
                Text("本地分析不联网。云模型分析会把文字发送到你在设置里配置的服务。",
                    style = UstcTheme.typography.footnote, color = colors.secondaryLabel,
                    modifier = Modifier.padding(top = 10.dp))
                if (analysis.isNotEmpty()) {
                    Text("沟通参考", style = UstcTheme.typography.headline, color = colors.label,
                        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
                    Text(analysis, style = UstcTheme.typography.body, color = colors.label)
                    TextButton(onClick = { actions.copyAnalysis() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("复制分析内容")
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            HorizontalDivider(color = colors.separator)
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("最近的识别记录", style = UstcTheme.typography.headline, color = colors.label,
                    modifier = Modifier.padding(vertical = 13.dp))
                TextButton(onClick = openTriage, modifier = Modifier.heightIn(min = 48.dp)) { Text("识别方式") }
            }
            if (log.isEmpty()) {
                Text(
                    if (listening) "还没有收到通知。新的通知判断后会列在这里。" else "在设置里开启“读取通知”后，每条通知的判断结果会列在这里。",
                    style = UstcTheme.typography.body, color = colors.secondaryLabel,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                log.forEach { entry ->
                    LogRow(entry)
                    HorizontalDivider(color = colors.separator)
                }
            }
            Text("只记录来源和判断原因，不保存通知原文。最多保留 30 条。",
                style = UstcTheme.typography.footnote, color = colors.secondaryLabel,
                modifier = Modifier.padding(top = 12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogRow(entry: TriageLogEntry) {
    val colors = UstcTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(time(entry.at), style = UstcTheme.typography.footnote.copy(fontFeatureSettings = "tnum"),
            color = colors.secondaryLabel, modifier = Modifier.width(72.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (entry.isTask) "加入 ${entry.count} 项" else "没有加入",
                    style = UstcTheme.typography.subheadline, fontWeight = FontWeight.SemiBold,
                    color = if (entry.isTask) colors.accent else colors.label)
                Text(entry.mode, style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
            }
            Text(entry.source.ifBlank { "未知来源" }, style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
            if (entry.explanation.isNotBlank()) {
                Text(entry.explanation, style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
            }
        }
    }
}

/** "14:05" today, "10月11日 14:05" otherwise. */
private fun time(at: Long): String {
    val then = Calendar.getInstance().apply { timeInMillis = at }
    val now = Calendar.getInstance()
    val sameDay = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    return SimpleDateFormat(if (sameDay) "HH:mm" else "M月d日 HH:mm", Locale.CHINA).format(Date(at))
}
