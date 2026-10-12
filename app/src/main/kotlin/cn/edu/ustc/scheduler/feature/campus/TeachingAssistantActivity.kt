package cn.edu.ustc.scheduler.feature.campus

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.MainActivity
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CampusSnapshot
import cn.edu.ustc.scheduler.campus.TamClient
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.TamCourse
import cn.edu.ustc.scheduler.campus.TamWorkItem
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.LargeTitleScaffold
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Read-only campus integration. Editing a reminder changes the local task, not the school record. */
class TeachingAssistantActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CampusRepository.load(this)
        CampusRepository.refreshTam(this, force = false)
        setContent {
            UstcTheme {
                val state by CampusRepository.state.collectAsState()
                var enabled by remember { mutableStateOf(CampusRepository.tamEnabled(this)) }
                TeachingAssistantScreen(
                    state = state, enabled = enabled,
                    onBack = ::finish,
                    onToggle = { enabled = it; CampusRepository.setTamEnabled(this, it) },
                    onLogin = { startActivity(Intent(this, CasLoginActivity::class.java)) },
                    onSync = { CampusRepository.refreshTam(this) },
                    onOpenWork = ::openWork,
                    onOpenWebsite = {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TamClient.HOME_URL))) }
                            .onFailure { Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show() }
                    },
                )
            }
        }
    }

    private fun openWork(item: TamWorkItem) {
        val task = TaskStore(this).use { it.getExternal(CampusRepository.tamKey(item.id)) }
        if (task != null) {
            startActivity(Intent(this, MainActivity::class.java).putExtra("task_id", task.id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } else {
            Toast.makeText(this, "该工作尚未加入待办，或已被你删除", Toast.LENGTH_SHORT).show()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeachingAssistantScreen(
    state: CampusState,
    enabled: Boolean,
    onBack: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onLogin: () -> Unit,
    onSync: () -> Unit,
    onOpenWork: (TamWorkItem) -> Unit,
    onOpenWebsite: () -> Unit,
) {
    val colors = UstcTheme.colors
    val snapshot = state.snapshot?.tam
    val status = state.snapshot?.sources?.firstOrNull { it.id == CampusSnapshot.SOURCE_TAM }
    val lastSyncedAt = state.snapshot?.tamSyncedAt ?: 0L
    val needsLogin = !state.loggedIn || state.needLogin
    val pending = snapshot?.workItems.orEmpty().filter { !it.done }
        .sortedWith(compareBy({ it.due == null }, { it.due }, { it.title }))
    LargeTitleScaffold(title = "助教管理", onBack = onBack, backLabel = "设置") {
        item(key = "sync-status") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        when {
                            state.tamSyncing -> state.tamProgress ?: "正在读取助教数据…"
                            !enabled -> "同步已关闭"
                            needsLogin -> "需要登录校园账号"
                            lastSyncedAt > 0 -> "上次同步 " + Instant.ofEpochMilli(lastSyncedAt)
                                .atZone(CAMPUS_ZONE).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
                            else -> "尚未同步"
                        },
                        style = UstcTheme.typography.footnote, color = colors.secondaryLabel,
                        modifier = Modifier.padding(vertical = 15.dp),
                    )
                    if (needsLogin) {
                        Button(onClick = onLogin, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (state.needLogin) "重新登录统一身份认证" else "登录统一身份认证")
                        }
                    } else if (enabled) {
                        TextButton(onClick = onSync, enabled = !state.tamSyncing, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (state.tamSyncing) "同步中" else "立即同步")
                        }
                    } else {
                        TextButton(onClick = { onToggle(true) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("开启同步")
                        }
                    }
                }
            }
        }
        val message = state.tamError ?: status?.takeIf { !it.ok }?.message
        if (message != null && enabled && !state.tamSyncing) {
            item(key = "error") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                    Text("同步尚未完成", style = UstcTheme.typography.headline, color = colors.urgent)
                    Text(message, style = UstcTheme.typography.body, color = colors.label, modifier = Modifier.padding(top = 6.dp))
                    Text(if (snapshot != null) "下方保留上次成功同步的内容。" else "请检查网络、校园登录状态及助教系统的访问权限。",
                        style = UstcTheme.typography.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        if (snapshot == null) {
            item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp)) {
                    Text("还没有助教安排", style = UstcTheme.typography.title2, color = colors.label)
                    Text(when {
                        needsLogin -> "登录校园账号并开启同步后，这里会显示你的助教课程和工作。"
                        !enabled -> "开启下方同步开关，使用已登录的校园账号读取助教安排。"
                        state.tamSyncing -> state.tamProgress ?: "正在读取助教数据…"
                        else -> "点击“立即同步”读取助教安排。"
                    }, style = UstcTheme.typography.body, color = colors.secondaryLabel, modifier = Modifier.padding(top = 8.dp))
                }
            }
        } else {
            item(key = "work-heading") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 20.dp, bottom = 12.dp)) {
                    Text("待处理工作 · ${pending.size} 项", style = UstcTheme.typography.title2, color = colors.label)
                    Text("按学校状态展示，本机的完成标记和提醒请查看待办。",
                        style = UstcTheme.typography.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 8.dp))
                    if (pending.isEmpty()) Text("目前没有待处理工作。", style = UstcTheme.typography.body,
                        color = colors.secondaryLabel, modifier = Modifier.padding(top = 20.dp))
                }
            }
            pending.forEach { work ->
                item(key = "work:${work.id}") { TamWorkRow(work, onOpenWork) }
            }
            item(key = "work-help") {
                Text("周报、月报的汇报日不等于截止日。学校未提供明确期限时，会标为日期待确认；你可在待办中设置本机提醒。",
                    style = UstcTheme.typography.footnote, color = colors.secondaryLabel,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
            }
            val completed = snapshot.workItems.count { it.done }
            if (completed > 0) {
                item(key = "completed") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
                        Text("已汇报 $completed 项", style = UstcTheme.typography.headline, color = colors.label)
                        Text("学校系统确认已提交的工作会同步为已完成。", style = UstcTheme.typography.footnote,
                            color = colors.secondaryLabel, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            item(key = "courses-heading") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 16.dp, bottom = 8.dp)) {
                    Text("已录用课程 · ${snapshot.courses.size} 门", style = UstcTheme.typography.title2, color = colors.label)
                    if (snapshot.courses.isEmpty()) Text("本学期暂无已录用课程，录用结果以学校系统为准。",
                        style = UstcTheme.typography.body, color = colors.secondaryLabel, modifier = Modifier.padding(top = 12.dp))
                }
            }
            snapshot.courses.forEach { course ->
                item(key = "course:${course.id}") { TamCourseRow(course) }
            }
        }
        item(key = "connection") {
            GroupedSection(
                header = "同步与学校系统",
                footer = "复用校园账号，仅读取已录用课程、岗位要求和工作汇报。设置本机提醒不会提交学校汇报；关闭同步后，已有待办仍保留。",
                rows = listOf(
                    { ToggleRow("同步助教管理系统", enabled, onToggle, subtitle = "中科大助教管理系统") },
                    { TextButton(onClick = onOpenWebsite, modifier = Modifier.heightIn(min = 48.dp)) { Text("打开学校助教系统") } },
                ),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TamWorkRow(work: TamWorkItem, onOpen: (TamWorkItem) -> Unit) {
    val colors = UstcTheme.colors
    var expanded by rememberSaveable(work.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        HorizontalDivider(color = colors.separator)
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.width(80.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(work.due?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: "待确认",
                    style = if (work.due != null) UstcTheme.typography.title2.copy(fontFeatureSettings = "tnum") else UstcTheme.typography.headline,
                    color = colors.accent)
                Text(work.due?.format(DateTimeFormatter.ofPattern("M月d日截止")) ?: "截止日期",
                    style = UstcTheme.typography.caption, color = colors.secondaryLabel)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(work.title, style = UstcTheme.typography.headline, color = colors.label)
                if (work.course.isNotBlank()) Text(work.course, style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
                if (work.resubmissionRequired) Text("已撤回，需要重新提交", style = UstcTheme.typography.footnote, color = colors.warning)
                if (work.due == null) Text("学校未提供截止时间", style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
                if (expanded && work.detail.isNotBlank()) Text(work.detail, style = UstcTheme.typography.body, color = colors.label)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onOpen(work) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("查看待办与提醒") }
                    if (work.detail.isNotBlank()) {
                        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (expanded) "收起说明" else "查看说明")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TamCourseRow(course: TamCourse) {
    val colors = UstcTheme.colors
    var expanded by rememberSaveable(course.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        HorizontalDivider(color = colors.separator)
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(course.title, style = UstcTheme.typography.headline, color = colors.label,
                modifier = Modifier.padding(vertical = 13.dp))
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (expanded) "收起课程资料" else "展开课程资料")
            }
        }
        if (expanded) {
            Text(listOf(
                course.code.takeIf { it.isNotBlank() }?.let { "课程号：$it" },
                course.lessonCode.takeIf { it.isNotBlank() }?.let { "课堂号：$it" },
                course.teachers.takeIf { it.isNotBlank() }?.let { "授课教师：$it" },
                course.schedule.takeIf { it.isNotBlank() }?.let { "课程安排：$it" },
                course.duty.takeIf { it.isNotBlank() }?.let { "岗位要求：\n$it" },
            ).filterNotNull().joinToString("\n").ifBlank { "学校暂未提供更多课程资料。" },
                style = UstcTheme.typography.body, color = colors.secondaryLabel,
                modifier = Modifier.padding(top = 4.dp, bottom = 20.dp))
        }
    }
}
