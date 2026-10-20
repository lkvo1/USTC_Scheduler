package cn.edu.ustc.scheduler.feature.recurring

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import cn.edu.ustc.scheduler.ui.components.EmptyState
import cn.edu.ustc.scheduler.ui.components.Feedback
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.LocalDateTime
import java.util.concurrent.Executors

/**
 * Settings → 重复任务: every repeating task with its pattern, end and what is left; tapping one asks
 * whether to stop it. New ones are written from the add sheet's "记录重复任务".
 */
class RecurringListActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var rules by mutableStateOf(emptyList<RecurringRule>())
    private var stopping by mutableStateOf<RecurringRule?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        rules = RecurringTasks.rules(this)
        setContent { UstcTheme { Screen() } }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun stop(rule: RecurringRule) {
        val app = applicationContext
        worker.execute {
            val done = runCatching { TaskStore(app).use { RecurringTasks.remove(app, it, rule.id) } }.isSuccess
            runOnUiThread {
                rules = RecurringTasks.rules(this)
                Feedback.show(if (done) "已停止“${rule.title}”" else "没能停止，请重试")
            }
        }
    }

    @Composable
    private fun Screen() {
        val now = LocalDateTime.now(CAMPUS_ZONE)
        SubpageScaffold(title = "重复任务", onBack = ::finish) {
            item(key = "list") {
                if (rules.isEmpty()) {
                    EmptyState("还没有重复任务", "在“今天”或“日程”的加号里选“记录重复任务”，一句话写下每周固定要做的事。")
                } else {
                    GroupedSection(
                        footer = "每次只提前加上最近的一次；删掉某一次就是跳过那一周。点一项可以停止它。",
                        rows = rules.map { rule -> { RuleRow(rule, now) { stopping = rule } } },
                    )
                }
            }
        }
        stopping?.let { rule ->
            AlertDialog(
                onDismissRequest = { stopping = null },
                title = { Text("停止这个重复任务？") },
                text = { Text("“${rule.title}”以后不再生成。还没到时间的那一次也会删掉，已经完成或过了的保留。") },
                confirmButton = {
                    TextButton(onClick = { stopping = null; stop(rule) }) { Text("停止", color = UstcTheme.colors.urgent) }
                },
                dismissButton = { TextButton(onClick = { stopping = null }) { Text("取消") } },
                containerColor = UstcTheme.colors.surfaceHigh,
            )
        }
    }

    @Composable
    private fun RuleRow(rule: RecurringRule, now: LocalDateTime, onClick: () -> Unit) {
        val colors = UstcTheme.colors
        val left = rule.remaining(now)
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = UstcDimens.rowMinHeight)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = UstcDimens.rowPaddingHorizontal, vertical = UstcDimens.rowPaddingVertical),
        ) {
            Text(rule.title, style = UstcTheme.typography.bodyLarge, color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                rule.summary() + if (left > 0) " · 还有 $left 次" else " · 已结束",
                style = UstcTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
