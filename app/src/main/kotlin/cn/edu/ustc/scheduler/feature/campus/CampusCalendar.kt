package cn.edu.ustc.scheduler.feature.campus

import android.content.Intent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.campus.DayLayout
import cn.edu.ustc.scheduler.campus.DayLoad
import cn.edu.ustc.scheduler.campus.EventKind
import cn.edu.ustc.scheduler.campus.Intensity
import cn.edu.ustc.scheduler.campus.SemesterInfo
import cn.edu.ustc.scheduler.campus.Urgency
import cn.edu.ustc.scheduler.ui.components.CompactButton
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.theme.UstcColors
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.util.Date
import java.util.Locale

/** Colors for a block's urgency; "over" blocks fade to gray so the eye goes to what is still ahead. */
fun UstcColors.forUrgency(urgency: Urgency): Color = when (urgency) {
    Urgency.URGENT -> urgent
    Urgency.WARNING -> warning
    Urgency.NORMAL -> primary
    Urgency.CALM -> onSurfaceVariant
}

fun UstcColors.forLoad(load: DayLoad): Color = when (load) {
    DayLoad.FREE -> Color.Transparent
    DayLoad.LIGHT -> primary
    DayLoad.BUSY -> warning
    DayLoad.INTENSE -> urgent
}

/** All blocks for one day: campus events from the snapshot plus dated tasks. */
fun eventsFor(date: LocalDate, campus: List<CampusEvent>, tasks: List<CampusEvent>): List<CampusEvent> =
    (campus + tasks).filter { DayLayout.occursOn(it, date) }.sortedBy { it.start }

/** Entry point for the Java home screen: the campus calendar card embedded in the 日程 tab. */
object CampusCalendarEmbed {
    @JvmStatic
    fun create(activity: ComponentActivity, tasks: List<Task>): View = ComposeView(activity).apply {
        CampusRepository.load(activity)
        CampusRepository.refresh(activity, force = false)
        setContent {
            UstcTheme {
                val state by CampusRepository.state.collectAsState()
                val campus = state.snapshot?.events.orEmpty()
                var month by remember { mutableStateOf(YearMonth.now(CAMPUS_ZONE)) }
                CampusCalendarCard(
                    month = month,
                    onMonthChange = { month = it },
                    state = state,
                    taskEvents = remember(campus) { CampusRepository.taskEvents(tasks, campus) },
                    onOpenDay = { date -> activity.startActivity(DayScheduleActivity.intent(activity, date)) },
                    onLogin = { activity.startActivity(Intent(activity, CasLoginActivity::class.java)) },
                    onRefresh = { CampusRepository.refresh(activity, force = true) },
                    onOpenAccount = { activity.startActivity(Intent(activity, CampusAccountActivity::class.java)) },
                )
            }
        }
    }
}

@Composable
fun CampusCalendarCard(
    month: YearMonth,
    onMonthChange: (YearMonth) -> Unit,
    state: CampusState,
    taskEvents: List<CampusEvent>,
    onOpenDay: (LocalDate) -> Unit,
    onLogin: () -> Unit,
    onRefresh: () -> Unit,
    onOpenAccount: () -> Unit,
    today: LocalDate = LocalDate.now(CAMPUS_ZONE),
    now: LocalDateTime = LocalDateTime.now(CAMPUS_ZONE),
) {
    val colors = UstcTheme.colors
    val semester = state.snapshot?.semester
    val campus = state.snapshot?.events.orEmpty()
    // No card: the calendar sits on the ground under its own heading.
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("校园日历", style = UstcTheme.typography.titleLarge, color = colors.onSurface)
                Text(subtitle(state, semester, today), style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (state.loggedIn) {
                CompactButton(if (state.syncing) "同步中…" else "同步", enabled = !state.syncing, onClick = onRefresh)
                Spacer(Modifier.width(8.dp))
                CompactButton("账号", onClick = onOpenAccount)
            }
        }
        if (!state.loggedIn || state.needLogin) {
            Spacer(Modifier.height(12.dp))
            PillButton(
                if (state.needLogin) "校园账号需要重新登录" else "登录统一身份认证",
                onClick = onLogin,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (state.error != null && !state.syncing) {
            Spacer(Modifier.height(8.dp))
            Text("上次同步失败：${state.error}", style = UstcTheme.typography.bodySmall, color = colors.urgent)
        }
        Spacer(Modifier.height(12.dp))
        MonthHeader(month, onPrevious = { onMonthChange(month.minusMonths(1)) }, onNext = { onMonthChange(month.plusMonths(1)) },
            onToday = { onMonthChange(YearMonth.from(today)) })
        Spacer(Modifier.height(8.dp))
        MonthGrid(month, today, semester, now, eventsOf = { date -> eventsFor(date, campus, taskEvents) }, onOpenDay = onOpenDay)
        Spacer(Modifier.height(10.dp))
        LoadLegend()
    }
}

private fun subtitle(state: CampusState, semester: SemesterInfo?, today: LocalDate): String {
    val week = semester?.weekOf(today)
    val synced = state.snapshot?.syncedAt?.let { "同步于 " + SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(it)) }
    return when {
        !state.loggedIn -> "登录后显示课表、教学周和第二课堂活动"
        semester == null -> synced ?: "正在准备第一次同步"
        else -> listOfNotNull(week?.let { "第${it}周" } ?: "不在教学周内", semester.name, synced).joinToString(" · ")
    }
}

@Composable
private fun MonthHeader(month: YearMonth, onPrevious: () -> Unit, onNext: () -> Unit, onToday: () -> Unit) {
    val colors = UstcTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${month.year}年${month.monthValue}月", style = UstcTheme.typography.titleMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
        CompactButton("今天", onClick = onToday)
        Spacer(Modifier.width(8.dp))
        CompactButton(null, onClick = onPrevious, icon = UstcIcons.ChevronLeft, description = "上个月")
        Spacer(Modifier.width(8.dp))
        CompactButton(null, onClick = onNext, icon = UstcIcons.ChevronRight, description = "下个月")
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    today: LocalDate,
    semester: SemesterInfo?,
    now: LocalDateTime,
    eventsOf: (LocalDate) -> List<CampusEvent>,
    onOpenDay: (LocalDate) -> Unit,
) {
    val colors = UstcTheme.colors
    val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val last = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    val weeks = ((java.time.temporal.ChronoUnit.DAYS.between(first, last) + 1) / 7).toInt()
    Column {
        Row {
            Text("周", style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.width(28.dp))
            listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                Text(it, style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        for (row in 0 until weeks) {
            val monday = first.plusWeeks(row.toLong())
            // Top-aligned: a cell whose count uses a Han character has a taller line, and centering
            // would push the other dates down. The week number is centered on the date circles.
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.width(28.dp).padding(top = 4.dp).height(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        semester?.weekOf(monday)?.toString() ?: "",
                        style = UstcTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                for (offset in 0..6) {
                    val date = monday.plusDays(offset.toLong())
                    DayCell(
                        date = date,
                        inMonth = YearMonth.from(date) == month,
                        isToday = date == today,
                        events = eventsOf(date),
                        now = now,
                        onClick = { onOpenDay(date) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    inMonth: Boolean,
    isToday: Boolean,
    events: List<CampusEvent>,
    now: LocalDateTime,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = UstcTheme.colors
    val load = Intensity.load(events, now)
    val deadlines = events.count { it.kind == EventKind.DEADLINE && !it.done }
    val label = "${date.monthValue}月${date.dayOfMonth}日" + (if (isToday) "，今天" else "") +
        "，${load.label}" + (if (events.isNotEmpty()) "，${events.size} 项安排" else "")
    Column(
        modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(if (isToday) colors.primary else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                date.dayOfMonth.toString(),
                style = UstcTheme.typography.bodyMedium,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    isToday -> colors.onPrimary
                    !inMonth -> colors.onSurfaceVariant
                    else -> colors.onSurface
                },
            )
        }
        Spacer(Modifier.height(3.dp))
        // Load bar: green light, orange busy, red intense; empty days show nothing.
        Box(
            Modifier
                .width(22.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                // Scale the existing alpha: copy(alpha = 1f) would turn Transparent (free days) into black.
                .background(colors.forLoad(load).let { it.copy(alpha = it.alpha * if (inMonth) 1f else 0.4f) }),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            when {
                events.isEmpty() -> " "
                deadlines > 0 -> "${events.size}·截$deadlines"
                else -> events.size.toString()
            },
            style = UstcTheme.typography.labelMedium,
            color = if (deadlines > 0) colors.urgent else colors.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.height(18.dp),
        )
    }
}

@Composable
fun LoadLegend() {
    val colors = UstcTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(DayLoad.LIGHT, DayLoad.BUSY, DayLoad.INTENSE).forEach { load ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 14.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(colors.forLoad(load)))
                Spacer(Modifier.width(4.dp))
                Text(load.label, style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
        Text("“截”为未完成的截止", style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}
