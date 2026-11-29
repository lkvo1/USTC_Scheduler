package cn.edu.ustc.scheduler.feature.home

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import cn.edu.ustc.scheduler.feature.shell.ShellBrandMark
import cn.edu.ustc.scheduler.feature.shell.ShellEmbed
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.feature.task.HomeworkReview
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.SemesterInfo
import cn.edu.ustc.scheduler.campus.Urgency
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.feature.campus.DayScheduleActivity
import cn.edu.ustc.scheduler.feature.mail.MailRepository
import cn.edu.ustc.scheduler.ui.components.FloatingAddButton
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
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue
import cn.edu.ustc.scheduler.feature.wellbeing.WeekLoad
import cn.edu.ustc.scheduler.feature.wellbeing.WeekLoadCard
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingActivity
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingPage
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingNotices
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings
import cn.edu.ustc.scheduler.ui.components.CardHeader
import cn.edu.ustc.scheduler.ui.components.CardTone
import cn.edu.ustc.scheduler.ui.components.CheckCircle
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.components.TabPage
import cn.edu.ustc.scheduler.ui.theme.DarkUstcColors
import cn.edu.ustc.scheduler.ui.theme.LightUstcColors
import cn.edu.ustc.scheduler.ui.theme.UstcColors
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    fun reviewHomework(review: HomeworkReview)
    fun openAllTasks()
    fun demo()
}

/** Colors for what MainActivity and CasLoginActivity still build with Views: the page frame and the system bars. */
class ChromePalette(
    @JvmField val background: Int,
    @JvmField val surface: Int,
    @JvmField val secondaryLabel: Int,
    /** The moss of headers and the navigation rail; the main window's status bar takes it. */
    @JvmField val shell: Int,
    @JvmField val onShell: Int,
    @JvmField val dark: Boolean,
)

/** Entry point for MainActivity's 今天 tab: the whole page, scrolling on its own. */
object HomeEmbed {
    @JvmStatic
    @JvmOverloads
    fun create(activity: ComponentActivity, tasks: List<Task>, actions: HomeActions, system: SystemActions, scroll: ScrollState = ScrollState(0)): View = ComposeView(activity).apply {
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
                val homework by produceState(emptyList<HomeworkReview>()) {
                    value = withContext(Dispatchers.IO) { TaskStore(activity).use { it.homeworkReviews() } }
                }
                val campus by CampusRepository.state.collectAsState()
                var now by remember { mutableStateOf(LocalDateTime.now(CAMPUS_ZONE)) }
                // Countdowns and the shell lip move on without a re-render from Java.
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(30_000)
                        now = LocalDateTime.now(CAMPUS_ZONE)
                    }
                }
                val state = remember(campus, now, homework) {
                    val awaiting = homework.mapTo(mutableSetOf()) { it.notice.id }
                    HomeModel.build(snapshot.filterNot { it.dueAt == 0L && it.id in awaiting }, campus.snapshot?.events.orEmpty(),
                        campus.snapshot?.semester, campus.loggedIn, now, gentleOverdue = gentle)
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
                    homework = homework,
                    week = week,
                    actions = actions,
                    scroll = scroll,
                    onOpenDay = { date -> activity.startActivity(DayScheduleActivity.intent(activity, date)) },
                    missingSetup = missing,
                    onFixSetup = { step -> system.fix(step) },
                    checkIn = checkIn,
                    onCheckIn = { activity.startActivity(WellbeingActivity.intent(activity, WellbeingPage.CHECK_IN)) },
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
            secondaryLabel = c.onSurfaceVariant.toArgb(),
            shell = c.shell.toArgb(),
            onShell = c.onShell.toArgb(),
            dark = dark,
        )
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val WEEKDAY_TIME = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.CHINA)
private val MONTH_DAY = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
private val TIME_COLUMN = 52.dp
private val AXIS_COLUMN = 28.dp
/** A class is drawn this tall per minute, so its height is its duration (95 minutes ≈ 76dp). */
private const val DP_PER_MINUTE = 0.8f
private val ROW_MIN = 56.dp
private val ROW_MAX = 150.dp
/** Wide enough for two columns: the timeline on the left, the rest on the right. */
private val TWO_COLUMNS = 760.dp
private val PAGE_MAX = 1080.dp

@Composable
fun HomeScreen(
    state: HomeState,
    now: LocalDateTime,
    actions: HomeActions,
    onOpenDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    missingSetup: List<SetupStep> = emptyList(),
    onFixSetup: (SetupStep) -> Unit = {},
    checkIn: CheckInPrompt? = null,
    onCheckIn: () -> Unit = {},
    week: WeekLoad? = null,
    scroll: ScrollState = rememberScrollState(),
    homework: List<HomeworkReview> = emptyList(),
) {
    Box(modifier.fillMaxSize()) {
        // Bottom room so the add button never hides the last row.
        TabPage(title = "今天", bottomPadding = 96.dp, maxWidth = PAGE_MAX, scrollState = scroll, header = { TodayHeader(state, now) }) {
            if (homework.isNotEmpty()) {
                SurfaceCard(tone = CardTone.Notice) {
                    Text("确认作业归属", style = UstcTheme.typography.titleMedium)
                    homework.forEach { review ->
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { actions.reviewHomework(review) }
                            .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(review.notice.source, style = UstcTheme.typography.labelMedium)
                                Text(review.notice.title, style = UstcTheme.typography.bodyLarge)
                            }
                            Text("核对", color = UstcTheme.colors.primary, style = UstcTheme.typography.labelLarge)
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= TWO_COLUMNS) {
                    Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                        Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            if (missingSetup.isNotEmpty()) SetupCard(missingSetup, onFixSetup)
                            TimelineSection(state, now, onOpenDay)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            if (state.confirms.isNotEmpty()) ConfirmCard(state, actions)
                            if (week != null) WeekLoadCard(week)
                            TodoSection(state, actions)
                            TomorrowSection(state, onOpenDay)
                            if (checkIn != null) CheckInCard(checkIn, onCheckIn)
                        }
                    }
                } else {
                    // The first viewport is the header, then the timeline; what waits on the user follows it.
                    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        if (missingSetup.isNotEmpty()) SetupCard(missingSetup, onFixSetup)
                        TimelineSection(state, now, onOpenDay)
                        if (state.confirms.isNotEmpty()) ConfirmCard(state, actions)
                        if (week != null) WeekLoadCard(week)
                        TodoSection(state, actions)
                        TomorrowSection(state, onOpenDay)
                        if (checkIn != null) CheckInCard(checkIn, onCheckIn)
                    }
                }
            }
        }
        FloatingAddButton(onClick = actions::record, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
    }
}

/**
 * The moss header: the date at display size with the shell mark, the teaching week and today's
 * counts, then what comes next with its time in honey and how long until it starts or ends.
 */
@Composable
private fun ColumnScope.TodayHeader(state: HomeState, now: LocalDateTime) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    Row(verticalAlignment = Alignment.CenterVertically) {
        // On wide screens the navigation rail already carries the shell mark.
        val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
        if (windowWidth < ShellEmbed.RAIL_WIDTH_DP.dp) {
            ShellBrandMark(Modifier.padding(end = 10.dp).size(30.dp))
        }
        Text(state.dayTitle, style = type.displaySmall, color = colors.onShell)
    }
    Text(
        listOfNotNull(state.week?.let { "第 $it 周" }, state.headline).joinToString(" · "),
        style = type.bodyMedium, color = colors.onShellVariant, modifier = Modifier.padding(top = 2.dp),
    )
    val next = state.nextEntry
    if (next != null) {
        Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.Top) {
            Text(
                next.start.format(TIME), style = type.headlineMedium.copy(fontFeatureSettings = "tnum"), color = colors.onShellAccent,
                modifier = Modifier.padding(end = 14.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    if (next.kind == EntryKind.DEADLINE) next.title + " 截止" else next.title,
                    style = type.titleLarge, color = colors.onShell, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(nextDetail(next, now), style = type.bodyMedium, color = colors.onShellVariant)
            }
        }
    } else if (state.next != null) {
        Text(state.next, style = type.titleMedium, color = colors.onShell, modifier = Modifier.padding(top = 14.dp))
    }
}

private fun nextDetail(entry: TimelineEntry, now: LocalDateTime): String {
    val where = entry.detail.takeIf { it.isNotBlank() && entry.kind != EntryKind.DEADLINE }
    val whenText = when (entry.status) {
        EntryStatus.ONGOING -> "进行中，${entry.end.format(TIME)} 结束"
        else -> "还有 " + span(Duration.between(now, entry.start))
    }
    return listOfNotNull(where, whenText).joinToString(" · ")
}

private fun span(duration: Duration): String {
    val minutes = maxOf(1, duration.toMinutes())
    return if (minutes < 60) "$minutes 分钟" else "${minutes / 60} 小时" + if (minutes % 60 >= 10) " ${minutes % 60} 分" else ""
}

@Composable
private fun SetupCard(steps: List<SetupStep>, onFix: (SetupStep) -> Unit) {
    val colors = UstcTheme.colors
    SurfaceCard(tone = CardTone.Notice) {
        Text("还差 ${steps.size} 步，蜗壳就能自己工作", style = UstcTheme.typography.titleMedium, color = colors.onHoneyContainer)
        steps.forEach { step ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = UstcDimens.touchTarget).clickable(role = Role.Button) { onFix(step) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(step.title, style = UstcTheme.typography.bodyLarge, color = colors.onHoneyContainer)
                    Text(step.detail, style = UstcTheme.typography.bodySmall, color = colors.onHoneyContainer.copy(alpha = 0.8f))
                }
                // An action, so brand green like every other one; honey stays reserved for "now".
                Text("去开启", style = UstcTheme.typography.labelLarge, color = colors.primary, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

@Composable
private fun ConfirmCard(state: HomeState, actions: HomeActions) {
    val colors = UstcTheme.colors
    SurfaceCard(tone = CardTone.Notice) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("待确认", style = UstcTheme.typography.titleMedium, color = colors.onHoneyContainer, modifier = Modifier.weight(1f))
            if (state.confirmCount > state.confirms.size) {
                Text("共 ${state.confirmCount} 项", style = UstcTheme.typography.bodySmall, color = colors.onHoneyContainer)
            }
        }
        state.confirms.forEach { item ->
            Column(Modifier.padding(top = 12.dp)) {
                Text(item.source, style = UstcTheme.typography.labelMedium, color = colors.onHoneyContainer.copy(alpha = 0.8f))
                Text(
                    "“${item.text}”", style = UstcTheme.typography.bodyLarge, color = colors.onHoneyContainer,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                )
                Text(item.note, style = UstcTheme.typography.bodySmall, color = colors.onHoneyContainer.copy(alpha = 0.8f), modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("设置时间", onClick = { actions.setTime(item.taskId) }, modifier = Modifier.weight(1f))
                    PillButton("不需要", onClick = { actions.dismiss(item.taskId) }, modifier = Modifier.weight(1f), primary = false)
                }
            }
        }
    }
}

@Composable
private fun TimelineSection(
    state: HomeState,
    now: LocalDateTime,
    onOpenDay: (LocalDate) -> Unit,
) {
    val colors = UstcTheme.colors
    SurfaceCard {
        CardHeader("时间线", action = "查看全天", onAction = { onOpenDay(state.today) })
        state.spans.forEach { span ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (span.kind == EntryKind.ANNOUNCEMENT) "公告" else "跨天", style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant, softWrap = false, modifier = Modifier.widthIn(min = TIME_COLUMN).padding(end = 8.dp))
                Text(
                    if (span.kind == EntryKind.ANNOUNCEMENT) span.title else span.title + " · 至 " + span.end.format(MONTH_DAY), style = UstcTheme.typography.bodyMedium, color = colors.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
            }
        }
        if (state.timeline.isEmpty()) {
            Text(
                if (state.loggedIn) "今天没有课程、活动和截止。" else "在「课程」登录校园账号后，这里会显示已同步的课程和第二课堂活动。",
                style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            )
        } else {
            GrowthTimeline(state, now)
        }
    }
}

/**
 * The page's signature: a time axis where the part of the day already lived is laid down as fine
 * growth lines, like the ridges on a snail shell, "now" is the shell's honey lip, and what is
 * still ahead is a clean line. Classes are as tall as they are long. When the page opens the lip
 * slides once from the top of the day to now (placed directly when animations are off).
 */
@Composable
private fun GrowthTimeline(state: HomeState, now: LocalDateTime) {
    val colors = UstcTheme.colors
    val entries = state.timeline
    // Row index -> top and bottom in px within the column; NOW_ROW is the gap row for "now".
    val bounds = remember(entries.map { it.key }) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val reduceMotion = rememberReduceMotion()
    // MainActivity rebuilds the page on every task change; the lip slides only on the day's first open.
    val play = remember { !reduceMotion && revealedOn != state.today }
    val reveal = remember { Animatable(if (play) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (play) {
            revealedOn = state.today
            reveal.animateTo(1f, tween(durationMillis = 900, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)))
        }
    }
    val ongoing = entries.indexOfFirst { it.status == EntryStatus.ONGOING }
    val gapNow = ongoing < 0
    val timeColumn = rememberTimeColumn()
    Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        val growth = colors.growth
        val line = colors.primary
        val honey = colors.honey
        Canvas(Modifier.matchParentSize()) {
            if (bounds.isEmpty()) return@Canvas
            val top = bounds.values.minOf { it.first }
            val bottom = bounds.values.maxOf { it.second }
            // Not laid out yet: draw nothing rather than a lip at the wrong time.
            val nowY = lipY(entries, ongoing, gapNow, bounds, now) ?: return@Canvas
            val lip = top + (nowY - top) * reveal.value
            val x = (timeColumn + AXIS_COLUMN / 2).toPx()
            val tick = 7.dp.toPx()
            val step = 4.dp.toPx()
            val hair = UstcDimens.hairline.toPx()
            var y = top
            while (y < lip) {
                drawLine(growth, Offset(x - tick, y), Offset(x + tick, y), strokeWidth = hair)
                y += step
            }
            if (bottom > lip) drawLine(line, Offset(x, lip), Offset(x, bottom), strokeWidth = 2.dp.toPx())
        }
        Column(Modifier.fillMaxWidth()) {
            entries.forEachIndexed { index, entry ->
                if (gapNow && index == state.nowIndex) NowRow(now, timeColumn, Modifier.track(bounds, NOW_ROW))
                TimelineRow(entry, now, state.gentleOverdue, timeColumn, modifier = Modifier.track(bounds, index))
            }
            if (gapNow && state.nowIndex == entries.size) NowRow(now, timeColumn, Modifier.track(bounds, NOW_ROW))
        }
        // The lip is drawn over the rows, so the node of a class in progress never hides it.
        Canvas(Modifier.matchParentSize()) {
            val top = bounds.values.minOfOrNull { it.first } ?: return@Canvas
            val nowY = lipY(entries, ongoing, gapNow, bounds, now) ?: return@Canvas
            val lip = top + (nowY - top) * reveal.value
            val x = (timeColumn + AXIS_COLUMN / 2).toPx()
            val lipWidth = 22.dp.toPx()
            val lipHeight = 5.dp.toPx()
            drawRoundRect(honey, Offset(x - lipWidth / 2, lip - lipHeight / 2), Size(lipWidth, lipHeight), CornerRadius(lipHeight / 2))
        }
    }
}

private const val NOW_ROW = -1

/** Where now falls: inside the class in progress by elapsed share, else in the gap row; null before layout. */
private fun lipY(entries: List<TimelineEntry>, ongoing: Int, gapNow: Boolean, bounds: Map<Int, Pair<Float, Float>>, now: LocalDateTime): Float? =
    if (!gapNow) {
        bounds[ongoing]?.let { (t, b) ->
            val e = entries[ongoing]
            val total = Duration.between(e.start, e.end).toMinutes().coerceAtLeast(1)
            val done = Duration.between(e.start, now).toMinutes().coerceIn(0, total)
            t + (b - t) * done / total
        }
    } else {
        bounds[NOW_ROW]?.let { (t, b) -> (t + b) / 2 }
    }

/** The day the lip last slid in, so a page rebuilt later that day shows it in place. */
private var revealedOn: LocalDate? = null

private fun Modifier.track(bounds: MutableMap<Int, Pair<Float, Float>>, key: Int) = onGloballyPositioned { c ->
    val top = c.positionInParent().y
    bounds[key] = top to top + c.size.height
}

/** Wide enough for "00:00" in the numeral style at the current font scale, never under [TIME_COLUMN]. */
@Composable
private fun rememberTimeColumn(): Dp {
    val measurer = rememberTextMeasurer()
    val style = UstcTheme.typography.numerals
    val density = LocalDensity.current
    return remember(style, density.fontScale) {
        with(density) { measurer.measure("00:00", style).size.width.toDp() + 12.dp }.coerceAtLeast(TIME_COLUMN)
    }
}

@Composable
private fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/** The gap row where the honey lip sits when nothing is in progress, labelled with the time. */
@Composable
private fun NowRow(now: LocalDateTime, timeColumn: Dp, modifier: Modifier = Modifier) {
    val colors = UstcTheme.colors
    Row(
        modifier.fillMaxWidth().height(32.dp).semantics { contentDescription = "现在 " + now.format(TIME) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            now.format(TIME), style = UstcTheme.typography.numerals, color = colors.honeyText, softWrap = false,
            textAlign = TextAlign.End, modifier = Modifier.width(timeColumn).padding(end = 8.dp),
        )
        Spacer(Modifier.width(AXIS_COLUMN))
        Text("现在", style = UstcTheme.typography.labelMedium, color = colors.honeyText, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun TimelineRow(entry: TimelineEntry, now: LocalDateTime, gentle: Boolean, timeColumn: Dp, modifier: Modifier = Modifier) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    val faded = entry.status == EntryStatus.PAST || entry.status == EntryStatus.DONE
    val minutes = Duration.between(entry.start, entry.end).toMinutes()
    // Taller text needs taller rows; the minimum grows with the font scale.
    val rowMin = ROW_MIN * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val height: Dp = if (minutes <= 0) rowMin else (minutes * DP_PER_MINUTE).dp.coerceIn(rowMin, maxOf(ROW_MAX, rowMin))
    val subtitle = when {
        entry.kind == EntryKind.DEADLINE && entry.tentativeTime -> entry.detail + " · 原文没写时刻"
        entry.kind == EntryKind.DEADLINE -> entry.detail + " · 截止"
        entry.kind == EntryKind.EXAM -> listOf("考试", entry.detail).filter { it.isNotBlank() }.joinToString(" · ")
        else -> entry.detail
    }
    Row(
        modifier.fillMaxWidth().height(height),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.width(timeColumn).padding(end = 8.dp, top = 6.dp), horizontalAlignment = Alignment.End) {
            Text(entry.start.format(TIME), style = type.numerals, color = if (faded) colors.onSurfaceVariant else colors.onSurface, softWrap = false)
            if (minutes > 0) Text(entry.end.format(TIME), style = type.labelSmall.copy(fontFeatureSettings = "tnum"), color = colors.onSurfaceVariant, softWrap = false)
        }
        Box(Modifier.width(AXIS_COLUMN).padding(top = 10.dp), contentAlignment = Alignment.TopCenter) { Node(entry, faded) }
        Column(Modifier.weight(1f).padding(start = 8.dp, top = 4.dp, end = 4.dp)) {
            Text(
                entry.title,
                style = if (entry.status == EntryStatus.ONGOING) type.titleMedium else type.bodyLarge,
                color = if (faded) colors.onSurfaceVariant else colors.onSurface,
                textDecoration = if (entry.status == EntryStatus.DONE) TextDecoration.LineThrough else null,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = type.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Trailing(entry, now, gentle)
    }
}

@Composable
private fun Trailing(entry: TimelineEntry, now: LocalDateTime, gentle: Boolean) {
    val colors = UstcTheme.colors
    val (text, color) = when (entry.status) {
        EntryStatus.ONGOING -> "进行中" to colors.primary
        EntryStatus.OVERDUE -> (if (gentle) "已过截止" else "已逾期") to colors.urgent
        EntryStatus.DONE -> (if (entry.kind == EntryKind.DEADLINE) "已完成" else "") to colors.onSurfaceVariant
        EntryStatus.UPCOMING -> if (entry.kind == EntryKind.DEADLINE) countdown(entry.end, now) to urgencyColor(colors, entry.urgency) else "" to colors.onSurfaceVariant
        EntryStatus.PAST -> "" to colors.onSurfaceVariant
    }
    if (text.isNotEmpty()) {
        Text(text, style = UstcTheme.typography.labelMedium, color = color, modifier = Modifier.padding(top = 6.dp, end = 4.dp))
    }
}

/** Classes are filled dots, activities rings, exams red dots, deadlines diamonds in their urgency color. */
@Composable
private fun Node(entry: TimelineEntry, faded: Boolean) {
    val colors = UstcTheme.colors
    val ink = if (faded) colors.outline else colors.primary
    Box(Modifier.clip(CircleShape).background(colors.background).padding(3.dp), contentAlignment = Alignment.Center) {
        when (entry.kind) {
            EntryKind.COURSE -> Box(Modifier.size(12.dp).clip(CircleShape).background(ink))
            EntryKind.EXAM -> Box(Modifier.size(12.dp).clip(CircleShape).background(if (faded) colors.outline else colors.urgent))
            EntryKind.ACTIVITY -> Box(Modifier.size(12.dp).border(2.dp, ink, CircleShape))
            EntryKind.ANNOUNCEMENT -> Box(Modifier.size(12.dp).border(2.dp, ink, RoundedCornerShape(3.dp)))
            EntryKind.DEADLINE -> Box(
                Modifier.size(12.dp).padding(1.dp).rotate(45f).clip(RoundedCornerShape(2.dp))
                    .background(if (faded) colors.outline else urgencyColor(colors, entry.urgency)),
            )
        }
    }
}

@Composable
private fun TodoSection(state: HomeState, actions: HomeActions) {
    val colors = UstcTheme.colors
    SurfaceCard {
        val pending = state.todos.count { !it.done }
        CardHeader(
            "待办",
            action = if (state.todoTotal > pending) "全部 ${state.todoTotal} 项" else null,
            onAction = { actions.openAllTasks() },
        )
        if (state.todos.isEmpty()) {
            Text(
                if (state.noTasks) "还没有待办。点右下角的加号记一项任务，或者先看看示例。" else "今天以外没有待完成的任务。",
                style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            )
            if (state.noTasks) PillButton("体验示例", onClick = { actions.demo() }, modifier = Modifier.padding(top = 10.dp), primary = false)
        } else {
            state.todos.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = UstcDimens.touchTarget), thickness = UstcDimens.hairline, color = colors.hairline)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = UstcDimens.rowMinHeight).clickable(role = Role.Button) { actions.openTask(item.taskId) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CheckCircle(
                        checked = item.done,
                        onToggle = { actions.toggleTask(item.taskId, !item.done) },
                        contentDescription = (if (item.done) "恢复任务：" else "完成任务：") + item.title,
                        ringColor = if (item.overdue) colors.urgent else urgencyColor(colors, item.urgency, colors.outline),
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
                        if (item.done) "今天完成" else dueLabel(item, state.today, state.gentleOverdue),
                        style = UstcTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (item.overdue) colors.urgent else colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TomorrowSection(state: HomeState, onOpenDay: (LocalDate) -> Unit) {
    val colors = UstcTheme.colors
    val tomorrow = state.today.plusDays(1)
    SurfaceCard {
        CardHeader("明天", action = "查看", onAction = { onOpenDay(tomorrow) })
        Text(state.tomorrowLine, style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
        if (state.tomorrowExpanded && state.tomorrow.isNotEmpty()) {
            Column(Modifier.padding(top = 6.dp)) {
                state.tomorrow.forEach { entry ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.start.format(TIME), style = UstcTheme.typography.numerals, color = colors.onSurfaceVariant, softWrap = false, modifier = Modifier.widthIn(min = TIME_COLUMN).padding(end = 8.dp))
                        Text(
                            if (entry.kind == EntryKind.DEADLINE) entry.title + " 截止" else entry.title,
                            style = UstcTheme.typography.bodyMedium, color = colors.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

private fun urgencyColor(colors: UstcColors, urgency: Urgency, normal: Color = colors.primary): Color = when (urgency) {
    Urgency.URGENT -> colors.urgent
    Urgency.WARNING -> colors.warning
    Urgency.NORMAL -> normal
    Urgency.CALM -> colors.onSurfaceVariant
}

private fun countdown(due: LocalDateTime, now: LocalDateTime): String = "还剩 " + span(Duration.between(now, due))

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
    override fun reviewHomework(review: HomeworkReview) {}
    override fun record() {}
    override fun openTask(taskId: String) {}
    override fun toggleTask(taskId: String, done: Boolean) {}
    override fun setTime(taskId: String) {}
    override fun dismiss(taskId: String) {}
    override fun openAllTasks() {}
    override fun demo() {}
}

@Preview(name = "Home · light", showBackground = true, heightDp = 1200)
@Composable
private fun HomePreview() {
    val (state, now) = previewState()
    UstcTheme(darkTheme = false) { HomeScreen(state, now, PreviewActions, onOpenDay = {}) }
}

@Preview(name = "Home · dark", showBackground = true, backgroundColor = 0xFF0F1512, heightDp = 1200)
@Composable
private fun HomeDarkPreview() {
    val (state, now) = previewState()
    UstcTheme(darkTheme = true) { HomeScreen(state, now, PreviewActions, onOpenDay = {}) }
}

@Preview(name = "Home · tablet", showBackground = true, widthDp = 1280, heightDp = 800)
@Composable
private fun HomeTabletPreview() {
    val (state, now) = previewState()
    UstcTheme(darkTheme = false) { HomeScreen(state, now, PreviewActions, onOpenDay = {}) }
}
