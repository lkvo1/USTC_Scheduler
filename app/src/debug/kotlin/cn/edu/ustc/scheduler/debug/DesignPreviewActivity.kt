package cn.edu.ustc.scheduler.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.feature.home.HomeActions
import cn.edu.ustc.scheduler.feature.home.HomeModel
import cn.edu.ustc.scheduler.feature.home.HomeScreen
import cn.edu.ustc.scheduler.feature.home.HomeState
import cn.edu.ustc.scheduler.feature.navigation.AdaptiveNavigationContent
import cn.edu.ustc.scheduler.feature.navigation.NavigationSelection
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.LocalDateTime

/** Debug APK only. Fixed sample content never reads or writes accounts, notifications or tasks. */
class DesignPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val scenario = intent.getStringExtra("scenario").orEmpty()
        val now = LocalDateTime.of(2026, 10, 12, 13, 35)
        val state = sample(scenario, now)
        setContent { UstcTheme { PreviewShell(state, now) } }
    }
}

@Composable
private fun PreviewShell(state: HomeState, now: LocalDateTime) {
    val rail = LocalConfiguration.current.screenWidthDp >= 600
    val shell = Modifier.fillMaxSize().background(UstcTheme.colors.header)
        .windowInsetsPadding(WindowInsets.safeDrawing)
    if (rail) {
        Row(shell) {
            AdaptiveNavigationContent(0, true, NavigationSelection {})
            Box(Modifier.weight(1f)) { HomeScreen(state, now, PreviewActions, onOpenDay = {}, onLogin = {}) }
        }
    } else {
        Column(shell) {
            Box(Modifier.weight(1f)) { HomeScreen(state, now, PreviewActions, onOpenDay = {}, onLogin = {}) }
            AdaptiveNavigationContent(0, false, NavigationSelection {})
        }
    }
}

private fun sample(scenario: String, now: LocalDateTime): HomeState {
    if (scenario == "empty") return HomeModel.build(emptyList(), emptyList(), null, true, now)
    val date = now.toLocalDate()
    val overflow = scenario == "overflow"
    val events = listOf(
        CampusEvent("preview:linear", EventKind.COURSE,
            if (overflow) "线性代数与解析几何：矩阵分解及其在工程实践中的应用" else "线性代数",
            date.atTime(14, 0), date.atTime(15, 35), if (overflow) "东区第二教学楼 102 教室，请从南侧楼梯进入" else "东区教二楼 102"),
        CampusEvent("preview:group", EventKind.SECOND_CLASS, "学习小组讨论",
            date.atTime(18, 30), date.atTime(19, 30), "第二教学楼"),
    )
    fun task(id: String, title: String, source: String, due: LocalDateTime?) = Task().apply {
        this.id = "preview:$id"
        this.title = title
        this.source = source
        this.dueAt = due?.atZone(CAMPUS_ZONE)?.toInstant()?.toEpochMilli() ?: 0L
        this.createdAt = now.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
        this.originalText = title
    }
    val tasks = listOf(
        task("experiment", if (overflow) "提交大学物理实验报告、原始记录与误差分析补充材料" else "提交实验报告", "大学物理实验", date.atTime(16, 0)),
        task("ta", "助教周汇报", "助教管理", date.atTime(20, 0)),
        task("future", "准备课程展示", "课程群", date.plusDays(2).atTime(18, 0)),
        task("undated", "确认下次习题课时间", "课程群", null),
    )
    return HomeModel.build(tasks, events, null, true, now)
}

private object PreviewActions : HomeActions {
    override fun add() = Unit
    override fun paste() = Unit
    override fun openTask(taskId: String) = Unit
    override fun toggleTask(taskId: String, done: Boolean) = Unit
    override fun setTime(taskId: String) = Unit
    override fun dismiss(taskId: String) = Unit
    override fun openAllTasks() = Unit
    override fun showPlan(evening: Boolean) = Unit
    override fun demo() = Unit
}
