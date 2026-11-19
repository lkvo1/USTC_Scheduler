package cn.edu.ustc.scheduler.feature.recurring

import android.os.Bundle
import android.content.SharedPreferences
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import cn.edu.ustc.scheduler.feature.shell.ShellEmbed
import cn.edu.ustc.scheduler.feature.task.FormWindow
import cn.edu.ustc.scheduler.feature.task.LocalWideWindow
import cn.edu.ustc.scheduler.feature.task.RecurringForm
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
 * whether to stop it. The add action opens the same form as the task recorder.
 */
class RecurringListActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var rules by mutableStateOf(emptyList<RecurringRule>())
    private var stopping by mutableStateOf<RecurringRule?>(null)
    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "rules") rules = RecurringTasks.rules(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        setContent {
            val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= ShellEmbed.RAIL_WIDTH_DP.dp
            CompositionLocalProvider(LocalWideWindow provides wide) { UstcTheme { Screen() } }
        }
    }

    override fun onStart() {
        super.onStart()
        RecurringTasks.preferences(this).registerOnSharedPreferenceChangeListener(changes)
        rules = RecurringTasks.rules(this)
    }

    override fun onStop() {
        RecurringTasks.preferences(this).unregisterOnSharedPreferenceChangeListener(changes)
        super.onStop()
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
        var adding by rememberSaveable { mutableStateOf(false) }
        SubpageScaffold(title = "重复任务", onBack = ::finish, actions = {
            TextButton(onClick = { adding = true }) { Text("添加", color = UstcTheme.colors.onShell) }
        }) {
            item(key = "list") {
                if (rules.isEmpty()) {
                    EmptyState("还没有重复任务", "点右上角“添加”，例如每周一汇报一次进度。")
                } else {
                    GroupedSection(
                        footer = "每次生成未来一周的日程。删除单次日程可以跳过那一次，点选规则可以停止重复。",
                        rows = rules.map { rule -> { RuleRow(rule, now) { stopping = rule } } },
                    )
                }
            }
        }
        if (adding) {
            val title = rememberSaveable { mutableStateOf("") }
            val term = remember { RecurringTasks.term(this) }
            FormWindow(onDismissRequest = { adding = false }) {
                RecurringForm("", title, term, onSave = { rule ->
                    adding = false
                    val app = applicationContext
                    worker.execute {
                        val message = runCatching { TaskStore(app).use { RecurringTasks.save(app, it, rule, false) } }
                            .fold({ if (it.added) "已添加重复任务" else "这条重复规则已经存在" }, { "保存失败，请重试" })
                        runOnUiThread { Feedback.show(message) }
                    }
                }, onDismiss = { adding = false }, header = {})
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
                listOfNotNull(rule.summary(), left?.let { if (it > 0) "还有 $it 次" else "已结束" },
                    rule.origin.takeIf(String::isNotBlank)).joinToString(" · "),
                style = UstcTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
