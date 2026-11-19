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
import cn.edu.ustc.scheduler.triage.LlmJudge
import cn.edu.ustc.scheduler.triage.LlmProtocol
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
    companion object { const val MODEL_ONLY = "page_watch_model" }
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
        triggers = config.keyword.triggers.joinToString("，")
        excludes = config.keyword.excludes.joinToString("，")
        regexes = config.keyword.dateRegexes.joinToString("\n")
        log = TriageService.log(this)
        setContent { UstcTheme { Screen() } }
    }

    override fun onPause() {
        super.onPause()
        if (intent.getBooleanExtra(MODEL_ONLY, false)) TriageService.saveTextModel(this, config.llm)
        else TriageService.save(this, current())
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
        if (intent.getBooleanExtra(MODEL_ONLY, false)) {
            SubpageScaffold(title = "网页识别模型", onBack = ::finish) { llmItems(this, forPages = true) }
            return
        }
        SubpageScaffold(title = "任务识别方式", onBack = ::finish) {
            item(key = "mode") {
                GroupedSection(
                    header = "用什么判断通知里有没有任务",
                    footer = "默认是关键词规则，完全在本机运行。AI 接口和 Jev 会把通知原文发给你填写的服务。",
                    rows = TriageMode.entries.map { mode ->
                        { ChoiceRow(mode.label, modeHint(mode), config.mode == mode) { config = config.copy(mode = mode) } }
                    },
                )
            }
            when (config.mode) {
                TriageMode.KEYWORD -> keywordItems(this)
                TriageMode.LLM -> llmItems(this)
                TriageMode.JEV -> jevItems(this)
            }
            if (config.mode != TriageMode.KEYWORD) {
                item(key = "cloud-common") {
                    GroupedSection(
                        rows = listOf(
                            {
                                // Stored as the inverse, `prefilter`, so existing installs keep their choice.
                                val judge = if (config.mode == TriageMode.JEV) "Jev" else "AI"
                                ToggleRow(
                                    "所有通知都交给 $judge 判断", !config.prefilter, { config = config.copy(prefilter = !it) },
                                    subtitle = if (config.prefilter) "关闭时只发送含日期或任务词的通知和邮件，闲聊不上传、不花钱"
                                    else "没有日期和任务词的也发送，由 $judge 决定是不是日程；每条都调用一次接口",
                                )
                            },
                            {
                                ToggleRow(
                                    "失败时改用关键词规则", config.fallbackToKeywords, { config = config.copy(fallbackToKeywords = it) },
                                    subtitle = "没网、密钥错误或服务出错时仍能识别",
                                )
                            },
                        ),
                    )
                }
            }
            item(key = "try") { TrySection() }
            item(key = "log") {
                TriageHistory(log) {
                    TriageService.clearLog(this@TriageSettingsActivity)
                    log = emptyList()
                }
            }
            item(key = "save") {
                GroupedSection(rows = listOf({
                    ActionRow("保存设置", onClick = {
                        TriageService.save(this@TriageSettingsActivity, current())
                        Feedback.show("已保存，之后的通知按新设置识别")
                    })
                }))
            }
        }
    }

    private fun modeHint(mode: TriageMode) = when (mode) {
        TriageMode.KEYWORD -> "预设或自定义关键词、日期正则，本机判断"
        TriageMode.LLM -> "调用 OpenAI 兼容、Anthropic 或 Gemini 接口"
        TriageMode.JEV -> "参照 Jev Chat：Jev 判断是否为任务，规则提取日期"
    }

    private fun keywordItems(scope: androidx.compose.foundation.lazy.LazyListScope) = scope.item(key = "keyword") {
        val errors = KeywordJudge.invalidRegexes(TriageService.regexLines(regexes))
        GroupedSection(
            header = "关键词规则",
            footer = "一句话里出现任务关键词、没有排除词，才算任务。打开“必须包含日期”后，没有日期的句子（如“我在开会”）不会导入。" +
                "自定义日期正则用来认出规则不认识的写法，例如“月底前”；“第8周周三”会按教务的教学周自动换算。",
            rows = listOf(
                {
                    ToggleRow(
                        "必须包含日期", config.keyword.requireDate,
                        { config = config.copy(keyword = config.keyword.copy(requireDate = it)) },
                        subtitle = "推荐打开，能挡住大部分闲聊",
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

    private fun llmItems(scope: androidx.compose.foundation.lazy.LazyListScope, forPages: Boolean = false) {
        scope.item(key = "llm-protocol") {
            GroupedSection(
                header = "接口协议",
                rows = LlmProtocol.entries.map { protocol ->
                    { ChoiceRow(protocol.label, protocol.defaultBase, config.llm.protocol == protocol) { config = config.copy(llm = config.llm.copy(protocol = protocol)) } }
                },
            )
        }
        scope.item(key = "llm-fields") {
            val llm = config.llm
            GroupedSection(
                header = "接口配置",
                footer = if (forPages) "与通知的 AI 接口共用模型配置。词元计划需要校园网或学校 iWAN。返回时自动保存。"
                    else "固定提示词：“${LlmJudge.FIXED_PROMPT}”，另附当前时间、教学周起始日和 JSON 输出格式。模型回答“是任务”时，按它提取的标题和时间添加。密钥加密保存在本机。",
                rows = buildList<@Composable () -> Unit> {
                    if (llm.baseUrl.isBlank() && llm.apiKey.isBlank()) add { ActionRow("填入科大词元计划地址", onClick = {
                        config = config.copy(llm = llm.copy(protocol = LlmProtocol.OPENAI, baseUrl = OcrProvider.USTC.base))
                    }) }
                    add { Field("Base URL", llm.baseUrl, { config = config.copy(llm = llm.copy(baseUrl = it)) }, placeholder = llm.protocol.defaultBase, keyboard = KeyboardType.Uri) }
                    add { Field("模型", llm.model, { config = config.copy(llm = llm.copy(model = it)) }, placeholder = llm.protocol.modelHint) }
                    add { Field("API Key", llm.apiKey, { config = config.copy(llm = llm.copy(apiKey = it)) }, secret = true) }
                },
            )
        }
    }

    private fun jevItems(scope: androidx.compose.foundation.lazy.LazyListScope) {
        scope.item(key = "jev-provider") {
            GroupedSection(
                header = "Jev 服务商（同 Jev Chat）",
                footer = "OpenRouter 走 /alpha/decisions，其余走 TypeSafe 兼容的 /v1/systemone，请求格式相同。",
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
                footer = "Jev 只回答判断题（是否任务、类别、紧急度），不写文字；标题和日期仍由规则提取。" +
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
            footer = "用当前页面上的设置判断（不必先保存），不会添加任务。AI 和 Jev 模式会真的调用接口。",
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
                                (if (result.isTask) "是任务 · " else "不是任务 · ") + result.explanation,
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
                        (if (entry.isTask) "识别到 ${entry.count} 项 · " else "未识别到任务 · ") + entry.explanation,
                        style = UstcTheme.typography.bodyMedium, color = colors.onSurface,
                    )
                }
            }
        }
        if (entries.isNotEmpty() && onClear != null) {
            add { ActionRow("清空记录", onClick = onClear, destructive = true) }
        }
    }
    GroupedSection(header = "最近的识别记录", footer = "最多保留 30 条，只记录来源、方式和判断结果。", rows = rows)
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
