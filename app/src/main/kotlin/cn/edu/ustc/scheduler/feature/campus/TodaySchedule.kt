package cn.edu.ustc.scheduler.feature.campus

import android.content.Intent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.DayLoad
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.Intensity
import cn.edu.ustc.scheduler.campus.isSpan
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Entry point for the Java home page: today's classes, activities and deadlines. */
object TodayScheduleEmbed {
    @JvmStatic
    fun create(activity: ComponentActivity, tasks: List<Task>): View = ComposeView(activity).apply {
        CampusRepository.load(activity)
        CampusRepository.refresh(activity, force = false)
        val taskEvents = CampusRepository.taskEvents(tasks)
        setContent {
            UstcTheme {
                val state by CampusRepository.state.collectAsState()
                TodayScheduleCard(
                    state = state,
                    taskEvents = taskEvents,
                    onOpenDay = { date -> activity.startActivity(DayScheduleActivity.intent(activity, date)) },
                    onLogin = { activity.startActivity(Intent(activity, CasLoginActivity::class.java)) },
                )
            }
        }
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private const val MAX_ROWS = 8

@Composable
fun TodayScheduleCard(
    state: CampusState,
    taskEvents: List<CampusEvent>,
    onOpenDay: (LocalDate) -> Unit,
    onLogin: () -> Unit,
    now: LocalDateTime = LocalDateTime.now(CAMPUS_ZONE),
) {
    val colors = UstcTheme.colors
    val today = now.toLocalDate()
    val campus = state.snapshot?.events.orEmpty()
    val events = eventsFor(today, campus, taskEvents)
    val spans = events.filter { it.isSpan() }
    val timed = events.filterNot { it.isSpan() }
    val load = Intensity.load(events, now)
    val courses = events.count { it.kind == EventKind.COURSE || it.kind == EventKind.EXAM }
    val activities = events.count { it.kind == EventKind.SECOND_CLASS }
    val deadlines = events.count { it.kind == EventKind.DEADLINE && !it.done }
    val week = state.snapshot?.semester?.weekOf(today)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(UstcDimens.cardCorner))
            .background(colors.surface)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("今日安排", style = UstcTheme.typography.title2, color = colors.label)
                Text(
                    (listOfNotNull(week?.let { "第${it}周" }) + listOfNotNull(
                        courses.takeIf { it > 0 }?.let { "$it 节课" },
                        activities.takeIf { it > 0 }?.let { "$it 项第二课堂" },
                        deadlines.takeIf { it > 0 }?.let { "$it 项截止" },
                    ).ifEmpty { listOf("没有安排") }).joinToString(" · "),
                    style = UstcTheme.typography.footnote, color = colors.secondaryLabel,
                )
            }
            if (load != DayLoad.FREE) {
                Text(
                    load.label, style = UstcTheme.typography.footnote, color = colors.onAccent,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(colors.forLoad(load)).padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        if (events.isEmpty()) {
            val next = campus.filter { it.start.isAfter(now) && !it.isSpan() }.minByOrNull { it.start }
            Text(
                when {
                    !state.loggedIn && taskEvents.none { it.start.toLocalDate() == today } -> "登录统一身份认证后，这里会显示今天的课程、第二课堂活动和 BB 作业截止。"
                    next != null -> "今天没有课程、活动和截止。下一项：" + next.start.format(DateTimeFormatter.ofPattern("M月d日 EEE HH:mm", Locale.CHINA)) + " " + next.title
                    else -> "今天没有课程、活动和截止。"
                },
                style = UstcTheme.typography.subheadline, color = colors.secondaryLabel,
            )
            if (!state.loggedIn) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "登录统一身份认证 ›", style = UstcTheme.typography.subheadline, color = colors.accent,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onLogin).padding(vertical = 6.dp),
                )
            }
        } else {
            spans.forEach { EventRow(it, now, spanLabel = "跨天") }
            timed.take(MAX_ROWS).forEach { EventRow(it, now) }
            if (timed.size > MAX_ROWS) {
                Text("还有 ${timed.size - MAX_ROWS} 项", style = UstcTheme.typography.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 4.dp))
            }
        }

        // From 18:00 on, a one-line look at tomorrow.
        if (now.hour >= 18) {
            val tomorrow = eventsFor(today.plusDays(1), campus, taskEvents).filterNot { it.isSpan() }
            val first = tomorrow.minByOrNull { it.start }
            Spacer(Modifier.height(8.dp))
            Text(
                if (first == null) "明天没有课程和截止。" else "明天 ${tomorrow.size} 项，最早 ${first.start.format(TIME)} ${first.title}",
                style = UstcTheme.typography.footnote, color = colors.secondaryLabel,
                modifier = Modifier.clickable(role = Role.Button) { onOpenDay(today.plusDays(1)) }.padding(vertical = 4.dp),
            )
        }
        Text(
            "查看今天的完整时间轴 ›", style = UstcTheme.typography.subheadline, color = colors.accent,
            modifier = Modifier.clickable(role = Role.Button) { onOpenDay(today) }.padding(top = 8.dp, bottom = 2.dp),
        )
    }
}

@Composable
private fun EventRow(event: CampusEvent, now: LocalDateTime, spanLabel: String? = null) {
    val colors = UstcTheme.colors
    val urgency = Intensity.of(event, now)
    val ongoing = event.kind != EventKind.DEADLINE && !event.start.isAfter(now) && event.end.isAfter(now)
    val over = urgency == cn.edu.ustc.scheduler.campus.Urgency.CALM
    val time = when {
        spanLabel != null -> spanLabel
        event.kind == EventKind.DEADLINE -> "截止\n" + event.end.format(TIME)
        else -> event.start.format(TIME) + "\n" + event.end.format(TIME)
    }
    val kind = when (event.kind) {
        EventKind.COURSE -> "课程"
        EventKind.EXAM -> "考试"
        EventKind.SECOND_CLASS -> "第二课堂"
        EventKind.DEADLINE -> "截止"
    }
    // A deadline's detail already reads "截止 · BB · 课程名" or "截止 · QQ · 群名".
    val subtitle = if (event.kind == EventKind.DEADLINE) event.detail.ifBlank { kind } else listOf(kind, event.location).filter { it.isNotBlank() }.joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (ongoing) colors.accent.copy(alpha = 0.10f) else colors.surface)
            .semantics { contentDescription = "$kind：${event.title}，${time.replace('\n', ' ')}" + (if (ongoing) "，进行中" else "") },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            time, style = UstcTheme.typography.caption, color = if (over) colors.tertiaryLabel else colors.secondaryLabel,
            modifier = Modifier.width(52.dp).padding(start = 4.dp),
        )
        Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(colors.forUrgency(urgency)))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                event.title, style = UstcTheme.typography.subheadline,
                fontWeight = if (ongoing) FontWeight.SemiBold else FontWeight.Normal,
                color = if (over) colors.tertiaryLabel else colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = UstcTheme.typography.caption, color = colors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (ongoing) {
            Text("进行中", style = UstcTheme.typography.caption, color = colors.accent, modifier = Modifier.padding(end = 8.dp))
        } else if (event.done) {
            Text("已完成", style = UstcTheme.typography.caption, color = colors.tertiaryLabel, modifier = Modifier.padding(end = 8.dp))
        }
    }
}
