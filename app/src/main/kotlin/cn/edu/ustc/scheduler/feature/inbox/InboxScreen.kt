package cn.edu.ustc.scheduler.feature.inbox

import android.content.Intent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.feature.settings.SystemStatus
import cn.edu.ustc.scheduler.feature.triage.TriageLogEntry
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.feature.triage.TriageSettingsActivity
import cn.edu.ustc.scheduler.triage.TriageMode
import cn.edu.ustc.scheduler.ui.components.CardHeader
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.components.TabPage
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The paste box; the extraction dialog lives in MainActivity. */
interface InboxActions {
    /** Keystrokes: store the draft so it survives page rebuilds. Must not rebuild the page. */
    fun draftChanged(text: String)
    /** Runs the existing "从文字提取日程" preview dialog on [text]. */
    fun extract(text: String)
}

/** Entry point for MainActivity's 收件箱 tab. */
object InboxEmbed {
    @JvmStatic
    fun create(activity: ComponentActivity, draft: String, actions: InboxActions): View =
        ComposeView(activity).apply {
            val log = TriageService.log(activity)
            val mode = TriageService.load(activity).mode
            val listening = SystemStatus.read(activity).let { it.notificationAccess && it.listenerConnected }
            setContent {
                UstcTheme {
                    InboxScreen(
                        initialDraft = draft,
                        log = log,
                        listening = listening,
                        mode = mode,
                        actions = actions,
                        openTriage = { activity.startActivity(Intent(activity, TriageSettingsActivity::class.java)) },
                    )
                }
            }
        }
}

@Composable
fun InboxScreen(
    initialDraft: String,
    log: List<TriageLogEntry>,
    listening: Boolean,
    mode: TriageMode,
    actions: InboxActions,
    openTriage: () -> Unit,
) {
    val colors = UstcTheme.colors
    var draft by remember { mutableStateOf(initialDraft) }
    TabPage(title = "收件箱", subtitle = "粘贴的文字、通知的识别结果都在这里") {
        SurfaceCard {
            CardHeader("粘贴文字")
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    draft = it
                    actions.draftChanged(it)
                },
                placeholder = { Text("粘贴群通知、作业要求或活动安排…") },
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            PillButton(
                "提取日程", onClick = { actions.extract(draft) }, enabled = draft.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
            Text(
                pasteNote(mode),
                style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
        }
        SurfaceCard {
            CardHeader("最近的识别记录", action = "识别方式", onAction = openTriage)
            if (log.isEmpty()) {
                Text(
                    if (listening) "还没有收到通知。新的通知判断后会列在这里。" else "在设置里开启“读取通知”后，每条通知的判断结果会列在这里。",
                    style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                )
            } else {
                log.forEachIndexed { index, entry ->
                    if (index > 0) Box(Modifier.padding(start = 18.dp).fillMaxWidth().height(UstcDimens.hairline).background(colors.hairline))
                    LogRow(entry)
                }
                Text(
                    "只记录来源和判断原因，不保存通知原文。最多保留 30 条。",
                    style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun LogRow(entry: TriageLogEntry) {
    val colors = UstcTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.padding(top = 6.dp, end = 10.dp).size(8.dp).clip(CircleShape)
                .background(if (entry.isTask) colors.primary else colors.outline),
        )
        Column(Modifier.weight(1f)) {
            Text(
                if (entry.isTask) "加入 ${entry.count} 项" else "没有加入",
                style = UstcTheme.typography.bodyLarge, color = colors.onSurface,
            )
            Text(
                entry.source.ifBlank { "未知来源" } + " · " + time(entry.at),
                style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (entry.explanation.isNotBlank()) {
                Text(entry.explanation, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(entry.mode, style = UstcTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
    }
}

/**
 * Pasted text is judged with the chosen 任务识别方式, so only the keyword rules keep it on the
 * phone; the AI and Jev modes send it to the service the user configured.
 */
internal fun pasteNote(mode: TriageMode): String = when (mode) {
    TriageMode.KEYWORD -> "用关键词规则在本机识别任务和截止时间，不联网。先预览，再保存。"
    else -> "按任务识别方式“${mode.label}”识别，文字会发送到你配置的服务。先预览，再保存。"
}

/** "14:05" today, "10月11日 14:05" otherwise. */
private fun time(at: Long): String {
    val then = Calendar.getInstance().apply { timeInMillis = at }
    val now = Calendar.getInstance()
    val sameDay = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    return SimpleDateFormat(if (sameDay) "HH:mm" else "M月d日 HH:mm", Locale.CHINA).format(Date(at))
}
