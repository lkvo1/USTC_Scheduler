package cn.edu.ustc.scheduler.feature.wellbeing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.ui.components.CardHeader
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.components.NavigationRow
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.components.CardTone
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val WEEKDAY_SHORT = "一二三四五六日"
private val CREATED = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)

// ---- 首页的本周卡片 ----

@Composable
fun WeekLoadCard(week: WeekLoad) {
    val colors = UstcTheme.colors
    val max = maxOf(1, week.days.maxOf { it.score })
    SurfaceCard {
        CardHeader("本周")
        Row(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = week.days.joinToString("，") { d -> LoadModel.weekday(d.date) + " " + d.parts().ifEmpty { "空" } }
                },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            week.days.forEach { d ->
                val today = d.date == week.today
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height((40f * d.score / max).dp.coerceAtLeast(3.dp))
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (today) colors.primary else colors.primary.copy(alpha = 0.35f)),
                    )
                    Text(
                        WEEKDAY_SHORT[d.date.dayOfWeek.value - 1].toString(), style = UstcTheme.typography.labelMedium,
                        color = if (today) colors.onSurface else colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        Text(week.line, style = UstcTheme.typography.bodyMedium, color = colors.onSurface, modifier = Modifier.padding(top = 8.dp))
        if (week.suggestion != null) {
            Text(week.suggestion, style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

// ---- 先做一小步 ----

data class FirstStepForm(
    val loaded: Boolean = false,
    val taskTitle: String = "",
    val taskText: String = "",
    val action: String = "",
    val slots: List<StepSlot> = emptyList(),
    val start: LocalDateTime? = null,
    val startLabel: String? = null,
    val place: String = "",
    val aiAvailable: Boolean = false,
    val aiBusy: Boolean = false,
    val aiSteps: List<AiStep> = emptyList(),
    val aiError: String? = null,
    val saving: Boolean = false,
    val error: String? = null,
    /** Set once saved: what the done card says. */
    val saved: String? = null,
)

@Composable
fun FirstStepScreen(
    form: FirstStepForm,
    onChange: (FirstStepForm) -> Unit,
    onPickTime: () -> Unit,
    onAskAi: () -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    onHelp: () -> Unit,
) {
    val colors = UstcTheme.colors
    SubpageScaffold(title = WellbeingCopy.FIRST_STEP_TITLE, onBack = onBack) {
        if (!form.loaded) {
            item(key = "loading") { Paragraph("正在读取…", secondary = true) }
            return@SubpageScaffold
        }
        item(key = "task") { Paragraph("“" + form.taskTitle + "”") }
        val saved = form.saved
        if (saved != null) {
            item(key = "saved") {
                SurfaceCard(cardPadding) {
                    Text(saved, style = UstcTheme.typography.titleMedium, color = colors.onSurface)
                    Text(WellbeingCopy.FIRST_STEP_NOTE, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }
            item(key = "done") {
                PillButton("完成", onClick = onBack, modifier = Modifier.fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp))
            }
            return@SubpageScaffold
        }
        item(key = "action") {
            Column {
                SectionLabel(WellbeingCopy.FIRST_STEP_ACTION)
                Chips(FirstStep.templates, setOf(form.action)) { onChange(form.copy(action = it)) }
                OutlinedTextField(
                    value = form.action,
                    onValueChange = { onChange(form.copy(action = it.take(FirstStep.MAX_ACTION))) },
                    label = { Text("也可以自己写") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp),
                )
            }
        }
        if (form.aiAvailable) {
            item(key = "ai") {
                Column(Modifier.padding(horizontal = UstcDimens.pageGutter)) {
                    PillButton(if (form.aiBusy) "正在拆…" else "让 AI 拆一下", onClick = onAskAi, primary = false, enabled = !form.aiBusy)
                    form.aiSteps.forEach { step ->
                        Text(
                            step.text + (step.minutes?.let { "（$it 分钟）" } ?: ""),
                            style = UstcTheme.typography.bodyMedium, color = colors.primary,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                                .clickable(role = Role.Button) { onChange(form.copy(action = step.text.take(FirstStep.MAX_ACTION))) }
                                .padding(vertical = 8.dp),
                        )
                    }
                    if (form.aiSteps.isNotEmpty()) Text(AiText.LABEL, style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    if (form.aiError != null) Text(form.aiError, style = UstcTheme.typography.labelMedium, color = colors.warning, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        item(key = "when") {
            Column {
                SectionLabel(WellbeingCopy.FIRST_STEP_WHEN)
                val pick = "选时间…"
                Chips(form.slots.map { it.label } + pick, setOfNotNull(form.startLabel)) { label ->
                    val slot = form.slots.firstOrNull { it.label == label }
                    if (slot == null) onPickTime() else onChange(form.copy(start = slot.start, startLabel = slot.label))
                }
                if (form.startLabel != null && form.slots.none { it.label == form.startLabel }) {
                    Text(form.startLabel, style = UstcTheme.typography.bodySmall, color = colors.primary, modifier = Modifier.padding(start = UstcDimens.pageGutter, top = 8.dp))
                }
            }
        }
        item(key = "where") {
            Column {
                SectionLabel(WellbeingCopy.FIRST_STEP_WHERE)
                Chips(FirstStep.places, setOf(form.place)) { onChange(form.copy(place = if (form.place == it) "" else it)) }
                OutlinedTextField(
                    value = form.place,
                    onValueChange = { onChange(form.copy(place = it.take(20))) },
                    label = { Text("可以不填") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp),
                )
            }
        }
        item(key = "save") {
            Column(Modifier.padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp)) {
                PillButton(if (form.saving) "正在保存…" else "就这么定", onClick = onSave, enabled = !form.saving, modifier = Modifier.fillMaxWidth())
                if (form.error != null) Text(form.error, style = UstcTheme.typography.bodySmall, color = colors.warning, modifier = Modifier.padding(top = 6.dp))
                Text(WellbeingCopy.FIRST_STEP_NOTE, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        }
        item(key = "help") { HelpLink(onHelp) }
    }
}

// ---- 担心清单 ----

data class WorryUi(
    val worries: List<Worry>? = null,
    val draft: String = "",
    /** The worry whose "能做点什么" field is open. */
    val acting: String? = null,
    val actionText: String = "",
    val choices: List<RescheduleChoice> = emptyList(),
    val aiAvailable: Boolean = false,
    val aiBusy: String? = null,
    val aiAnswers: Map<String, String> = emptyMap(),
    val aiError: String? = null,
    /** The last thing written had a distress signal: show people to talk to first. */
    val crisis: Boolean = false,
    val review: ReviewTime = WorryModel.defaultReview,
    val reminder: Boolean = false,
)

interface WorryActions {
    fun draft(text: String)
    fun add()
    fun act(id: String)
    fun actionText(text: String)
    /** [dueAt] 0 saves the action as a task without a date. */
    fun saveAction(dueAt: Long)
    fun park(id: String)
    fun drop(id: String)
    fun delete(id: String)
    fun askAi(id: String)
    fun reminder(on: Boolean)
    fun pickReview()
    fun crisisCall()
    fun crisisHelp()
    fun back()
    fun help()
}

@Composable
fun WorriesScreen(ui: WorryUi, actions: WorryActions) {
    val colors = UstcTheme.colors
    SubpageScaffold(title = WellbeingCopy.WORRY_TITLE, onBack = actions::back) {
        item(key = "intro") { Paragraph(WellbeingCopy.WORRY_INTRO, secondary = true) }
        if (ui.crisis) {
            item(key = "crisis") {
                SurfaceCard(cardPadding, tone = CardTone.Notice) {
                    Text(WellbeingCopy.HELP_CRISIS, style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("打 12356", onClick = actions::crisisCall, modifier = Modifier.weight(1f))
                        PillButton("还能找谁", onClick = actions::crisisHelp, modifier = Modifier.weight(1f), primary = false)
                    }
                }
            }
        }
        if (ui.aiError != null) item(key = "ai-error") { Paragraph(ui.aiError, secondary = true) }
        item(key = "input") {
            Column(Modifier.padding(horizontal = UstcDimens.pageGutter, vertical = 4.dp)) {
                OutlinedTextField(
                    value = ui.draft,
                    onValueChange = { actions.draft(it.take(WorryModel.TEXT_LIMIT)) },
                    label = { Text("在担心什么？") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                PillButton("记下来", onClick = actions::add, enabled = ui.draft.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        val worries = ui.worries
        when {
            worries == null -> item(key = "loading") { Paragraph("正在读取…", secondary = true) }
            else -> {
                val pending = WorryModel.pending(worries)
                val dropped = WorryModel.dropped(worries)
                item(key = "list") {
                    GroupedSection(
                        header = "清单（${pending.size}）",
                        footer = if (dropped > 0) WellbeingCopy.worryDropped(dropped) else null,
                        rows = if (pending.isEmpty()) {
                            listOf<@Composable () -> Unit>({ Paragraph(WellbeingCopy.WORRY_EMPTY, secondary = true, vertical = 12.dp) })
                        } else {
                            pending.map { w -> @Composable { WorryRow(w, ui, actions) } }
                        },
                    )
                }
            }
        }
        item(key = "time") {
            GroupedSection(
                header = "担心时间",
                footer = WellbeingCopy.WORRY_PRIVACY,
                rows = listOf(
                    {
                        ToggleRow(
                            "每周提醒我过一遍", checked = ui.reminder, onCheckedChange = actions::reminder,
                            subtitle = "清单是空的那一周不提醒",
                        )
                    },
                    { NavigationRow("时间", onClick = actions::pickReview, value = ui.review.label) },
                ),
            )
        }
        item(key = "help") { HelpLink(actions::help) }
    }
}

@Composable
private fun WorryRow(worry: Worry, ui: WorryUi, actions: WorryActions) {
    val colors = UstcTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(worry.text, style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
        Text(
            Instant.ofEpochMilli(worry.createdAt).atZone(CAMPUS_ZONE).toLocalDate().format(CREATED) +
                (if (worry.state == WorryState.PARKED) " · 下周再看" else ""),
            style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant,
        )
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SmallAction("能做点什么") { actions.act(worry.id) }
            SmallAction("暂时做不了") { actions.park(worry.id) }
            SmallAction("不担心了") { actions.drop(worry.id) }
        }
        if (ui.aiAvailable) {
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                SmallAction(if (ui.aiBusy == worry.id) "正在理…" else "帮我理一理") { if (ui.aiBusy == null) actions.askAi(worry.id) }
                SmallAction("删除", secondary = true) { actions.delete(worry.id) }
            }
        } else {
            Row(Modifier.padding(top = 2.dp)) { SmallAction("删除", secondary = true) { actions.delete(worry.id) } }
        }
        val answer = ui.aiAnswers[worry.id]
        if (answer != null) {
            Box(Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.background).padding(10.dp)) {
                Column {
                    Text(answer, style = UstcTheme.typography.bodyMedium, color = colors.onSurface)
                    Text(AiText.LABEL, style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        if (ui.acting == worry.id) {
            OutlinedTextField(
                value = ui.actionText,
                onValueChange = { actions.actionText(it.take(60)) },
                label = { Text(WellbeingCopy.WORRY_ACTION_HINT) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Text("什么时候做？", style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ui.choices.forEach { choice -> SmallAction(choice.label) { actions.saveAction(choice.dueAt) } }
                SmallAction("先不定") { actions.saveAction(0) }
            }
        }
    }
}

@Composable
internal fun SmallAction(text: String, secondary: Boolean = false, onClick: () -> Unit) {
    Text(
        text, style = UstcTheme.typography.bodySmall,
        color = if (secondary) UstcTheme.colors.onSurfaceVariant else UstcTheme.colors.primary,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp),
    )
}

@Preview(name = "Week · light", showBackground = true, backgroundColor = 0xFFF2F2F7)
@Composable
private fun WeekPreview() {
    val monday = LocalDate.of(2026, 10, 12)
    val days = listOf(3, 6, 2, 9, 4, 0, 1).mapIndexed { i, n -> DayLoad(monday.plusDays(i.toLong()), courses = n) }
    UstcTheme(darkTheme = false) {
        Box(Modifier.padding(16.dp)) {
            WeekLoadCard(WeekLoad(days, monday.plusDays(1), days.sumOf { it.score }, 14.0, true, "这周比你平时忙，最满的是周四（9 节课）", "周二晚上没有课，可以先给“实验报告”开个头"))
        }
    }
}
