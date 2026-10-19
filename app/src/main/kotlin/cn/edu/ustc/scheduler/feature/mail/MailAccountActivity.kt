package cn.edu.ustc.scheduler.feature.mail

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import cn.edu.ustc.scheduler.feature.campus.ValueRow
import cn.edu.ustc.scheduler.feature.triage.Field
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.mail.MailText
import cn.edu.ustc.scheduler.triage.TriageMode
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge

/** Settings page for the USTC mailbox: address, client password, sync state and recent results. */
class MailAccountActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        MailRepository.load(this)
        MailRepository.refresh(this, force = false)
        val triageMode = TriageService.load(this).mode
        setContent {
            UstcTheme {
                val state by MailRepository.state.collectAsState()
                MailAccountScreen(
                    state = state,
                    triageMode = triageMode,
                    onBack = ::finish,
                    onSave = { address, password -> MailRepository.save(this, address, password) },
                    onSync = { MailRepository.refresh(this, force = true) },
                    onClear = { MailRepository.clear(this) },
                    onOpenWebMail = { runCatching { startActivity(Intent(Intent.ACTION_VIEW, WEB_MAIL.toUri())) } },
                )
            }
        }
    }
}

@Composable
fun MailAccountScreen(
    state: MailState,
    triageMode: TriageMode,
    onBack: () -> Unit,
    onSave: (address: String, password: String) -> String?,
    onSync: () -> Unit,
    onClear: () -> Unit,
    onOpenWebMail: () -> Unit = {},
) {
    var address by remember(state.address) { mutableStateOf(state.address) }
    var password by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var passwordHelp by remember { mutableStateOf(false) }
    SubpageScaffold(title = "科大邮箱", onBack = onBack) {
        item(key = "account") {
            GroupedSection(
                header = "账号",
                footer = "密码要用网页版生成的客户端专用密码，不是登录网页版的密码。密码用 Android Keystore 加密保存在本机。" +
                    "连续登录失败可能被学校邮件系统暂时禁止，所以密码被拒后不会自动重试。",
                rows = listOf(
                    {
                        Field(
                            "邮箱地址", address, { address = it; formError = null },
                            placeholder = "用户名@mail.ustc.edu.cn", keyboard = KeyboardType.Email,
                        )
                    },
                    {
                        Field(
                            "客户端专用密码", password, { password = it; formError = null },
                            placeholder = if (state.configured) "已保存，不修改可留空" else "16 位，在网页版生成",
                            secret = true, error = formError,
                        )
                    },
                    { ActionRow("怎么获取客户端专用密码", onClick = { passwordHelp = true }) },
                    {
                        ActionRow(if (state.configured) "保存并同步" else "保存并开始同步", onClick = {
                            formError = onSave(address, password)
                            if (formError == null) password = ""
                        })
                    },
                ),
            )
        }
        if (state.configured) {
            item(key = "sync") {
                GroupedSection(
                    header = "同步",
                    footer = "只读收件箱：不标为已读、不删除、不下载附件。第一次看最近 7 天的邮件，之后只看新邮件，每次最多 30 封。" +
                        "打开“今天”或“日程”页时，距上次同步超过 30 分钟会自动同步。识别出的任务和通知导入的一样写日历、截止前 15 分钟提醒；" +
                        "删掉的任务，同一封邮件不会再导入。" +
                        if (triageMode == TriageMode.KEYWORD) "现在用关键词规则识别，邮件内容不离开手机。"
                        else "现在的任务识别方式是“${triageMode.label}”，邮件主题和正文（最多 ${MailText.LIMIT} 字）会发送到你配置的服务。",
                    rows = buildList {
                        add { ValueRow("邮箱", state.address) }
                        add {
                            ValueRow(
                                "上次同步",
                                when {
                                    state.syncing -> "同步中…"
                                    state.syncedAt <= 0 -> "尚未同步"
                                    else -> time(state.syncedAt)
                                },
                            )
                        }
                        state.error?.takeIf { !state.syncing }?.let { error -> add { ValueRow("错误", error, warn = true) } }
                        add { ActionRow(if (state.syncing) "同步中…" else "立即同步", onClick = onSync, enabled = !state.syncing) }
                    },
                )
            }
            if (state.log.isNotEmpty()) {
                item(key = "log") {
                    GroupedSection(
                        header = "最近处理的邮件",
                        footer = "这里只记发件人、主题和识别结果，不保存邮件正文。",
                        rows = buildList { state.log.forEach { entry -> add { LogRow(entry) } } },
                    )
                }
            }
            item(key = "clear") {
                GroupedSection(rows = listOf({ ActionRow("删除邮箱账号", onClick = { confirmClear = true }, destructive = true) }))
            }
        }
    }
    if (passwordHelp) {
        AlertDialog(
            onDismissRequest = { passwordHelp = false },
            title = { Text("获取客户端专用密码") },
            text = { Text(PASSWORD_STEPS) },
            confirmButton = { TextButton(onClick = { passwordHelp = false; onOpenWebMail() }) { Text("打开邮箱网页版") } },
            dismissButton = { TextButton(onClick = { passwordHelp = false }) { Text("知道了") } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("删除邮箱账号？") },
            text = { Text("会删除本机保存的邮箱地址、专用密码和同步记录。已经导入的任务不受影响。") },
            confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text("删除", color = UstcTheme.colors.urgent) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun LogRow(entry: MailLogEntry) {
    val colors = UstcTheme.colors
    Column(Modifier.fillMaxWidth().heightIn(min = UstcDimens.rowMinHeight).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(entry.subject, style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
        Text(logDetail(entry), style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

/** “教务处 · 10月14日 09:30 · 提取 1 项” or “… · 没有同时出现任务关键词和日期”. */
internal fun logDetail(entry: MailLogEntry): String = listOf(
    entry.sender,
    time(entry.sentAt),
    if (entry.count > 0) "提取 ${entry.count} 项" else entry.explanation.ifBlank { "没有任务" },
).filter { it.isNotBlank() }.joinToString(" · ")

private const val WEB_MAIL = "https://mail.ustc.edu.cn/"

/** From the school's Foxmail guide (mail.ustc.edu.cn/notice/foxmail/) and the web mail's client-settings help. */
private const val PASSWORD_STEPS =
    "1. 用浏览器打开 mail.ustc.edu.cn，用邮箱账号和密码登录。\n" +
        "2. 点左下角的“设置”，进入“安全设置 → 客户端专用密码”。\n" +
        "3. 点“生成专用密码”，复制生成的 16 位密码。它只在生成时显示一次，最多可以生成 6 个。\n" +
        "4. 回到这里粘贴到“客户端专用密码”，不用输空格。\n\n" +
        "开启过二次验证或生成过专用密码的账号，邮件客户端只能用专用密码登录，原来的邮箱密码用不了。"

private fun time(millis: Long): String = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(millis))
