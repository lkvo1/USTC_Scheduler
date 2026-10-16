package cn.edu.ustc.scheduler.feature.home

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.SemesterInfo
import cn.edu.ustc.scheduler.campus.Urgency
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.feature.mail.MailRepository
import cn.edu.ustc.scheduler.feature.campus.CasLoginActivity
import cn.edu.ustc.scheduler.feature.campus.DayScheduleActivity
import cn.edu.ustc.scheduler.feature.schedule.TaskActions
import cn.edu.ustc.scheduler.feature.settings.SetupStep
import cn.edu.ustc.scheduler.feature.settings.SystemActions
import cn.edu.ustc.scheduler.feature.settings.SystemStatus
import cn.edu.ustc.scheduler.feature.settings.fix
import cn.edu.ustc.scheduler.feature.settings.missingSetup
import cn.edu.ustc.scheduler.feature.wellbeing.CheckInCard
import cn.edu.ustc.scheduler.feature.wellbeing.CheckInPrompt
import cn.edu.ustc.scheduler.feature.wellbeing.LoadModel
import cn.edu.ustc.scheduler.feature.wellbeing.MoodModel
import cn.edu.ustc.scheduler.feature.wellbeing.WeekLoad
import cn.edu.ustc.scheduler.feature.wellbeing.WeekLoadCard
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingActivity
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingNotices
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings
import cn.edu.ustc.scheduler.ui.components.CardHeader
import cn.edu.ustc.scheduler.ui.components.CheckCircle
import cn.edu.ustc.scheduler.ui.components.FloatingAddButton
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.components.TabPage
import cn.edu.ustc.scheduler.ui.theme.DarkUstcColors
import cn.edu.ustc.scheduler.ui.theme.LightUstcColors
import cn.edu.ustc.scheduler.ui.theme.UstcColors
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the home page asks MainActivity to do; the task dialogs still live in Java. */
interface HomeActions : TaskActions {
    /** A task without a date: open the editor so the user can pick one. */
    fun setTime(taskId: String)
    /** A task without a date that the user does not need; deleting it also blocks re-import. */
    fun dismiss(taskId: String)
    fun openAllTasks()
    fun showPlan(evening: Boolean)
    fun demo()
}

/** Colors for the chrome MainActivity still builds with Views (bottom bar, system bars). */
class ChromePalette(
    @JvmField val background: Int,
    @JvmField val surface: Int,
    @JvmField val label: Int,
    @JvmField val secondaryLabel: Int,
    @JvmField val accent: Int,
    @JvmField val separator: Int,
    @JvmField val dark: Boolean,
)

/** Entry point for MainActivity's 今天 tab: the whole page, scrolling on its own. */
object HomeEmbed {
    @JvmStatic
    fun create(activity: ComponentActivity, tasks: List<Task>, actions: HomeActions, system: SystemActions): View = ComposeView(activity).apply {
        CampusRepository.load(activity)
        CampusRepository.refresh(activity, force = false)
        MailRepository.refresh(activity, force = false)
        val snapshot = tasks.toList()
        // Read on each render; MainActivity re-renders on resume, i.e. after returning from system settings.
        val missing = SystemStatus.read(activity).missingSetup()
        val gentle = WellbeingSettings.gentleOverdue(activity)
        val checkIn = WellbeingNotices.homePrompt(activity, LocalDate.now(CAMPUS_ZONE))
        val weekOn = WellbeingSettings.enabled(activity, WellbeingSettings.WEEK_LOAD)
        // Past weeks only count once both the timetable and the task list cover them.
        val firstTask = snapshot.filter { it.createdAt > 0 }.minOfOrNull { it.createdAt }?.let { MoodModel.date(it) }
        setContent {
            UstcTheme {
                val campus by CampusRepository.state.collectAsState()
                var now by remember { mutableStateOf(LocalDateTime.now(CAMPUS_ZONE)) }
                // Countdowns and the "now" line move on without a re-render from Java.
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(30_000)
                        now = LocalDateTime.now(CAMPUS_ZONE)
                    }
                }
                val state = remember(campus, now) {
                    HomeModel.build(snapshot, campus.snapshot?.events.orEmpty(), campus.snapshot?.semester, campus.loggedIn, now, gentleOverdue = gentle)
                }
                val week = remember(campus, now.toLocalDate(), now.hour) {
                    if (!weekOn) null else {
                        val since = listOfNotNull(campus.snapshot?.semester?.firstMonday, firstTask).maxOrNull()
                        LoadModel.week(snapshot, campus.snapshot?.events.orEmpty(), now, since)
                    }
                }
                HomeScreen(
                    state = state,
                    now = now,
                    week = week,
                    actions = actions,
                    onOpenDay = { date -> activity.startActivity(DayScheduleActivity.intent(activity, date)) },
                    onLogin = { activity.startActivity(Intent(activity, CasLoginActivity::class.java)) },
                    missingSetup = missing,
                    onFixSetup = { step -> system.fix(step) },
                    checkIn = checkIn,
                    onCheckIn = { activity.startActivity(WellbeingActivity.checkInIntent(activity, evening = false)) },
                )
            }
        }
    }

    /** Same palette UstcTheme picks, as ARGB ints for View code. */
    @JvmStatic
    fun palette(context: Context): ChromePalette {
        val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val c = if (dark) DarkUstcColors else LightUstcColors
        return ChromePalette(
            background = c.background.toArgb(),
            surface = c.surface.toArgb(),
            label = c.label.toArgb(),
            secondaryLabel = c.secondaryLabel.toArgb(),
            accent = c.accent.toArgb(),
            separator = c.separator.toArgb(),
            dark = dark,
        )
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val WEEKDAY_TIME = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.CHINA)
private val MONTH_DAY = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
private val TIME_COLUMN = 44.dp
private val RAIL_COLUMN = 20.dp

@Composable
fun HomeScreen(
    state: HomeState,
    now: LocalDateTime,
    actions: HomeActions,
    onOpenDay: (LocalDate) -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
    missingSetup: List<SetupStep> = emptyList(),
    onFixSetup: (SetupStep) -> Unit = {},
    checkIn: CheckInPrompt? = null,
    onCheckIn: () -> Unit = {},
    week: WeekLoad? = null,
) {
    Box(modifier.fillMaxSize()) {
        // Bottom room so the add button never hides the last card.
        TabPage(title = "今天", subtitle = state.dateLine, bottomPadding = 88.dp) {
            if (missingSetup.isNotEmpty()) SetupCard(missingSetup, onFixSetup)
            SummaryCard(state)
            if (week != null) WeekLoadCard(week)
            if (state.confirms.isNotEmpty()) ConfirmCard(state, actions)
            TimelineCard(state, now, actions, onOpenDay, onLogin)
            TodoCard(state, actions)
            TomorrowCard(state, actions, onOpenDay)
            if (checkIn != null) CheckInCard(checkIn, onCheckIn)
        }
        FloatingAddButton(onClick = { actions.add() }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
    }
}

/** Only the permissions still missing; the card disappears once everything needed is on. */
@Composable
private fun SetupCard(steps: List<SetupStep>, onFix: (SetupStep) -> Unit) {
    val colors = UstcTheme.colors
    SurfaceCard(Modifier.border(1.dp, colors.warning.copy(alpha = 0.5f), RoundedCornerShape(UstcDimens.cardCorner))) {
        Text("还差 ${steps.size} 步，蜗壳就能自己工作", style = UstcTheme.typography.headline, color = colors.label)
        steps.forEachIndexed { index, step ->
            if (index > 0) Hairline()
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onFix(step) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(step.title, style = UstcTheme.typography.subheadline, color = colors.label)
                    Text(step.detail, style = UstcTheme.typography.caption, color = colors.secondaryLabel)
                }
                Text("去开启 ›", style = UstcTheme.typography.footnote, fontWeight = FontWeight.SemiBold, color = colors.warning)
            }
        }
    }
}

@Composable
private fun SummaryCard(state: HomeState) {
    val colors = UstcTheme.colors
    SurfaceCard {
        Text(state.headline, style = UstcTheme.typography.headline, color = colors.label)
        if (state.next != null) {
            Text(state.next, style = UstcTheme.typography.subheadline, color = colors.secondaryLabel, modifier = Modifier.padding(top = 2.dp))
        }
        Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(0.5.dp).background(colors.separator))
        Row(Modifier.fillMaxWidth()) {
            Stat("课程", state.courseCount, colors.label, Modifier.weight(1f))
            Stat("截止", state.dueCount, if (state.dueCount > 0) colors.warning else colors.label, Modifier.weight(1f))
            Stat("待确认", state.confirmCount, colors.label, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Stat(label: String, value: Int, color: Color, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(value.toString(), style = UstcTheme.typography.title2, color = color)
        Text(label, style = UstcTheme.typography.caption, color = UstcTheme.colors.secondaryLabel)
    }
}

@Composable
private fun ConfirmCard(state: HomeState, actions: HomeActions) {
    val colors = UstcTheme.colors
    SurfaceCard(Modifier.border(1.dp, colors.separator, RoundedCornerShape(UstcDimens.cardCorner))) {
        CardHeader("待确认", action = if (state.confirmCount > state.confirms.size) "共 ${state.confirmCount} 项" else null)
        state.confirms.forEachIndexed { index, item ->
            if (index > 0) Hairline(Modifier.padding(vertical = 8.dp))
            Text(item.source, style = UstcTheme.typography.caption, color = colors.secondaryLabel)
            Text(
                "“${item.text}”", style = UstcTheme.typography.subheadline, color = colors.label,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
            )
            Text(item.note, style = UstcTheme.typography.caption, color = colors.secondaryLabel, modifier = Modifier.padding(top = 2.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("设置时间", onClick = { actions.setTime(item.taskId) }, modifier = Modifier.weight(1f))
                PillButton("不需要", onClick = { actions.dismiss(item.taskId) }, modifier = Modifier.weight(1f), primary = false)
            }
        }
    }
}

@Composable
private fun TimelineCard(
    state: HomeState,
    now: LocalDateTime,
    actions: HomeActions,
    onOpenDay: (LocalDate) -> Unit,
    onLogin: () -> Unit,
) {
    val colors = UstcTheme.colors
    SurfaceCard {
        CardHeader("时间线", action = "查看全天", onAction = { onOpenDay(state.today) })
        state.spans.forEach { span ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("跨天", style = UstcTheme.typography.caption, color = colors.secondaryLabel, modifier = Modifier.width(TIME_COLUMN))
                Text(
                    span.title + " · 至 " + span.end.format(MONTH_DAY), style = UstcTheme.typography.subheadline, color = colors.label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
            }
        }
        if (state.timeline.isEmpty()) {
            Text(
                if (state.loggedIn) "今天没有课程、活动和截止。" else "登录统一身份认证后，这里会显示今天的课程和第二课堂活动。",
                style = UstcTheme.typography.subheadline, color = colors.secondaryLabel,
            )
            if (!state.loggedIn) {
                Text(
                    "登录统一身份认证 ›", style = UstcTheme.typography.subheadline, color = colors.accent,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onLogin).padding(vertical = 8.dp),
                )
            }
        } else {
            val last = state.timeline.lastIndex
            state.timeline.forEachIndexed { index, entry ->
                if (index == state.nowIndex) NowLine(now, first = index == 0, last = false)
                TimelineRow(
                    entry = entry,
                    now = now,
                    gentle = state.gentleOverdue,
                    first = index == 0 && state.nowIndex != 0,
                    last = index == last && state.nowIndex != state.timeline.size,
                    onClick = { if (entry.taskId != null) actions.openTask(entry.taskId) else onOpenDay(state.today) },
                )
            }
            if (state.nowIndex == state.timeline.size) NowLine(now, first = false, last = true)
        }
    }
}

@Composable
private fun TimelineRow(entry: TimelineEntry, now: LocalDateTime, gentle: Boolean, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val colors = UstcTheme.colors
    val faded = entry.status == EntryStatus.PAST || entry.status == EntryStatus.DONE
    val subtitle = when {
        entry.kind == EntryKind.DEADLINE && entry.tentativeTime -> entry.detail + " · 原文没写时刻"
        entry.kind == EntryKind.DEADLINE -> entry.detail + " · 截止"
        entry.kind == EntryKind.EXAM -> listOf("考试", entry.detail).filter { it.isNotBlank() }.joinToString(" · ")
        else -> entry.detail
    }
    Row(
        Modifier
            .fillMaxWidth()
            // heightIn first: height(IntrinsicSize.Min) then takes the larger of the two.
            .heightIn(min = 48.dp)
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .alpha(if (faded) 0.45f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            entry.start.format(TIME), style = UstcTheme.typography.caption, color = colors.secondaryLabel,
            textAlign = TextAlign.End, modifier = Modifier.width(TIME_COLUMN).padding(end = 6.dp),
        )
        Rail(first, last) { Node(entry) }
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                entry.title, style = UstcTheme.typography.subheadline,
                fontWeight = if (entry.status == EntryStatus.ONGOING) FontWeight.SemiBold else FontWeight.Normal,
                color = colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = UstcTheme.typography.caption, color = colors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Trailing(entry, now, gentle)
    }
}

@Composable
private fun Trailing(entry: TimelineEntry, now: LocalDateTime, gentle: Boolean) {
    val colors = UstcTheme.colors
    val (text, color) = when (entry.status) {
        EntryStatus.ONGOING -> "进行中" to colors.accent
        EntryStatus.OVERDUE -> (if (gentle) "已过截止" else "已逾期") to colors.urgent
        EntryStatus.DONE -> (if (entry.kind == EntryKind.DEADLINE) "已完成" else "") to colors.secondaryLabel
        EntryStatus.UPCOMING -> if (entry.kind == EntryKind.DEADLINE) countdown(entry.end, now) to urgencyColor(colors, entry.urgency) else "" to colors.secondaryLabel
        EntryStatus.PAST -> "" to colors.secondaryLabel
    }
    if (text.isNotEmpty()) {
        Text(text, style = UstcTheme.typography.caption, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.padding(end = 4.dp))
    }
}

/** The vertical line through the timeline, with [content] (a node) centered on it. */
@Composable
private fun Rail(first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val colors = UstcTheme.colors
    Box(Modifier.width(RAIL_COLUMN).fillMaxHeight(), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxHeight().width(2.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth().background(if (first) Color.Transparent else colors.separator))
            Box(Modifier.weight(1f).fillMaxWidth().background(if (last) Color.Transparent else colors.separator))
        }
        content()
    }
}

/** Classes are filled dots, activities rings, exams red dots, deadlines diamonds colored by urgency. */
@Composable
private fun Node(entry: TimelineEntry) {
    val colors = UstcTheme.colors
    Box(Modifier.clip(CircleShape).background(colors.surface).padding(3.dp), contentAlignment = Alignment.Center) {
        when (entry.kind) {
            EntryKind.COURSE -> Box(Modifier.size(12.dp).clip(CircleShape).background(colors.accent))
            EntryKind.EXAM -> Box(Modifier.size(12.dp).clip(CircleShape).background(colors.urgent))
            EntryKind.ACTIVITY -> Box(Modifier.size(12.dp).border(2.dp, colors.accent, CircleShape))
            EntryKind.DEADLINE -> Box(
                Modifier.size(12.dp).padding(1.dp).rotate(45f).clip(RoundedCornerShape(2.dp))
                    .background(if (entry.status == EntryStatus.DONE) colors.secondaryLabel else urgencyColor(colors, entry.urgency)),
            )
        }
    }
}

@Composable
private fun NowLine(now: LocalDateTime, first: Boolean, last: Boolean) {
    val colors = UstcTheme.colors
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics { contentDescription = "现在 " + now.format(TIME) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            now.format(TIME), style = UstcTheme.typography.caption, fontWeight = FontWeight.SemiBold, color = colors.urgent,
            textAlign = TextAlign.End, modifier = Modifier.width(TIME_COLUMN).padding(end = 6.dp),
        )
        Rail(first, last) { Box(Modifier.size(8.dp).clip(CircleShape).background(colors.urgent)) }
        Box(Modifier.weight(1f).height(1.5.dp).background(colors.urgent))
    }
}

@Composable
private fun TodoCard(state: HomeState, actions: HomeActions) {
    val colors = UstcTheme.colors
    SurfaceCard {
        CardHeader(
            "待办",
            action = if (state.todoTotal > state.todos.size) "全部 ${state.todoTotal} 项" else null,
            onAction = { actions.openAllTasks() },
        )
        if (state.todos.isEmpty()) {
            Text(
                if (state.noTasks) "还没有待办。粘贴一条群通知，或者先看看示例。" else "今天以外没有待完成的任务。",
                style = UstcTheme.typography.subheadline, color = colors.secondaryLabel,
            )
            if (state.noTasks) {
                PillButton("体验示例", onClick = { actions.demo() }, modifier = Modifier.padding(top = 10.dp), primary = false)
            }
        } else {
            state.todos.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { actions.openTask(item.taskId) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CheckCircle(
                        checked = false,
                        onToggle = { actions.toggleTask(item.taskId, true) },
                        contentDescription = "完成任务：" + item.title,
                        ringColor = if (item.overdue) colors.urgent else urgencyColor(colors, item.urgency, colors.tertiaryLabel),
                    )
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        Text(item.title, style = UstcTheme.typography.subheadline, color = colors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(item.source, style = UstcTheme.typography.caption, color = colors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        dueLabel(item, state.today, state.gentleOverdue), style = UstcTheme.typography.caption,
                        color = if (item.overdue) colors.urgent else colors.secondaryLabel,
                        modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TomorrowCard(state: HomeState, actions: HomeActions, onOpenDay: (LocalDate) -> Unit) {
    val colors = UstcTheme.colors
    val tomorrow = state.today.plusDays(1)
    SurfaceCard {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onOpenDay(tomorrow) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(state.tomorrowLine, style = UstcTheme.typography.subheadline, color = colors.label, modifier = Modifier.weight(1f))
            Text("›", style = UstcTheme.typography.headline, color = colors.tertiaryLabel)
        }
        if (state.tomorrowExpanded && state.tomorrow.isNotEmpty()) {
            Column(Modifier.padding(top = 4.dp)) {
                state.tomorrow.forEach { entry ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.start.format(TIME), style = UstcTheme.typography.caption, color = colors.secondaryLabel, modifier = Modifier.width(TIME_COLUMN))
                        Text(
                            if (entry.kind == EntryKind.DEADLINE) entry.title + " 截止" else entry.title,
                            style = UstcTheme.typography.subheadline, color = colors.label,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        Hairline(Modifier.padding(vertical = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(
                "早间计划 ›", style = UstcTheme.typography.footnote, color = colors.accent,
                modifier = Modifier.clickable(role = Role.Button) { actions.showPlan(false) }.padding(vertical = 4.dp),
            )
            Text(
                "晚间复盘 ›", style = UstcTheme.typography.footnote, color = colors.accent,
                modifier = Modifier.clickable(role = Role.Button) { actions.showPlan(true) }.padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(0.5.dp).background(UstcTheme.colors.separator))
}

private fun urgencyColor(colors: UstcColors, urgency: Urgency, normal: Color = colors.accent): Color = when (urgency) {
    Urgency.URGENT -> colors.urgent
    Urgency.WARNING -> colors.warning
    Urgency.NORMAL -> normal
    Urgency.CALM -> colors.secondaryLabel
}

private fun countdown(due: LocalDateTime, now: LocalDateTime): String {
    val minutes = Duration.between(now, due).toMinutes()
    return if (minutes < 60) "还剩 ${maxOf(1, minutes)} 分钟" else "还剩 ${minutes / 60} 小时"
}

private fun dueLabel(item: TodoItem, today: LocalDate, gentle: Boolean): String {
    val day = item.due.toLocalDate()
    return when {
        item.overdue && gentle -> Overdue.label(item.due, today)
        item.overdue -> "已逾期 · " + item.due.format(MONTH_DAY)
        day == today.plusDays(1) -> "明天 " + item.due.format(TIME)
        day.isBefore(today.plusDays(7)) -> item.due.format(WEEKDAY_TIME)
        else -> item.due.format(MONTH_DAY)
    }
}

// Sample data for previews only: a Tuesday in teaching week 8, at 10:20 during the second class.
private fun previewState(): Pair<HomeState, LocalDateTime> {
    val now = LocalDateTime.of(2026, 10, 13, 10, 20)
    val day = now.toLocalDate()
    fun at(h: Int, m: Int) = day.atTime(h, m)
    val events = listOf(
        CampusEvent("c1", EventKind.COURSE, "线性代数(B1)", at(7, 50), at(9, 25), "三教 3A101"),
        CampusEvent("c2", EventKind.COURSE, "大学物理(A)", at(9, 45), at(11, 20), "五教 5104"),
        CampusEvent("c3", EventKind.COURSE, "程序设计 II", at(14, 0), at(15, 35), "三教 3C201"),
        CampusEvent("y1", EventKind.SECOND_CLASS, "讲座：量子信息入门", at(19, 0), at(20, 30), "东区礼堂"),
    )
    fun millis(t: LocalDateTime) = t.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
    val tasks = listOf(
        Task().apply { title = "物理实验预习报告"; source = "BB · 大学物理实验"; dueAt = millis(at(18, 0)) },
        Task().apply { title = "线代第 5 次作业"; source = "QQ · 线代课程群"; dueAt = millis(at(23, 59)); notes = "原文未给具体时刻，暂按当日23:59提醒，可修改" },
        Task().apply { title = "习题课改时间"; source = "QQ · 数分习题课群"; originalText = "下周三习题课改到晚上 7 点"; notes = "原文里有多个日期，需要确认" },
        Task().apply { title = "开题报告初稿"; source = "微信 · 课题组群"; dueAt = millis(day.plusDays(3).atTime(23, 59)) },
    )
    val semester = SemesterInfo(1L, "2026 秋", day.minusWeeks(7).minusDays(1), 18)
    return HomeModel.build(tasks, events, semester, loggedIn = true, now = now) to now
}

private object PreviewActions : HomeActions {
    override fun add() {}
    override fun paste() {}
    override fun openTask(taskId: String) {}
    override fun toggleTask(taskId: String, done: Boolean) {}
    override fun setTime(taskId: String) {}
    override fun dismiss(taskId: String) {}
    override fun openAllTasks() {}
    override fun showPlan(evening: Boolean) {}
    override fun demo() {}
}

@Preview(name = "Home · light", showBackground = true, heightDp = 1100)
@Composable
private fun HomePreview() {
    val (state, now) = previewState()
    UstcTheme(darkTheme = false) { HomeScreen(state, now, PreviewActions, onOpenDay = {}, onLogin = {}) }
}

@Preview(name = "Home · dark", showBackground = true, backgroundColor = 0xFF000000, heightDp = 1100)
@Composable
private fun HomeDarkPreview() {
    val (state, now) = previewState()
    UstcTheme(darkTheme = true) { HomeScreen(state, now, PreviewActions, onOpenDay = {}, onLogin = {}) }
}
