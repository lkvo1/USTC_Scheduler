package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.DayLayout
import cn.edu.ustc.scheduler.campus.DayLoad
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.Intensity
import cn.edu.ustc.scheduler.campus.SemesterInfo
import cn.edu.ustc.scheduler.campus.Urgency
import cn.edu.ustc.scheduler.campus.isSpan
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One day as a 24-hour timeline: classes, second-classroom activities and task deadlines. */
class DayScheduleActivity : ComponentActivity() {
    private var tasks: List<Task> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val start = intent.getStringExtra(EXTRA_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: LocalDate.now(CAMPUS_ZONE)
        CampusRepository.load(this)
        tasks = loadTasks()
        setContent {
            UstcTheme {
                val state by CampusRepository.state.collectAsState()
                var date by remember { mutableStateOf(start) }
                val campus = state.snapshot?.events.orEmpty()
                val taskEvents = remember(campus) { CampusRepository.taskEvents(tasks, campus) }
                DayScheduleScreen(
                    date = date,
                    semester = state.snapshot?.semester,
                    events = eventsFor(date, campus, taskEvents),
                    now = LocalDateTime.now(CAMPUS_ZONE),
                    onBack = ::finish,
                    onShift = { days -> date = date.plusDays(days.toLong()) },
                    onToday = { date = LocalDate.now(CAMPUS_ZONE) },
                )
            }
        }
    }

    private fun loadTasks(): List<Task> {
        val store = TaskStore(this)
        return try {
            store.all()
        } finally {
            store.close()
        }
    }

    companion object {
        const val EXTRA_DATE = "date"

        fun intent(context: Context, date: LocalDate): Intent =
            Intent(context, DayScheduleActivity::class.java).putExtra(EXTRA_DATE, date.toString())
    }
}

private val HOUR_HEIGHT = 64.dp
private val GUTTER = 52.dp
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun DayScheduleScreen(
    date: LocalDate,
    semester: SemesterInfo?,
    events: List<CampusEvent>,
    now: LocalDateTime,
    onBack: () -> Unit,
    onShift: (Int) -> Unit,
    onToday: () -> Unit,
) {
    val colors = UstcTheme.colors
    var detail by remember { mutableStateOf<CampusEvent?>(null) }
    val load = Intensity.load(events, now)
    val courses = events.count { it.kind == EventKind.COURSE || it.kind == EventKind.EXAM }
    val activities = events.count { it.kind == EventKind.SECOND_CLASS }
    val deadlines = events.count { it.kind == EventKind.DEADLINE }

    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp)) {
            Text(
                "‹ 日历", style = UstcTheme.typography.body, color = colors.accent,
                modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(UstcDimens.buttonCorner))
                    .clickable(role = Role.Button, onClick = onBack).padding(8.dp),
            )
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                PillButton("‹", description = "前一天", onClick = { onShift(-1) })
                Spacer(Modifier.width(6.dp))
                PillButton("今天", onClick = onToday)
                Spacer(Modifier.width(6.dp))
                PillButton("›", description = "后一天", onClick = { onShift(1) })
            }
        }
        Column(Modifier.padding(horizontal = UstcDimens.pageGutter)) {
            Text(
                date.format(DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA)),
                style = UstcTheme.typography.largeTitle, color = colors.label,
            )
            val week = semester?.weekOf(date)?.let { "第${it}周" }
            val counts = listOfNotNull(
                courses.takeIf { it > 0 }?.let { "$it 节课" },
                activities.takeIf { it > 0 }?.let { "$it 项第二课堂" },
                deadlines.takeIf { it > 0 }?.let { "$it 项截止" },
            ).ifEmpty { listOf("没有安排") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (listOfNotNull(week) + counts).joinToString(" · "),
                    style = UstcTheme.typography.subheadline, color = colors.secondaryLabel, modifier = Modifier.weight(1f),
                )
                Text(
                    load.label, style = UstcTheme.typography.footnote,
                    color = if (load == DayLoad.FREE) colors.secondaryLabel else colors.onAccent,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (load == DayLoad.FREE) colors.surface else colors.forLoad(load))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            UrgencyLegend()
            Spacer(Modifier.height(8.dp))
            val spans = events.filter { it.isSpan() }
            if (spans.isNotEmpty()) {
                Text("跨天 / 全天", style = UstcTheme.typography.footnote, color = colors.secondaryLabel)
                Spacer(Modifier.height(4.dp))
                spans.forEach { span ->
                    val color = colors.forUrgency(Intensity.of(span, now))
                    Text(
                        span.title + " · " + timeRange(span, date),
                        style = UstcTheme.typography.footnote, color = colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).clip(RoundedCornerShape(6.dp))
                            .background(color.copy(alpha = if (colors.isDark) 0.28f else 0.14f))
                            .clickable(role = Role.Button) { detail = span }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        Timeline(date, events, now, onSelect = { detail = it }, modifier = Modifier.weight(1f))
    }

    detail?.let { event ->
        AlertDialog(
            onDismissRequest = { detail = null },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("知道了") } },
            title = { Text(event.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(timeRange(event, date))
                    if (event.location.isNotBlank()) Text("地点：" + event.location)
                    if (event.detail.isNotBlank()) Text(event.detail)
                    Text("紧张程度：" + Intensity.of(event, now).label + if (event.done) "（已完成）" else "")
                }
            },
        )
    }
}

@Composable
private fun UrgencyLegend() {
    val colors = UstcTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(Urgency.URGENT, Urgency.WARNING, Urgency.NORMAL, Urgency.CALM).forEach { urgency ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(colors.forUrgency(urgency)))
                Spacer(Modifier.width(4.dp))
                Text(urgency.label, style = UstcTheme.typography.caption, color = colors.secondaryLabel)
            }
        }
    }
}

@Composable
private fun Timeline(
    date: LocalDate,
    events: List<CampusEvent>,
    now: LocalDateTime,
    onSelect: (CampusEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = UstcTheme.colors
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val placed = remember(events, date) { DayLayout.place(events, date) }
    val isToday = date == now.toLocalDate()
    val nowMinute = now.hour * 60 + now.minute
    // Open at the first block (or the current time today), with an hour of context above it.
    val focusMinute = (if (isToday) nowMinute else placed.minOfOrNull { it.startMinute } ?: 8 * 60) - 60
    // Keyed on maxValue too: the first pass runs before the timeline is measured and would be clamped to 0.
    LaunchedEffect(date, scroll.maxValue > 0) {
        scroll.scrollTo(with(density) { (HOUR_HEIGHT * (focusMinute.coerceAtLeast(0) / 60f)).roundToPx() })
    }
    BoxWithConstraints(modifier.fillMaxWidth().verticalScroll(scroll).padding(end = UstcDimens.pageGutter)) {
        val laneWidth = maxWidth - GUTTER
        Box(Modifier.fillMaxWidth().height(HOUR_HEIGHT * 24 + 12.dp)) {
            for (hour in 0..24) {
                val y = HOUR_HEIGHT * hour + 6.dp
                Text(
                    "%02d:00".format(hour), style = UstcTheme.typography.caption, color = colors.tertiaryLabel,
                    modifier = Modifier.offset(x = 8.dp, y = y - 8.dp),
                )
                Box(Modifier.offset(x = GUTTER, y = y).width(laneWidth).height(0.5.dp).background(colors.separator))
            }
            if (placed.isEmpty()) {
                Text(
                    if (events.isEmpty()) "这一天没有课程、活动或截止。" else "这一天没有按时段排的安排。", style = UstcTheme.typography.subheadline, color = colors.secondaryLabel,
                    modifier = Modifier.offset(x = GUTTER + 12.dp, y = HOUR_HEIGHT * (focusMinute.coerceAtLeast(0) / 60f + 1) + 12.dp),
                )
            }
            for (item in placed) {
                val urgency = Intensity.of(item.event, now)
                val color = colors.forUrgency(urgency)
                val width = laneWidth / item.columns
                val top = HOUR_HEIGHT * (item.startMinute / 60f) + 6.dp
                val height = (HOUR_HEIGHT * ((item.endMinute - item.startMinute) / 60f) - 2.dp).coerceAtLeast(24.dp)
                Row(
                    Modifier
                        .offset(x = GUTTER + width * item.column + 2.dp, y = top + 1.dp)
                        .width(width - 4.dp)
                        .height(height)
                        .clip(RoundedCornerShape(8.dp))
                        .background(color.copy(alpha = if (colors.isDark) 0.28f else 0.14f))
                        .clickable(role = Role.Button) { onSelect(item.event) }
                        .semantics { contentDescription = "${kindLabel(item.event.kind)}：${item.event.title}，${timeRange(item.event, date)}，${urgency.label}" },
                ) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(color))
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text(
                            item.event.title,
                            style = UstcTheme.typography.footnote.copy(
                                textDecoration = if (item.event.done) TextDecoration.LineThrough else TextDecoration.None,
                            ),
                            color = colors.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOf(kindLabel(item.event.kind), timeRange(item.event, date), item.event.location)
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            style = UstcTheme.typography.caption, color = colors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (isToday) {
                val y = HOUR_HEIGHT * (nowMinute / 60f) + 6.dp
                Box(Modifier.offset(x = GUTTER - 4.dp, y = y - 4.dp).size(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.urgent))
                Box(Modifier.offset(x = GUTTER, y = y).width(laneWidth).height(1.5.dp).background(colors.urgent))
            }
        }
    }
}

private fun kindLabel(kind: EventKind): String = when (kind) {
    EventKind.COURSE -> "课程"
    EventKind.EXAM -> "考试"
    EventKind.SECOND_CLASS -> "第二课堂"
    EventKind.DEADLINE -> "截止"
}

private fun timeRange(event: CampusEvent, date: LocalDate): String = when {
    event.kind == EventKind.DEADLINE -> "截止 " + event.end.format(TIME)
    event.start.toLocalDate() != date || event.end.toLocalDate() != date ->
        event.start.format(DateTimeFormatter.ofPattern("M/d HH:mm")) + "–" + event.end.format(DateTimeFormatter.ofPattern("M/d HH:mm"))
    else -> event.start.format(TIME) + "–" + event.end.format(TIME)
}
