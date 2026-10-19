package cn.edu.ustc.scheduler.feature.campus

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.MainActivity
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CampusSnapshot
import cn.edu.ustc.scheduler.campus.TamClient
import cn.edu.ustc.scheduler.campus.TamWorkItem
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.EmptyState
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.LargeTitleScaffold
import cn.edu.ustc.scheduler.ui.components.RowChevron
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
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
    val snapshot = state.snapshot?.tam
    val status = state.snapshot?.sources?.firstOrNull { it.id == CampusSnapshot.SOURCE_TAM }
    val needsLogin = !state.loggedIn || state.needLogin
    LargeTitleScaffold(title = "助教管理", onBack = onBack) {
        item(key = "connection") {
            GroupedSection(
                footer = "复用校园账号，读取本学期已录用课程、岗位要求和工作汇报。待办与明确期限会出现在“今天”和“日程”；关闭同步后，已有待办仍保留。",
                rows = buildList {
                    add { ToggleRow("同步助教管理系统", enabled, onToggle, subtitle = "中科大助教管理系统") }
                    if (needsLogin) {
                        add { ActionRow(if (state.needLogin) "重新登录统一身份认证" else "登录统一身份认证", onLogin) }
                    } else if (enabled) {
                        add { ActionRow(if (state.tamSyncing) state.tamProgress ?: "正在读取助教数据…" else "立即同步",
                            onSync, enabled = !state.tamSyncing) }
                    }
                    add { ActionRow("打开学校助教系统", onOpenWebsite) }
                },
            )
        }
        val message = state.tamError ?: status?.takeIf { !it.ok }?.message
        if (message != null && enabled && !state.tamSyncing) {
            item(key = "error") {
                GroupedSection(rows = listOf({ TamInfo("同步尚未完成", message, warning = true) }),
                    footer = if (snapshot != null) "下方保留上次成功同步的内容。" else "请检查网络、校园登录状态及助教系统的访问权限。")
            }
        }
        if (snapshot == null) {
            item(key = "empty") {
                EmptyState("还没有助教安排", when {
                    needsLogin -> "登录校园账号并开启同步后，这里会显示你的助教课程和工作。"
                    !enabled -> "开启上方同步开关，使用已登录的校园账号读取助教安排。"
                    state.tamSyncing -> state.tamProgress ?: "正在读取助教数据…"
                    else -> "点击“立即同步”读取助教安排。"
                })
            }
        } else {
            // One group per kind, so courses and work items read as two lists.
            item(key = "courses") {
                GroupedSection(
                    header = if (snapshot.courses.isEmpty()) "已录用课程" else "已录用课程 · ${snapshot.courses.size}",
                    rows = if (snapshot.courses.isEmpty()) {
                        listOf({ TamInfo("本学期暂无已录用课程", "录用结果以学校系统为准。") })
                    } else snapshot.courses.map { course ->
                        @Composable {
                            TamInfo(course.title, listOf(
                                course.code.takeIf { it.isNotBlank() }?.let { "课程号：$it" },
                                course.lessonCode.takeIf { it.isNotBlank() }?.let { "课堂号：$it" },
                                course.teachers.takeIf { it.isNotBlank() }?.let { "授课教师：$it" },
                                course.schedule.takeIf { it.isNotBlank() }?.let { "课程安排：$it" },
                                course.duty.takeIf { it.isNotBlank() }?.let { "岗位要求：\n$it" },
                            ).filterNotNull().joinToString("\n"))
                        }
                    },
                )
            }
            val pending = snapshot.workItems.filter { !it.done }.sortedWith(compareBy({ it.due == null }, { it.due }, { it.title }))
            item(key = "work") {
                GroupedSection(
                    header = "工作安排 · ${pending.size} 项待处理",
                    footer = "周报、月报的汇报日不等于截止日。没有明确期限的工作先保留为待确认，点开一项可以在待办里设置提醒时间。",
                    rows = if (pending.isEmpty()) {
                        listOf({ TamInfo("暂无待处理工作", "") })
                    } else pending.map { work ->
                        @Composable {
                            WorkRow(work.title, listOf(work.course, work.detail,
                                work.due?.format(DateTimeFormatter.ofPattern("截止 M月d日 HH:mm")) ?: "学校未提供截止时间，本地提醒请查看待办",
                            ).filter { it.isNotBlank() }.joinToString("\n")) { onOpenWork(work) }
                        }
                    },
                )
            }
            val completed = snapshot.workItems.count { it.done }
            if (completed > 0) {
                item(key = "completed") { GroupedSection(rows = listOf({ TamInfo("已汇报 $completed 项", "系统确认已提交的工作会同步为已完成。") })) }
            }
        }
    }
}

/** A work item; tapping it opens its task, where the reminder can be set. */
@Composable
private fun WorkRow(title: String, text: String, onClick: () -> Unit) {
    val colors = UstcTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = UstcTheme.typography.headline, color = colors.label)
            if (text.isNotBlank()) Text(text, style = UstcTheme.typography.subheadline, color = colors.secondaryLabel, modifier = Modifier.padding(top = 6.dp))
        }
        RowChevron(Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun TamInfo(title: String, text: String, warning: Boolean = false) {
    val colors = UstcTheme.colors
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(title, style = UstcTheme.typography.headline, color = if (warning) colors.urgent else colors.label)
        if (text.isNotBlank()) Text(text, style = UstcTheme.typography.subheadline,
            color = colors.secondaryLabel, modifier = Modifier.padding(top = 6.dp))
    }
}
