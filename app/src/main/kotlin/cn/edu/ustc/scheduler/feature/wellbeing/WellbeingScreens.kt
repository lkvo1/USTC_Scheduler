package cn.edu.ustc.scheduler.feature.wellbeing

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.LargeTitleScaffold
import cn.edu.ustc.scheduler.ui.components.NavigationRow
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.components.SegmentedControl
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Muted Mood Meter colors (red, yellow, blue, green) that read on both light and dark backgrounds. */
fun quadrantColor(quadrant: Quadrant): Color = when (quadrant) {
    Quadrant.HIGH_UNPLEASANT -> Color(0xFFE0675B)
    Quadrant.HIGH_PLEASANT -> Color(0xFFE9B241)
    Quadrant.LOW_UNPLEASANT -> Color(0xFF5B8BD6)
    Quadrant.LOW_PLEASANT -> Color(0xFF45A97F)
}

private fun onQuadrant(quadrant: Quadrant): Color = if (quadrant == Quadrant.HIGH_PLEASANT) Color(0xFF1C1C1E) else Color.White

private val ENTRY_TIME = DateTimeFormatter.ofPattern("M月d日 EEE HH:mm", Locale.CHINA)

/** The line at the bottom of every page in this module. */
@Composable
fun HelpLink(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        WellbeingCopy.HELP_LINK, style = UstcTheme.typography.footnote, color = UstcTheme.colors.accent,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = UstcDimens.pageGutter + 4.dp, vertical = 12.dp),
    )
}

@Composable
internal fun Paragraph(text: String, secondary: Boolean = false) {
    Text(
        text,
        style = if (secondary) UstcTheme.typography.footnote else UstcTheme.typography.body,
        color = if (secondary) UstcTheme.colors.secondaryLabel else UstcTheme.colors.label,
        modifier = Modifier.padding(horizontal = UstcDimens.pageGutter + 4.dp, vertical = 4.dp),
    )
}

internal val cardPadding = Modifier.padding(horizontal = UstcDimens.pageGutter, vertical = 6.dp)

// ---- 找人聊聊 ----

@Composable
fun HelpScreen(crisis: Boolean, onContact: (HelpContact) -> Unit, onBack: () -> Unit) {
    LargeTitleScaffold(title = "找人聊聊", onBack = onBack) {
        item(key = "intro") { Paragraph(if (crisis) WellbeingCopy.HELP_CRISIS else WellbeingCopy.HELP_INTRO) }
        // In a crisis the line that answers right now goes first.
        val groups = if (crisis) {
            listOf("全国" to HelpResources.national, "学校" to HelpResources.campus)
        } else {
            listOf("学校" to HelpResources.campus, "全国" to HelpResources.national)
        }
        groups.forEach { (header, contacts) ->
            item(key = header) { GroupedSection(header = header, rows = contacts.map { c -> @Composable { ContactRow(c, onContact) } }) }
        }
        item(key = "emergency") {
            GroupedSection(
                header = "如果有立刻的危险",
                footer = WellbeingCopy.NOT_COUNSELING + WellbeingCopy.HELP_FOOTER,
                rows = HelpResources.emergency.map { c -> @Composable { ContactRow(c, onContact) } },
            )
        }
    }
}

@Composable
private fun ContactRow(contact: HelpContact, onContact: (HelpContact) -> Unit) {
    NavigationRow(contact.title, onClick = { onContact(contact) }, value = contact.value, subtitle = contact.detail.ifBlank { null })
}

// ---- 心情签到 ----

data class CheckInForm(
    val quadrant: Quadrant? = null,
    val words: Set<String> = emptySet(),
    val reasons: Set<Reason> = emptySet(),
    val note: String = "",
    /** The evening question, shown as the text field's label when that switch is on. */
    val question: String? = null,
)

data class CheckInResult(val recordedDays: Int, val unpleasant: Boolean, val suggestHelp: Boolean, val distress: Boolean)

@Composable
fun CheckInScreen(
    form: CheckInForm,
    saving: Boolean,
    error: String?,
    onChange: (CheckInForm) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    onHelp: () -> Unit,
) {
    LargeTitleScaffold(title = WellbeingCopy.CHECK_IN_TITLE, onBack = onBack) {
        item(key = "hint") { Paragraph(WellbeingCopy.CHECK_IN_HINT, secondary = true) }
        item(key = "grid") {
            Column(Modifier.padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    listOf(Quadrant.HIGH_UNPLEASANT, Quadrant.HIGH_PLEASANT),
                    listOf(Quadrant.LOW_UNPLEASANT, Quadrant.LOW_PLEASANT),
                ).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { q ->
                            QuadrantTile(
                                q, selected = form.quadrant == q, modifier = Modifier.weight(1f),
                                // Words belong to a quadrant, so changing it clears them.
                                onClick = { onChange(form.copy(quadrant = q, words = if (form.quadrant == q) form.words else emptySet())) },
                            )
                        }
                    }
                }
            }
        }
        val quadrant = form.quadrant
        if (quadrant != null) {
            item(key = "words") {
                Column {
                    SectionLabel(WellbeingCopy.WORDS_LABEL)
                    Chips(quadrant.words, form.words) { word -> onChange(form.copy(words = form.words.toggle(word))) }
                }
            }
        }
        item(key = "reasons") {
            Column {
                SectionLabel(WellbeingCopy.REASONS_LABEL)
                Chips(Reason.entries.map { it.label }, form.reasons.map { it.label }.toSet()) { label ->
                    val reason = Reason.entries.first { it.label == label }
                    onChange(form.copy(reasons = form.reasons.toggle(reason)))
                }
            }
        }
        item(key = "note") {
            OutlinedTextField(
                value = form.note,
                onValueChange = { onChange(form.copy(note = it.take(MoodModel.NOTE_LIMIT))) },
                label = { Text(form.question ?: WellbeingCopy.NOTE_LABEL) },
                supportingText = { Text("${form.note.length}/${MoodModel.NOTE_LIMIT}") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp),
            )
        }
        item(key = "save") {
            Column(Modifier.padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp)) {
                PillButton(if (saving) "正在保存…" else "记下", onClick = { if (!saving) onSave() }, modifier = Modifier.fillMaxWidth())
                if (error != null) {
                    Text(error, style = UstcTheme.typography.footnote, color = UstcTheme.colors.warning, modifier = Modifier.padding(top = 6.dp))
                }
                Text(WellbeingCopy.PRIVACY, style = UstcTheme.typography.footnote, color = UstcTheme.colors.secondaryLabel, modifier = Modifier.padding(top = 8.dp))
            }
        }
        item(key = "help") { HelpLink(onHelp) }
    }
}

@Composable
fun CheckInDoneScreen(
    result: CheckInResult,
    onOpen: (WellbeingPage) -> Unit,
    onCrisisHelp: () -> Unit,
    onContact: (HelpContact) -> Unit,
    onDone: () -> Unit,
) {
    val colors = UstcTheme.colors
    LargeTitleScaffold(title = WellbeingCopy.SAVED, onBack = onDone, backLabel = "完成") {
        if (result.distress) {
            item(key = "crisis") {
                SurfaceCard(cardPadding.border(1.dp, colors.warning.copy(alpha = 0.6f), RoundedCornerShape(UstcDimens.cardCorner))) {
                    Text(WellbeingCopy.HELP_CRISIS, style = UstcTheme.typography.body, color = colors.label)
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("打 12356", onClick = { onContact(HelpResources.national.first()) }, modifier = Modifier.weight(1f))
                        PillButton("还能找谁", onClick = onCrisisHelp, modifier = Modifier.weight(1f), primary = false)
                    }
                }
            }
        }
        item(key = "days") { Paragraph(WellbeingCopy.recorded(result.recordedDays), secondary = true) }
        if (result.unpleasant) {
            item(key = "relax") {
                SurfaceCard(cardPadding) {
                    Text(WellbeingCopy.OFFER_RELAX, style = UstcTheme.typography.headline, color = colors.label)
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("跟着呼吸", onClick = { onOpen(WellbeingPage.BREATHING) }, modifier = Modifier.weight(1f))
                        PillButton("5-4-3-2-1", onClick = { onOpen(WellbeingPage.GROUNDING) }, modifier = Modifier.weight(1f), primary = false)
                    }
                }
            }
        }
        if (result.suggestHelp) {
            item(key = "suggest") {
                SurfaceCard(cardPadding, onClick = { onOpen(WellbeingPage.HELP) }) {
                    Text(WellbeingCopy.SUGGEST_HELP, style = UstcTheme.typography.subheadline, color = colors.label)
                    Text("找人聊聊 ›", style = UstcTheme.typography.footnote, color = colors.accent, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        item(key = "done") {
            PillButton("完成", onClick = onDone, modifier = Modifier.fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 8.dp), primary = false)
        }
        if (!result.suggestHelp) item(key = "help") { HelpLink({ onOpen(WellbeingPage.HELP) }) }
    }
}

@Composable
private fun QuadrantTile(quadrant: Quadrant, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = quadrantColor(quadrant)
    val shape = RoundedCornerShape(UstcDimens.groupCorner)
    Box(
        modifier
            .heightIn(min = 84.dp)
            .clip(shape)
            .background(color.copy(alpha = if (selected) 0.95f else 0.3f))
            .then(if (selected) Modifier.border(2.dp, UstcTheme.colors.label, shape) else Modifier)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(12.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            quadrant.label, style = UstcTheme.typography.subheadline, fontWeight = FontWeight.SemiBold,
            color = if (selected) onQuadrant(quadrant) else UstcTheme.colors.label,
        )
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text, style = UstcTheme.typography.footnote, color = UstcTheme.colors.secondaryLabel,
        modifier = Modifier.padding(start = UstcDimens.pageGutter + 4.dp, top = 12.dp, bottom = 6.dp),
    )
}

/**
 * Wrapped toggle chips in plain Rows, so no experimental layout API is needed. How many share a
 * row comes from the longest label, so long labels get a row each on a phone.
 */
@Composable
internal fun Chips(options: List<String>, selected: Set<String>, onToggle: (String) -> Unit) {
    val colors = UstcTheme.colors
    Column(Modifier.padding(horizontal = UstcDimens.pageGutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(chipsPerRow(options)).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { option ->
                    val on = option in selected
                    Box(
                        Modifier
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (on) colors.accent else colors.surface)
                            .toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle(option) })
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(option, style = UstcTheme.typography.footnote, color = if (on) colors.onAccent else colors.label)
                    }
                }
            }
        }
    }
}

private fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value

/** About 13dp per character plus padding, in a 300dp-wide column; between one and four. */
internal fun chipsPerRow(options: List<String>): Int {
    val longest = options.maxOfOrNull { it.length } ?: 1
    return (300 / (longest * 13 + 36)).coerceIn(1, 4)
}

// ---- 首页的签到卡片 ----

/** Shown on the home page while check-ins are on and today has none yet. */
data class CheckInPrompt(val recordedDays: Int)

@Composable
fun CheckInCard(prompt: CheckInPrompt, onClick: () -> Unit) {
    val colors = UstcTheme.colors
    SurfaceCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(WellbeingCopy.HOME_PROMPT, style = UstcTheme.typography.headline, color = colors.label)
                Text(
                    if (prompt.recordedDays == 0) WellbeingCopy.HOME_FIRST else WellbeingCopy.homeRecorded(prompt.recordedDays),
                    style = UstcTheme.typography.caption, color = colors.secondaryLabel,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(horizontal = 8.dp)) {
                Quadrant.entries.forEach { q -> Box(Modifier.size(10.dp).clip(CircleShape).background(quadrantColor(q))) }
            }
            Text("›", style = UstcTheme.typography.headline, color = colors.tertiaryLabel)
        }
    }
}

// ---- 一分钟放松 ----

private const val MIN_SCALE = 0.55f

@Composable
fun BreathingScreen(onBack: () -> Unit, onHelp: () -> Unit) {
    val colors = UstcTheme.colors
    var pattern by remember { mutableStateOf(BreathingPattern.BALANCED) }
    var running by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf<BreathPhase?>(null) }
    var remaining by remember { mutableIntStateOf(0) }
    val scale = remember { Animatable(MIN_SCALE) }
    val view = LocalView.current
    DisposableEffect(running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(running, pattern) {
        if (!running) {
            phase = null
            scale.animateTo(MIN_SCALE, tween(400))
            return@LaunchedEffect
        }
        finished = false
        repeat(pattern.cycles()) {
            for (step in pattern.steps) {
                phase = step.phase
                val target = when (step.phase) {
                    BreathPhase.IN -> 1f
                    BreathPhase.OUT -> MIN_SCALE
                    BreathPhase.HOLD -> scale.value
                }
                val motion = launch { scale.animateTo(target, tween(step.seconds * 1000, easing = LinearEasing)) }
                for (s in step.seconds downTo 1) {
                    remaining = s
                    delay(1000)
                }
                motion.join()
            }
        }
        finished = true
        running = false
    }
    LargeTitleScaffold(title = "一分钟放松", onBack = onBack) {
        item(key = "pattern") {
            Column(Modifier.padding(horizontal = UstcDimens.pageGutter, vertical = 4.dp)) {
                SegmentedControl(BreathingPattern.entries.map { it.label }, selected = pattern.ordinal, onSelect = { pattern = BreathingPattern.entries[it] })
                Text(pattern.detail, style = UstcTheme.typography.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
            }
        }
        item(key = "circle") {
            Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(260.dp)
                        .graphicsLayer {
                            scaleX = scale.value
                            scaleY = scale.value
                        }
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.22f)),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        phase?.label ?: "", style = UstcTheme.typography.title2, color = colors.label,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (running) Text("$remaining", style = UstcTheme.typography.subheadline, color = colors.secondaryLabel)
                }
            }
        }
        item(key = "status") {
            Text(
                when {
                    running -> ""
                    finished -> WellbeingCopy.BREATHING_DONE
                    else -> WellbeingCopy.BREATHING_READY
                },
                style = UstcTheme.typography.subheadline, color = colors.secondaryLabel, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = UstcDimens.pageGutter),
            )
        }
        item(key = "button") {
            PillButton(
                when {
                    running -> "停下"
                    finished -> "再来一轮"
                    else -> "开始"
                },
                onClick = { running = !running },
                modifier = Modifier.fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 12.dp),
            )
        }
        item(key = "help") { HelpLink(onHelp) }
    }
}

// ---- 5-4-3-2-1 ----

@Composable
fun GroundingScreen(onBack: () -> Unit, onHelp: () -> Unit) {
    val colors = UstcTheme.colors
    var step by remember { mutableIntStateOf(0) }
    val total = Grounding.steps.size
    LargeTitleScaffold(title = "5-4-3-2-1", onBack = onBack) {
        item(key = "intro") { Paragraph(WellbeingCopy.GROUNDING_INTRO, secondary = true) }
        item(key = "step") {
            SurfaceCard(cardPadding) {
                if (step < total) {
                    Text("${total - step}", style = UstcTheme.typography.largeTitle, color = colors.accent)
                    Text(
                        Grounding.steps[step], style = UstcTheme.typography.body, color = colors.label,
                        modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                } else {
                    Text(WellbeingCopy.GROUNDING_DONE, style = UstcTheme.typography.body, color = colors.label)
                }
            }
        }
        item(key = "next") {
            PillButton(
                when {
                    step >= total -> "再做一遍"
                    step == total - 1 -> "做完了"
                    else -> "下一步"
                },
                onClick = { step = if (step >= total) 0 else step + 1 },
                modifier = Modifier.fillMaxWidth().padding(horizontal = UstcDimens.pageGutter, vertical = 12.dp),
            )
        }
        item(key = "help") { HelpLink(onHelp) }
    }
}

// ---- 心情记录 ----

@Composable
fun HistoryScreen(
    entries: List<MoodEntry>?,
    onDelete: (MoodEntry) -> Unit,
    onExport: () -> Unit,
    onDeleteAll: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = UstcTheme.colors
    LargeTitleScaffold(title = "心情记录", onBack = onBack, backLabel = "设置") {
        item(key = "privacy") { Paragraph(WellbeingCopy.PRIVACY, secondary = true) }
        when {
            entries == null -> item(key = "loading") { Paragraph("正在读取…", secondary = true) }
            entries.isEmpty() -> item(key = "empty") { Paragraph(WellbeingCopy.HISTORY_EMPTY, secondary = true) }
            else -> item(key = "list") {
                GroupedSection(
                    header = WellbeingCopy.homeRecorded(MoodModel.recordedDays(entries)),
                    rows = entries.map { entry -> @Composable { EntryRow(entry, onDelete) } },
                )
            }
        }
        item(key = "data") {
            GroupedSection(
                header = "数据",
                footer = WellbeingCopy.EXPORT_NOTE,
                rows = listOf(
                    { NavigationRow("导出我的心情记录", onClick = onExport) },
                    {
                        Text(
                            "删除全部心情数据", style = UstcTheme.typography.body, color = colors.urgent,
                            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onDeleteAll).padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    },
                ),
            )
        }
    }
}

@Composable
private fun EntryRow(entry: MoodEntry, onDelete: (MoodEntry) -> Unit) {
    val colors = UstcTheme.colors
    val quadrant = entry.quadrant
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.padding(top = 5.dp, end = 10.dp).size(10.dp).clip(CircleShape)
                .background(quadrant?.let { quadrantColor(it) } ?: colors.tertiaryLabel),
        )
        Column(Modifier.weight(1f)) {
            Text(
                Instant.ofEpochMilli(entry.at).atZone(cn.edu.ustc.scheduler.campus.CAMPUS_ZONE).format(ENTRY_TIME),
                style = UstcTheme.typography.caption, color = colors.secondaryLabel,
            )
            val headline = listOfNotNull(quadrant?.label, entry.words.takeIf { it.isNotEmpty() }?.joinToString("、")).joinToString(" · ")
            if (headline.isNotEmpty()) Text(headline, style = UstcTheme.typography.subheadline, color = colors.label)
            if (entry.reasons.isNotEmpty()) {
                Text("和" + entry.reasons.joinToString("、") { it.label } + "有关", style = UstcTheme.typography.caption, color = colors.secondaryLabel)
            }
            if (!entry.note.isNullOrBlank()) Text(entry.note, style = UstcTheme.typography.subheadline, color = colors.label, modifier = Modifier.padding(top = 2.dp))
        }
        Text(
            "删除", style = UstcTheme.typography.footnote, color = colors.secondaryLabel,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { onDelete(entry) }.padding(6.dp),
        )
    }
}

@Preview(name = "Check-in · light", showBackground = true, heightDp = 900)
@Composable
private fun CheckInPreview() {
    UstcTheme(darkTheme = false) {
        CheckInScreen(
            CheckInForm(quadrant = Quadrant.HIGH_UNPLEASANT, words = setOf("着急"), reasons = setOf(Reason.ASSIGNMENT), question = EveningQuestions.all.first()),
            saving = false, error = null, onChange = {}, onSave = {}, onBack = {}, onHelp = {},
        )
    }
}

@Preview(name = "Check-in done · dark", showBackground = true, backgroundColor = 0xFF000000, heightDp = 700)
@Composable
private fun CheckInDonePreview() {
    UstcTheme(darkTheme = true) {
        CheckInDoneScreen(CheckInResult(12, unpleasant = true, suggestHelp = true, distress = false), onOpen = {}, onCrisisHelp = {}, onContact = {}, onDone = {})
    }
}

@Preview(name = "Help · light", showBackground = true, heightDp = 900)
@Composable
private fun HelpPreview() {
    UstcTheme(darkTheme = false) { HelpScreen(crisis = false, onContact = {}, onBack = {}) }
}
