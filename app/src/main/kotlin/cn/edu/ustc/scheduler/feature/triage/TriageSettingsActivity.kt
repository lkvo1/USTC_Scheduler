package cn.edu.ustc.scheduler.feature.triage

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.RuleParser
import cn.edu.ustc.scheduler.triage.JevProvider
import cn.edu.ustc.scheduler.triage.KeywordJudge
import cn.edu.ustc.scheduler.triage.TriageConfig
import cn.edu.ustc.scheduler.triage.TriageMode
import cn.edu.ustc.scheduler.triage.TriageResult
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import cn.edu.ustc.scheduler.ui.components.Feedback
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge

/** Settings page: how notifications are judged to be tasks. */
class TriageSettingsActivity : ComponentActivity() {
    private var imageEnabled by mutableStateOf(false)
    private var vision by mutableStateOf<cn.edu.ustc.scheduler.triage.LlmConfig?>(null)
    private var saveError by mutableStateOf<String?>(null)
    private val worker = Executors.newSingleThreadExecutor()
    private var config by mutableStateOf(TriageConfig())
    // Raw text of the list fields, so the user's own line breaks survive editing.
    private var triggers by mutableStateOf("")
    private var excludes by mutableStateOf("")
    private var regexes by mutableStateOf("")
    private var sample by mutableStateOf("各位同学：第三次作业明天18:00前提交到BB，逾期不收。")
    private var preview by mutableStateOf<TriageResult?>(null)
    private var previewing by mutableStateOf(false)
    private var log by mutableStateOf(emptyList<TriageLogEntry>())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        config = TriageService.load(this)
        imageEnabled = OcrSettings.enabled(this)
        vision = OcrSettings.override(this, config.llm)
        triggers = config.keyword.triggers.joinToString("，")
        excludes = config.keyword.excludes.joinToString("，")
        regexes = config.keyword.dateRegexes.joinToString("\n")
        log = TriageService.log(this)
        setContent { UstcTheme { Screen() } }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    /** The edited settings, with the list fields parsed. */
    private fun current(): TriageConfig = config.copy(
        keyword = config.keyword.copy(
            triggers = TriageService.lines(triggers),
            excludes = TriageService.lines(excludes),
            dateRegexes = TriageService.regexLines(regexes),
        ),
    )

    private fun save() {
        val cfg = current()
        val image = vision ?: cfg.llm
        if (listOfNotNull(cfg.llm, vision).any { it.baseUrl.isNotBlank() && !validModelAddress(it.baseUrl) } ||
            (cfg.mode == TriageMode.LLM && !cfg.llm.ready) || ((imageEnabled || vision != null) && !image.ready)) {
            saveError = "请填好所用接口的 HTTPS 地址、密钥和模型名称。"
            return
        }
        saveError = null
        try {
            TriageService.save(this, cfg)
            OcrSettings.save(this, imageEnabled, vision)
            Feedback.show("识别设置已保存")
        } catch (_: Exception) { saveError = "设置保存失败，请重试。" }
    }

    private fun runPreview() {
        if (previewing) return
        previewing = true
        val snapshot = current()
        val text = sample
        worker.execute {
            val result = TriageService.preview(snapshot, text, "试一试")
            runOnUiThread {
                preview = result
                previewing = false
            }
        }
    }

    @Composable
    private fun Screen() {
        SubpageScaffold(title = "任务与图片识别", onBack = ::finish) {
            item(key = "mode") {
                GroupedSection(
                    header = "识别方式",
                    footer = "关键词在本机识别。选择 AI 或 Jev 会把原文发给所选服务。",
                    rows = TriageMode.entries.map { mode ->
                        { ChoiceRow(mode.label, modeHint(mode), config.mode == mode) { config = config.copy(mode = mode) } }
                    },
                )
            }
            when (config.mode) {
                TriageMode.KEYWORD -> keywordItems(this)
                TriageMode.LLM -> Unit
                TriageMode.JEV -> jevItems(this)
            }
            item(key = "picture") {
                GroupedSection(header = "图片识别", footer = "选图时使用支持读图的模型。默认使用下方的共享接口。", rows = listOf(
                    { ToggleRow("自动识别通知图片", imageEnabled, { imageEnabled = it }) },
                    { ToggleRow("图片单独选择模型", vision != null, { vision = if (it) config.llm.copy() else null }) }
                ))
            }
            item(key = "shared-api") { ModelEditor("共享 AI 接口", config.llm) { config = config.copy(llm = it) } }
            if (vision != null) item(key = "vision-api") { vision?.let { current -> ModelEditor("图片专用 AI 接口", current) { vision = it } } }
            item(key = "save") { GroupedSection(footer = saveError, rows = listOf({ ActionRow("保存设置", onClick = ::save, primary = true) })) }
            if (config.mode != TriageMode.KEYWORD) {
                item(key = "cloud-common") {
                    GroupedSection(
                        rows = listOf(
                            {
                                // Stored as the inverse, `prefilter`, so existing installs keep their choice.
                                val judge = if (config.mode == TriageMode.JEV) "Jev" else "AI"
                                ToggleRow(
                                    "所有通知都交给 $judge 判断", !config.prefilter, { config = config.copy(prefilter = !it) },
                                    subtitle = if (config.prefilter) "只发送含日期或任务词的通知和邮件"
                                    else "每条通知和邮件都发送给 $judge",
                                )
                            },
                            {
                                if (config.mode == TriageMode.LLM) Text("AI 请求失败时，在本机保存原文并自动重试。", Modifier.padding(16.dp),
                                    color = UstcTheme.colors.onSurfaceVariant, style = UstcTheme.typography.bodySmall)
                                else ToggleRow(
                                    "失败时改用关键词规则", config.fallbackToKeywords, { config = config.copy(fallbackToKeywords = it) },
                                    subtitle = "Jev 连不上时，在本机按关键词识别",
                                )
                            },
                        ),
                    )
                }
            }
            item(key = "retry") { RetrySection() }
            item(key = "try") { TrySection() }
            item(key = "log") {
                TriageHistory(log) {
                    TriageService.clearLog(this@TriageSettingsActivity)
                    log = emptyList()
                }
            }

        }
    }

    private fun modeHint(mode: TriageMode) = when (mode) {
        TriageMode.KEYWORD -> "在本机按任务词和日期判断"
        TriageMode.LLM -> "调用 OpenAI 兼容、Anthropic 或 Gemini 接口"
        TriageMode.JEV -> "Jev 判断是否为任务，本机提取日期"
    }

    private fun keywordItems(scope: androidx.compose.foundation.lazy.LazyListScope) = scope.item(key = "keyword") {
        val errors = KeywordJudge.invalidRegexes(TriageService.regexLines(regexes))
        GroupedSection(
            header = "关键词规则",
            footer = "含任务词且没有排除词才会导入。可要求消息带日期。" +
                "可用正则补充日期写法。教学周按教务课表换算。",
            rows = listOf(
                {
                    ToggleRow(
                        "必须包含日期", config.keyword.requireDate,
                        { config = config.copy(keyword = config.keyword.copy(requireDate = it)) },
                        subtitle = "开启 BB 同步时，无日期的交作业通知可在本机暂存 14 天，用于匹配 BB 作业",
                    )
                },
                { Field("任务关键词（逗号或换行分隔）", triggers, { triggers = it }, minLines = 3) },
                { Field("排除关键词", excludes, { excludes = it }, minLines = 2) },
                {
                    Field(
                        "自定义日期正则（每行一个）", regexes, { regexes = it }, minLines = 2,
                        error = errors.takeIf { it.isNotEmpty() }?.joinToString("\n") { "无效：$it" },
                    )
                },
                {
                    ActionRow("恢复默认关键词", onClick = {
                        triggers = RuleParser.DEFAULT_TRIGGERS.joinToString("，")
                        excludes = RuleParser.DEFAULT_EXCLUDES.joinToString("，")
                    })
                },
            ),
        )
    }

    private fun jevItems(scope: androidx.compose.foundation.lazy.LazyListScope) {
        scope.item(key = "jev-provider") {
            GroupedSection(
                header = "Jev 服务商（同 Jev Chat）",
                footer = "按服务商自动填写接口。",
                rows = JevProvider.entries.map { provider ->
                    {
                        ChoiceRow(provider.label, provider.defaultModel.ifBlank { "自己填写地址和模型" }, config.jev.provider == provider) {
                            config = config.copy(jev = config.jev.copy(provider = provider, baseUrl = "", model = ""))
                        }
                    }
                },
            )
        }
        scope.item(key = "jev-fields") {
            val jev = config.jev
            GroupedSection(
                header = "Jev 配置",
                footer = "Jev 判断类别和紧急度，规则提取标题和日期。" +
                    "“是任务”的概率达到阈值才添加。当前地址：${jev.endpoint().ifBlank { "未填写" }}",
                rows = listOf(
                    {
                        Field(
                            if (jev.provider == JevProvider.CUSTOM) "完整地址" else "地址（留空用预设）", jev.baseUrl,
                            { config = config.copy(jev = jev.copy(baseUrl = it)) },
                            placeholder = jev.provider.defaultBase.ifBlank { "https://…/v1/systemone" }, keyboard = KeyboardType.Uri,
                        )
                    },
                    { Field("模型（留空用预设）", jev.model, { config = config.copy(jev = jev.copy(model = it)) }, placeholder = jev.provider.defaultModel) },
                    { Field("API Key", jev.apiKey, { config = config.copy(jev = jev.copy(apiKey = it)) }, secret = true) },
                    {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text("判定阈值 ${String.format(Locale.ROOT, "%.2f", jev.threshold)}", style = UstcTheme.typography.bodyLarge, color = UstcTheme.colors.onSurface)
                            Slider(
                                value = jev.threshold.toFloat(),
                                onValueChange = { config = config.copy(jev = jev.copy(threshold = (it * 20).toInt() / 20.0)) },
                                valueRange = 0.3f..0.9f,
                            )
                        }
                    },
                ),
            )
        }
    }

    @Composable
    private fun TrySection() {
        val colors = UstcTheme.colors
        GroupedSection(
            header = "试一试",
            footer = "用未保存的设置试一次。AI 和 Jev 会收到这段文字。测试结果不加入日程。",
            rows = listOf(
                { Field("通知内容", sample, { sample = it }, minLines = 3) },
                { ActionRow(if (previewing) "判断中…" else "用当前设置判断", onClick = ::runPreview, enabled = !previewing) },
                {
                    val result = preview
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        if (result == null) {
                            Text("还没有判断", style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        } else {
                            Text(
                                (if (result.needsAiRetry) "测试未完成 · " else if (result.isTask) "是任务 · " else "不是任务 · ") + result.explanation,
                                style = UstcTheme.typography.bodyMedium,
                                color = if (result.error != null) colors.warning else colors.onSurface,
                            )
                            result.tasks.forEach { task ->
                                Text(
                                    "· " + task.title + "　" + (if (task.dueAt > 0) SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(task.dueAt)) else "日期待确认"),
                                    style = UstcTheme.typography.bodyMedium, color = colors.onSurface, modifier = Modifier.padding(top = 4.dp),
                                )
                                if (task.notes.isNotBlank()) Text("  " + task.notes, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                },
            ),
        )
    }

}

@Composable
internal fun TriageHistory(entries: List<TriageLogEntry>, onClear: (() -> Unit)? = null) {
    val colors = UstcTheme.colors
    val rows = buildList<@Composable () -> Unit> {
        if (entries.isEmpty()) {
            add { Text("还没有识别记录", style = UstcTheme.typography.bodyMedium, color = colors.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        }
        for (entry in entries) {
            add {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(entry.at)) + " · " + entry.source + " · " + entry.mode,
                        style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    )
                    Text(
                        (if (entry.waiting) "等待 AI 重试 · " else if (entry.isTask) "识别到 ${entry.count} 项 · " else "未识别到任务 · ") + entry.explanation,
                        style = UstcTheme.typography.bodyMedium, color = colors.onSurface,
                    )
                }
            }
        }
        if (entries.isNotEmpty() && onClear != null) {
            add { ActionRow("清空记录", onClick = onClear, destructive = true) }
        }
    }
    GroupedSection(header = "最近的识别记录", footer = "保留最近 30 条结果。", rows = rows)
}

@Composable
internal fun ChoiceRow(title: String, subtitle: String, selected: Boolean, onSelect: () -> Unit) {
    val colors = UstcTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = UstcDimens.rowMinHeight).clickable(role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 8.dp)) {
            Text(title, style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
            if (subtitle.isNotBlank()) Text(subtitle, style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String = "",
    minLines: Int = 1,
    secret: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    error: String? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder) }) else null,
            minLines = minLines,
            singleLine = minLines == 1,
            isError = error != null,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboard),
            modifier = Modifier.fillMaxWidth(),
        )
        if (error != null) Text(error, style = UstcTheme.typography.bodySmall, color = UstcTheme.colors.urgent, modifier = Modifier.padding(top = 4.dp))
    }
}
