package cn.edu.ustc.scheduler.feature.campus

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.campus.BbAssignment
import cn.edu.ustc.scheduler.campus.BbDueSource
import cn.edu.ustc.scheduler.campus.CampusSnapshot
import cn.edu.ustc.scheduler.campus.SourceStatus
import cn.edu.ustc.scheduler.feature.triage.Field
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge

/** Settings page for the campus account: sign-in state, per-source sync results, sign-out. */
class CampusAccountActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        CampusRepository.load(this)
        setContent {
            UstcTheme {
                val state by CampusRepository.state.collectAsState()
                var bb by remember { mutableStateOf(CampusRepository.bbEnabled(this)) }
                CampusAccountScreen(
                    state = state,
                    bbEnabled = bb,
                    onBbChange = { bb = it; CampusRepository.setBbEnabled(this, it) },
                    onBack = ::finish,
                    onLogin = { startActivity(Intent(this, CasLoginActivity::class.java)) },
                    onSync = { CampusRepository.refresh(this, force = true) },
                    onLogout = { CampusRepository.logout(this) },
                    onBbLibrary = { startActivity(cn.edu.ustc.scheduler.MainActivity.coursesIntent(this)) },
                    onTeachingAssistant = { startActivity(Intent(this, TeachingAssistantActivity::class.java)) },
                    onSaveAccount = { username, password -> CampusRepository.saveAccount(this, username, password) },
                    onClearAccount = { CampusRepository.clearAccount(this) },
                )
            }
        }
    }
}

@Composable
fun CampusAccountScreen(
    state: CampusState,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onSync: () -> Unit,
    onLogout: () -> Unit,
    bbEnabled: Boolean = true,
    onBbChange: (Boolean) -> Unit = {},
    onTeachingAssistant: () -> Unit = {},
    onBbLibrary: () -> Unit = {},
    onSaveAccount: (username: String, password: String) -> Unit = { _, _ -> },
    onClearAccount: () -> Unit = {},
) {
    var confirmLogout by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    SubpageScaffold(title = "校园账号", onBack = onBack) {
        item(key = "account") {
            GroupedSection(
                header = "统一身份认证",
                footer = "校园登录凭据加密保存在本机。" +
                    if (state.autoLogin) "已开启自动登录。"
                    else "密码仅在学校登录页输入。",
                rows = buildList {
                    add { ValueRow("状态", accountStatus(state)) }
                    add { ActionRow(if (state.loggedIn) "重新登录" else "登录", onClick = onLogin) }
                    if (state.loggedIn) add { ActionRow("打开课程栏目", onClick = onBbLibrary) }
                    add { ActionRow("助教管理", onClick = onTeachingAssistant) }
                    if (state.loggedIn) add { ActionRow("退出登录并清除校园数据", onClick = { confirmLogout = true }, destructive = true) }
                },
            )
        }
        item(key = "autoLogin") {
            GroupedSection(
                header = "过期后自动重新登录",
                footer = "登录过期后自动重登。" +
                    "学号和密码在本机加密，只发给学校统一身份认证。" +
                    "密码有误或需要验证码时会暂停，请手动登录。",
                rows = buildList {
                    if (state.autoLogin) {
                        add { ValueRow("状态", if (state.autoLoginError == null) "已开启" else "已暂停", warn = state.autoLoginError != null) }
                        state.autoLoginError?.let { error -> add { ValueRow("原因", error, warn = true) } }
                    }
                    if (!state.autoLogin || state.autoLoginError != null) {
                        add { Field("学号", username, { username = it }, placeholder = "例如 PB21000000") }
                        add {
                            Field(
                                "统一身份认证密码", password, { password = it }, secret = true, keyboard = KeyboardType.Password,
                                error = state.autoLoginError?.takeIf { !state.autoLogin },
                            )
                        }
                        add {
                            ActionRow(
                                when {
                                    state.autoLoginBusy -> "正在验证…"
                                    state.autoLogin -> "验证并更新密码"
                                    else -> "验证并开启"
                                },
                                onClick = {
                                    onSaveAccount(username, password)
                                    password = ""
                                },
                                enabled = !state.autoLoginBusy,
                            )
                        }
                    }
                    if (state.autoLogin) add { ActionRow("关闭并删除保存的密码", onClick = onClearAccount, destructive = true) }
                },
            )
        }
        if (state.loggedIn) {
            item(key = "sync") {
                val snapshot = state.snapshot
                GroupedSection(
                    header = "数据同步",
                    footer = "距上次同步超过 12 小时，打开日程会自动更新。已报名活动按开始时间提醒，考试时间和地点跟随教务更新。BB 作业提交后会标为完成。手动删除的作业可能再次同步，可标为完成关闭提醒。BB 已撤下的待交作业会在完整同步后移除。",
                    rows = buildList {
                        add {
                            ValueRow(
                                "课表与 BB 同步",
                                when {
                                    state.syncing -> "同步中…"
                                    snapshot == null || snapshot.syncedAt <= 0 -> "尚未同步"
                                    else -> SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(snapshot.syncedAt))
                                },
                            )
                        }
                        state.error?.takeIf { !state.syncing }?.let { error -> add { ValueRow("错误", error, warn = true) } }
                        snapshot?.semester?.let { semester -> add { ValueRow("学期", semester.name) } }
                        snapshot?.sources?.filter { it.id != CampusSnapshot.SOURCE_TAM }?.forEach { source -> add { SourceRow(source) } }
                        if (state.tamSyncing) {
                            add { ValueRow("助教管理", state.tamProgress ?: "正在读取助教数据…") }
                        } else {
                            val tamStatus = snapshot?.sources?.firstOrNull { it.id == CampusSnapshot.SOURCE_TAM }
                            if (state.tamError != null) add { ValueRow("助教管理", state.tamError, warn = true) }
                            else if (tamStatus != null) add { SourceRow(tamStatus) }
                        }
                        add { ToggleRow("同步 BB 作业", bbEnabled, onBbChange, subtitle = "读取本学期课程的作业；BB 上没设截止时间的，从作业说明里识别") }
                        add { ActionRow(if (state.syncing || state.tamSyncing) "继续同步可用数据源" else "立即同步", onClick = onSync) }
                    },
                )
            }
            val assignments = state.snapshot?.bb.orEmpty()
            if (bbEnabled && assignments.isNotEmpty()) {
                item(key = "bb") {
                    GroupedSection(
                        header = "最近一次同步的 BB 作业",
                        footer = "只含本学期的课程。" +
                            "截止时间取自 BB 或作业说明。没有时间的可在待办里补上。",
                        rows = buildList {
                            assignments.sortedWith(compareBy({ it.due == null }, { it.due })).forEach { a -> add { BbAssignmentRow(a) } }
                        },
                    )
                }
            }
        }
    }
    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出校园账号？") },
            text = { Text("会删除本机保存的登录凭据（包括自动重新登录用的学号和密码）和已同步的课表、第二课堂数据。手动记录的任务不受影响。") },
            confirmButton = { TextButton(onClick = { confirmLogout = false; onLogout() }) { Text("退出", color = UstcTheme.colors.urgent) } },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
        )
    }
}

private fun accountStatus(state: CampusState): String = when {
    !state.loggedIn -> "未登录"
    state.needLogin -> "需要重新登录"
    else -> "已登录"
}

private fun sourceName(id: String): String = when (id) {
    CampusSnapshot.SOURCE_TIMETABLE -> "教务课表"
    CampusSnapshot.SOURCE_EXAM -> "考试安排"
    CampusSnapshot.SOURCE_TEACH_WEEK -> "教学周"
    CampusSnapshot.SOURCE_SECOND_CLASS -> "第二课堂"
    CampusSnapshot.SOURCE_BB -> "BB 作业"
    CampusSnapshot.SOURCE_BB_NOTICES -> "BB 公告"
    CampusSnapshot.SOURCE_TAM -> "助教管理"
    else -> id
}

@Composable
private fun SourceRow(source: SourceStatus) = ValueRow(sourceName(source.id), source.message, warn = !source.ok)

@Composable
private fun BbAssignmentRow(a: BbAssignment) {
    val colors = UstcTheme.colors
    Column(Modifier.fillMaxWidth().heightIn(min = UstcDimens.rowMinHeight).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(a.title, style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
        Text(bbDetail(a), style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

/** “图论 · 截止 10月19日 07:49 · 说明识别 · 未提交” */
internal fun bbDetail(a: BbAssignment): String = listOfNotNull(
    a.course.takeIf { it.isNotBlank() },
    a.due?.let { "截止 " + it.format(DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)) } ?: "截止时间待确认",
    when (a.dueSource) {
        BbDueSource.BB -> "BB 设置"
        BbDueSource.TEXT -> "说明识别"
        BbDueSource.NONE -> "未写时间"
    },
    when (a.submitted) {
        true -> "已提交"
        false -> "未提交"
        null -> null
    },
).joinToString(" · ")

@Composable
internal fun ValueRow(title: String, value: String, warn: Boolean = false) {
    val colors = UstcTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = UstcDimens.rowMinHeight).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = UstcTheme.typography.bodyLarge, color = colors.onSurface, modifier = Modifier.padding(end = 12.dp))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(value, style = UstcTheme.typography.bodyMedium, color = if (warn) colors.urgent else colors.onSurfaceVariant)
        }
    }
}
