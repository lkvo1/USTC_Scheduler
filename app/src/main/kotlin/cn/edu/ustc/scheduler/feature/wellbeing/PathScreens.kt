package cn.edu.ustc.scheduler.feature.wellbeing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.campus.CampusEvent
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.components.LinkText
import cn.edu.ustc.scheduler.ui.components.UstcIcons
import cn.edu.ustc.scheduler.ui.components.NavigationRow
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val EXPERIMENT_DUE = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)

data class PathUi(
    val loaded: Boolean = false,
    val plans: List<PathPlan> = (1..PathModel.SLOTS).map { PathModel.blank(it) },
    val experiments: Map<Int, List<Experiment>> = emptyMap(),
    /** The slot whose "加一个小实验" field is open. */
    val adding: Int? = null,
    val actionText: String = "",
    val choices: List<RescheduleChoice> = emptyList(),
    val activities: List<CampusEvent> = emptyList(),
)

interface PathActions {
    /** Every edit is saved right away. */
    fun change(plan: PathPlan)
    fun startAdding(slot: Int)
    fun actionText(text: String)
    fun saveExperiment(dueAt: Long)
    fun pickExperimentDate()
    fun addActivity(event: CampusEvent)
    fun addKeyDate(name: String)
    fun back()
    fun help()
}

@Composable
fun PathsScreen(ui: PathUi, actions: PathActions) {
    SubpageScaffold(title = WellbeingCopy.PATH_TITLE, onBack = actions::back) {
        item(key = "intro") { Paragraph(WellbeingCopy.PATH_INTRO, secondary = true) }
        if (!ui.loaded) {
            item(key = "loading") { Paragraph("正在读取…", secondary = true) }
            return@SubpageScaffold
        }
        ui.plans.forEach { plan -> item(key = "path-${plan.slot}") { PathCard(plan, ui, actions) } }
        item(key = "activities") {
            GroupedSection(
                header = "第二课堂里的活动",
                footer = WellbeingCopy.PATH_ACTIVITIES_NOTE,
                rows = if (ui.activities.isEmpty()) {
                    listOf<@Composable () -> Unit>({ Paragraph(WellbeingCopy.PATH_ACTIVITIES_EMPTY, secondary = true, vertical = 12.dp) })
                } else {
                    ui.activities.map { event ->
                        @Composable { NavigationRow(event.title, onClick = { actions.addActivity(event) }, subtitle = PathModel.activityLine(event), value = "加入") }
                    }
                },
            )
        }
        item(key = "dates") {
            Column {
                SectionLabel("关键日期")
                Chips(PathModel.keyDates, emptySet()) { actions.addKeyDate(it) }
                Paragraph(WellbeingCopy.PATH_DATES_NOTE, secondary = true)
            }
        }
        item(key = "privacy") { Paragraph(WellbeingCopy.PATH_PRIVACY, secondary = true) }
        item(key = "help") { HelpLink(actions::help) }
    }
}

@Composable
private fun PathCard(plan: PathPlan, ui: PathUi, actions: PathActions) {
    val colors = UstcTheme.colors
    SurfaceCard(cardPadding) {
        Text("第 ${plan.slot} 条", style = UstcTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        Text(PathModel.prompts[plan.slot - 1], style = UstcTheme.typography.titleMedium, color = colors.onSurface)
        OutlinedTextField(
            value = plan.title,
            onValueChange = { actions.change(plan.copy(title = it.take(PathModel.TITLE_LIMIT))) },
            label = { Text("一句话标题") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        plan.questions.forEachIndexed { i, question ->
            OutlinedTextField(
                value = question,
                onValueChange = { value ->
                    val questions = plan.questions.toMutableList().also { it[i] = value.take(PathModel.QUESTION_LIMIT) }
                    actions.change(plan.copy(questions = questions))
                },
                label = { Text("想弄清楚的问题 ${i + 1}") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
        val values = listOf(plan.resources, plan.liking, plan.confidence, plan.fit)
        values.forEachIndexed { i, value ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(PathModel.gauges[i], style = UstcTheme.typography.bodySmall, color = colors.onSurface, modifier = Modifier.weight(1f))
                Text("$value / 10", style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Slider(
                value = value.toFloat(),
                onValueChange = { f ->
                    val n = f.roundToInt()
                    if (n != value) {
                        actions.change(
                            when (i) {
                                0 -> plan.copy(resources = n)
                                1 -> plan.copy(liking = n)
                                2 -> plan.copy(confidence = n)
                                else -> plan.copy(fit = n)
                            },
                        )
                    }
                },
                valueRange = 0f..10f,
                steps = 9,
                modifier = Modifier.semantics { contentDescription = PathModel.gauges[i] },
            )
        }
        Text("这个月的小实验", style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
        ui.experiments[plan.slot].orEmpty().forEach { e ->
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                // Done: a drawn check; open: a small dot in the same 16dp slot.
                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    if (e.done) {
                        Icon(UstcIcons.Check, contentDescription = "已完成", tint = colors.primary, modifier = Modifier.size(16.dp))
                    } else {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(colors.onSurfaceVariant))
                    }
                }
                Text(
                    e.title + (if (e.dueAt > 0) " · " + Instant.ofEpochMilli(e.dueAt).atZone(CAMPUS_ZONE).format(EXPERIMENT_DUE) else ""),
                    style = UstcTheme.typography.bodyMedium,
                    color = if (e.done) colors.onSurfaceVariant else colors.onSurface,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        if (ui.adding == plan.slot) {
            PathModel.experimentIdeas.forEach { idea -> SmallAction(idea) { actions.actionText(idea) } }
            OutlinedTextField(
                value = ui.actionText,
                onValueChange = { actions.actionText(it.take(PathModel.ACTION_LIMIT)) },
                label = { Text(WellbeingCopy.PATH_EXPERIMENT_HINT) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ui.choices.forEach { c -> SmallAction(c.label) { actions.saveExperiment(c.dueAt) } }
                SmallAction("选日期…") { actions.pickExperimentDate() }
            }
        } else {
            LinkText("加一个小实验", onClick = { actions.startAdding(plan.slot) }, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

private object PreviewPathActions : PathActions {
    override fun change(plan: PathPlan) {}
    override fun startAdding(slot: Int) {}
    override fun actionText(text: String) {}
    override fun saveExperiment(dueAt: Long) {}
    override fun pickExperimentDate() {}
    override fun addActivity(event: CampusEvent) {}
    override fun addKeyDate(name: String) {}
    override fun back() {}
    override fun help() {}
}

@Preview(name = "Paths · light", showBackground = true, heightDp = 1400)
@Composable
private fun PathsPreview() {
    val ui = PathUi(
        loaded = true,
        plans = listOf(
            PathPlan(1, "保研本校，做系统方向", listOf("要几篇论文？", "导师怎么选？", ""), 6, 7, 5, 8),
            PathModel.blank(2),
            PathModel.blank(3),
        ),
        experiments = mapOf(1 to listOf(Experiment("t", "找学长聊半小时", 0, false))),
        adding = 2,
    )
    UstcTheme(darkTheme = false) { PathsScreen(ui, PreviewPathActions) }
}
