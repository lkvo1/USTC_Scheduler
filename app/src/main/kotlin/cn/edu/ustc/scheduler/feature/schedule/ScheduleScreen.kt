package cn.edu.ustc.scheduler.feature.schedule

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.Urgency
import cn.edu.ustc.scheduler.feature.campus.CampusAccountActivity
import cn.edu.ustc.scheduler.feature.campus.CampusCalendarCard
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.feature.mail.MailRepository
import cn.edu.ustc.scheduler.feature.campus.CampusState
import cn.edu.ustc.scheduler.feature.campus.CasLoginActivity
import cn.edu.ustc.scheduler.feature.campus.DayScheduleActivity
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings
import cn.edu.ustc.scheduler.ui.components.CardHeader
import cn.edu.ustc.scheduler.ui.components.CheckCircle
import cn.edu.ustc.scheduler.ui.components.FilterChips
import cn.edu.ustc.scheduler.ui.components.FloatingAddButton
import cn.edu.ustc.scheduler.ui.components.SegmentedControl
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.components.TabPage
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** Task actions shared by the 今天 and 日程 pages; the dialogs behind them live in MainActivity. */
interface TaskActions {
    fun record()
    fun openTask(taskId: String)
    fun toggleTask(taskId: String, done: Boolean)
}

/** Owned by the activity, so rebuilding a ComposeView does not discard the reader's place. */
class SchedulePosition(saved: Bundle?) {
    var view by mutableIntStateOf(saved?.getInt("schedule_view")?.coerceIn(0, 1) ?: 0)
    var filter by mutableIntStateOf(saved?.getInt("filter")?.coerceIn(TaskFilter.entries.indices) ?: 0)
    var month by mutableStateOf(saved?.getString("schedule_month")?.let(YearMonth::parse) ?: YearMonth.now(CAMPUS_ZONE))
    private val scrolls = List(TaskFilter.entries.size + 1) { index ->
        ScrollState(saved?.getInt("schedule_scroll_$index") ?: 0)
    }
    val scroll: ScrollState get() = scrolls[if (view == 0) filter else scrolls.lastIndex]

    fun save(out: Bundle) {
        out.putInt("schedule_view", view)
        out.putInt("filter", filter)
        out.putString("schedule_month", month.toString())
        scrolls.forEachIndexed { index, state -> out.putInt("schedule_scroll_$index", state.value) }
    }
}

/** Entry point for MainActivity's 日程 tab. */
object ScheduleEmbed {
    @JvmStatic
    fun create(
        activity: ComponentActivity,
        tasks: List<Task>,
        actions: TaskActions,
        position: SchedulePosition,
    ): View = ComposeView(activity).apply {
        CampusRepository.load(activity)
        CampusRepository.refresh(activity, force = false)
        MailRepository.refresh(activity, force = false)
        val snapshot = tasks.toList()
        val gentle = WellbeingSettings.gentleOverdue(activity)
        setContent {
            UstcTheme {
                val campus by CampusRepository.state.collectAsState()
                var now by remember { mutableStateOf(LocalDateTime.now(CAMPUS_ZONE)) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(30_000)
                        now = LocalDateTime.now(CAMPUS_ZONE)
                    }
                }
                ScheduleScreen(
                    tasks = snapshot,
                    campus = campus,
                    now = now,
                    position = position,
                    actions = actions,
                    onOpenDay = { date -> activity.startActivity(DayScheduleActivity.intent(activity, date)) },
                    onLogin = { activity.startActivity(Intent(activity, CasLoginActivity::class.java)) },
                    onRefresh = { CampusRepository.refresh(activity, force = true) },
                    onOpenAccount = { activity.startActivity(Intent(activity, CampusAccountActivity::class.java)) },
                    gentleOverdue = gentle,
                )
            }
        }
    }
}

@Composable
fun ScheduleScreen(
    tasks: List<Task>,
    campus: CampusState,
    now: LocalDateTime,
    position: SchedulePosition,
    actions: TaskActions,
    onOpenDay: (LocalDate) -> Unit,
    onLogin: () -> Unit,
    onRefresh: () -> Unit,
    onOpenAccount: () -> Unit,
    gentleOverdue: Boolean = false,
) {
    val view = position.view
    val filter = position.filter
    Box(Modifier.fillMaxSize()) {
        TabPage(title = "日程", bottomPadding = 88.dp, scrollState = position.scroll) {
            SegmentedControl(listOf("清单", "月历"), selected = view, onSelect = { position.view = it })
            if (view == 0) {
                FilterChips(TaskFilter.entries.map { it.label }, selected = filter, onSelect = { position.filter = it })
                val groups = remember(tasks, filter, now) { ScheduleModel.groups(tasks, TaskFilter.entries[filter], now, gentleOverdue = gentleOverdue) }
                if (groups.isEmpty()) {
                    EmptyList(TaskFilter.entries[filter])
                } else {
                    groups.forEach { group -> GroupCard(group, actions) }
                }
            } else {
                CampusCalendarCard(
                    state = campus,
                    month = position.month,
                    onMonthChange = { position.month = it },
                    taskEvents = remember(tasks, campus.snapshot) { CampusRepository.taskEvents(tasks, campus.snapshot?.events.orEmpty()) },
                    onOpenDay = onOpenDay,
                    onLogin = onLogin,
                    onRefresh = onRefresh,
                    onOpenAccount = onOpenAccount,
                )
            }
        }
        FloatingAddButton(onClick = actions::record, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
    }
}

@Composable
private fun GroupCard(group: TaskGroup, actions: TaskActions) {
    val colors = UstcTheme.colors
    SurfaceCard {
        CardHeader(group.title, action = "${group.items.size} 项")
        group.items.forEachIndexed { index, item ->
            if (index > 0) Box(Modifier.padding(start = UstcDimens.touchTarget).fillMaxWidth().height(UstcDimens.hairline).background(colors.hairline))
            TaskRow(item, actions)
        }
    }
}

@Composable
private fun TaskRow(item: TaskItem, actions: TaskActions) {
    val colors = UstcTheme.colors
    val ring = when {
        item.overdue || item.urgency == Urgency.URGENT -> colors.urgent
        item.urgency == Urgency.WARNING -> colors.warning
        else -> colors.outline
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = UstcDimens.rowMinHeight)
            // The device UI checks open a task by this description.
            .semantics { contentDescription = "日程详情：" + item.title }
            .clickable(role = Role.Button) { actions.openTask(item.id) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckCircle(
            checked = item.done,
            onToggle = { actions.toggleTask(item.id, !item.done) },
            contentDescription = (if (item.done) "恢复任务：" else "完成任务：") + item.title,
            ringColor = ring,
        )
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(
                item.title, style = UstcTheme.typography.bodyLarge,
                color = if (item.done) colors.onSurfaceVariant else colors.onSurface,
                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(item.source, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            item.label, style = UstcTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            // Same rule as the ring: red when overdue or due within two hours, amber within a day.
            color = when {
                item.overdue || item.urgency == Urgency.URGENT -> colors.urgent
                item.urgency == Urgency.WARNING -> colors.warning
                else -> colors.onSurfaceVariant
            },
            modifier = Modifier.padding(start = 8.dp, end = 4.dp),
        )
    }
}

@Composable
private fun EmptyList(filter: TaskFilter) {
    val colors = UstcTheme.colors
    SurfaceCard {
        Text(
            if (filter == TaskFilter.DONE) "还没有完成的任务" else "这里还是空的",
            style = UstcTheme.typography.titleMedium, color = colors.onSurface,
        )
        Text(
            if (filter == TaskFilter.DONE) "完成一项任务后，它会出现在这里。" else "点右下角的加号记录第一项任务。",
            style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
        )
    }
}
