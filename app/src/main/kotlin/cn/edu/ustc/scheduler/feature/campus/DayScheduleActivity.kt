package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.DayLayout
import cn.edu.ustc.scheduler.campus.DaySegment
import cn.edu.ustc.scheduler.campus.DayLoad
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.Intensity
import cn.edu.ustc.scheduler.campus.SemesterInfo
import cn.edu.ustc.scheduler.campus.Urgency
import cn.edu.ustc.scheduler.campus.isSpan
import cn.edu.ustc.scheduler.ui.components.CompactButton
import cn.edu.ustc.scheduler.ui.components.PageHeader
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import kotlinx.coroutines.delay

/** One day as a 24-hour timeline: classes, second-classroom activities and task deadlines. */
class DayScheduleActivity : ComponentActivity() {
    private var tasks by mutableStateOf<List<Task>>(emptyList())

    override fun onResume() {
        super.onResume()
        tasks = loadTasks()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        val start = intent.getStringExtra(EXTRA_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: LocalDate.now(CAMPUS_ZONE)
        CampusRepository.load(this)
        setContent {
            UstcTheme {
                val state by CampusRepository.state.collectAsState()
                val now by produceState(LocalDateTime.now(CAMPUS_ZONE)) {
                    while (true) {
                        val time = LocalDateTime.now(CAMPUS_ZONE)
                        value = time
                        delay(60_000L - time.second * 1_000L - time.nano / 1_000_000L)
                    }
                }
                var day by rememberSaveable { mutableLongStateOf(start.toEpochDay()) }
                val date = LocalDate.ofEpochDay(day)
                val campus = state.snapshot?.events.orEmpty()
                val taskEvents = remember(campus, tasks) { CampusRepository.taskEvents(tasks, campus) }
                DayScheduleScreen(
                    date = date,
                    semester = state.snapshot?.semester,
                    events = eventsFor(date, campus, taskEvents),
                    now = now,
                    onBack = ::finish,
                    onShift = { days -> day += days.toLong() },
                    onToday = { day = LocalDate.now(CAMPUS_ZONE).toEpochDay() },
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
    val load = Intensity.load(events, now)
    val courses = events.count { it.kind == EventKind.COURSE || it.kind == EventKind.EXAM }
    val activities = events.count { it.kind == EventKind.SECOND_CLASS }
    val deadlines = events.count { it.kind == EventKind.DEADLINE }
    val notices = events.count { it.kind == EventKind.ANNOUNCEMENT }

    Column(Modifier.fillMaxSize().background(colors.background).navigationBarsPadding()) {
        // The moss bar carries only the date, so it never truncates at large font sizes.
        PageHeader(title = date.format(DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)), onBack = onBack)
        Column(Modifier.padding(horizontal = UstcDimens.pageGutter).padding(top = 12.dp)) {
            Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CompactButton(null, onClick = { onShift(-1) }, icon = UstcIcons.ChevronLeft, description = "前一天")
                CompactButton("今天", onClick = onToday)
                CompactButton(null, onClick = { onShift(1) }, icon = UstcIcons.ChevronRight, description = "后一天")
            }
            val week = semester?.weekOf(date)?.let { "第${it}周" }
            val counts = listOfNotNull(
                courses.takeIf { it > 0 }?.let { "$it 节课" },
                activities.takeIf { it > 0 }?.let { "$it 项第二课堂" },
                deadlines.takeIf { it > 0 }?.let { "$it 项截止" },
                notices.takeIf { it > 0 }?.let { "$it 条公告" },
            ).ifEmpty { listOf("没有安排") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (listOfNotNull(week) + counts).joinToString(" · "),
                    style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f),
                )
                Text(
                    load.label, style = UstcTheme.typography.bodySmall,
                    color = if (load == DayLoad.FREE) colors.onSurfaceVariant else colors.onPrimary,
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
                Text("跨天 / 全天", style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Column(Modifier.heightIn(max = 156.dp).verticalScroll(rememberScrollState())) {
                  spans.forEach { span ->
                    val color = colors.forUrgency(Intensity.of(span, now))
                    Text(
                        span.title + " · " + timeRange(span, date),
                        style = UstcTheme.typography.bodySmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).clip(RoundedCornerShape(6.dp))
                            .background(color.copy(alpha = if (colors.isDark) 0.28f else 0.14f))
                            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                  }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        Timeline(date, events, now, modifier = Modifier.weight(1f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UrgencyLegend() {
    val colors = UstcTheme.colors
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(Urgency.URGENT, Urgency.WARNING, Urgency.NORMAL, Urgency.CALM).forEach { urgency ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(colors.forUrgency(urgency)))
                Spacer(Modifier.width(4.dp))
                Text(urgency.label, style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Timeline(
    date: LocalDate,
    events: List<CampusEvent>,
    now: LocalDateTime,
    modifier: Modifier = Modifier,
) {
    val segments = remember(events, date) { DayLayout.timeline(events, date) }
    val minute = now.hour * 60 + now.minute
    val isToday = date == now.toLocalDate()
    // A deadline takes no clock time, so at that exact minute it precedes the following free interval.
    val current = if (!isToday) -1 else segments.indexOfFirst {
        minute in it.startMinute until it.endMinute || it is DaySegment.Scheduled && it.startMinute == minute
    }
    val state = rememberLazyListState()
    var focusedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(date, segments.isNotEmpty()) {
        if (segments.isNotEmpty() && focusedDay != date.toEpochDay()) {
            state.scrollToItem(current.coerceAtLeast(0))
            focusedDay = date.toEpochDay()
        }
    }
    val colors = UstcTheme.colors
    LazyColumn(
        state = state, modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = UstcDimens.pageGutter, vertical = 8.dp),
    ) {
        if (segments.isEmpty()) item {
            Text(
                if (events.isEmpty()) "这一天没有课程、活动或截止。" else "当天只有跨天或全天安排。",
                style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            if (isToday) NowRow(minute)
        }
        itemsIndexed(segments, key = { _, it -> if (it is DaySegment.Free) "free${it.startMinute}" else "at${it.startMinute}" }) { index, segment ->
            val here = index == current
            when (segment) {
                is DaySegment.Free -> {
                    if (segment.endMinute - segment.startMinute >= 60 || here) {
                        TimeRow(if (here) clock(minute) else null, if (here) colors.honey else null) {
                            Text(
                                (if (here) "现在 · " else "") + "${clock(segment.startMinute)}–${clock(segment.endMinute)}  空闲",
                                style = UstcTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = if (here) colors.honeyText else colors.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        }
                    } else {
                        Spacer(Modifier.height(6.dp))
                    }
                }
                is DaySegment.Scheduled -> {
                    val startsNow = here && minute == segment.startMinute
                    TimeRow(clock(segment.startMinute), if (startsNow) colors.honey else colors.growth) {
                        if (startsNow) Text("现在", style = UstcTheme.typography.labelMedium, color = colors.honeyText)
                        segment.events.forEachIndexed { i, event ->
                            if (i > 0) Spacer(Modifier.height(4.dp))
                            // Only a duration event can use more height. A deadline inside a class stays compact.
                            val minutes = if (i == segment.events.lastIndex) Duration.between(event.start, event.end)
                                .toMinutes().coerceIn(0L, (segment.endMinute - segment.startMinute).toLong()) else 0L
                            EventBlock(event, date, now, (minutes * 0.8f).coerceAtMost(150f).dp)
                        }
                    }
                    if (here && !startsNow) NowRow(minute)
                }
            }
        }
    }
}

@Composable
private fun TimeRow(label: String?, marker: Color?, content: @Composable ColumnScope.() -> Unit) {
    val colors = UstcTheme.colors
    val gutter = GUTTER * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(Modifier.fillMaxWidth().drawBehind {
        val rail = (gutter + 3.dp).toPx()
        val x = if (layoutDirection == LayoutDirection.Ltr) rail else size.width - rail
        drawLine(colors.hairline, Offset(x, 0f), Offset(x, size.height), UstcDimens.hairline.toPx())
    }.padding(vertical = 4.dp)) {
        Box(Modifier.width(gutter).padding(top = 4.dp)) {
            if (label != null) Text(label, style = UstcTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = if (marker == colors.honey) colors.honeyText else colors.onSurfaceVariant)
        }
        Box(Modifier.width(14.dp).padding(top = 10.dp)) {
            if (marker != null) Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(marker))
            else Box(Modifier.padding(top = 2.dp).size(width = 6.dp, height = UstcDimens.hairline).background(colors.hairline))
        }
        Column(Modifier.weight(1f), content = content)
    }
}

@Composable
private fun NowRow(minute: Int) {
    val colors = UstcTheme.colors
    TimeRow(clock(minute), colors.honey) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("现在", style = UstcTheme.typography.labelMedium, color = colors.honeyText,
                modifier = Modifier.padding(end = 8.dp))
            Box(Modifier.weight(1f).height(UstcDimens.hairline).background(colors.honey))
        }
    }
}

@Composable
private fun EventBlock(event: CampusEvent, date: LocalDate, now: LocalDateTime, minimum: Dp) {
    val colors = UstcTheme.colors
    val urgency = Intensity.of(event, now)
    val range = timeRange(event, date)
    val kind = kindLabel(event.kind)
    Column(
        Modifier.fillMaxWidth().heightIn(min = minimum).clip(RoundedCornerShape(8.dp))
            .background(colors.forUrgency(urgency).copy(alpha = if (colors.isDark) 0.32f else 0.18f).compositeOver(colors.background))
            .semantics(mergeDescendants = true) {
                contentDescription = listOf(kind, event.title, range, event.location, event.detail, urgency.label)
                    .filter(String::isNotBlank).joinToString("，")
            }.padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(event.title, style = UstcTheme.typography.bodySmall.copy(
            textDecoration = if (event.done) TextDecoration.LineThrough else TextDecoration.None,
        ), color = colors.onSurface)
        Text(listOf(if (event.kind == EventKind.DEADLINE) "" else kind, range, event.location)
            .filter(String::isNotBlank).joinToString(" · "),
            style = UstcTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = colors.onSurfaceVariant)
    }
}

private fun clock(minute: Int) = "%02d:%02d".format(Locale.ROOT, minute / 60, minute % 60)

private fun kindLabel(kind: EventKind): String = when (kind) {
    EventKind.COURSE -> "课程"
    EventKind.EXAM -> "考试"
    EventKind.SECOND_CLASS -> "第二课堂"
    EventKind.DEADLINE -> "截止"
    EventKind.ANNOUNCEMENT -> "BB 公告"
}

private fun timeRange(event: CampusEvent, date: LocalDate): String = when {
    event.kind == EventKind.ANNOUNCEMENT -> if (event.bbNotice?.notice?.dateOnly == true) "当日发布" else event.start.format(TIME) + " 发布"
    event.kind == EventKind.DEADLINE -> "截止 " + event.end.format(TIME)
    event.start.toLocalDate() != date || event.end.toLocalDate() != date ->
        event.start.format(DateTimeFormatter.ofPattern("M/d HH:mm")) + "–" + event.end.format(DateTimeFormatter.ofPattern("M/d HH:mm"))
    else -> event.start.format(TIME) + "–" + event.end.format(TIME)
}
