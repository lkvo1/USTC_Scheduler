package cn.edu.ustc.scheduler.feature.task

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.feature.recurring.RecurrenceParser
import cn.edu.ustc.scheduler.feature.triage.OcrImages
import cn.edu.ustc.scheduler.feature.triage.OcrSettings
import cn.edu.ustc.scheduler.triage.VisionOcr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import cn.edu.ustc.scheduler.feature.triage.TriageHistory
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.feature.triage.TriageSettingsActivity
import cn.edu.ustc.scheduler.triage.TriageMode
import cn.edu.ustc.scheduler.ui.components.LinkText
import cn.edu.ustc.scheduler.ui.components.CardTone
import cn.edu.ustc.scheduler.ui.components.SurfaceCard
import cn.edu.ustc.scheduler.ui.components.PillButton
import cn.edu.ustc.scheduler.ui.theme.UstcDimens
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/** The previewed result, which tasks the schedule already has, and the exact text it was judged from. */
internal class AnalysisPreview(val text: String, val tasks: List<Task>, val existing: List<Boolean>, val note: String?) {
    val fresh: Int get() = tasks.indices.count { !existing.getOrElse(it) { false } }
}

internal fun analysisNote(mode: TriageMode): String = when (mode) {
    TriageMode.KEYWORD -> "文字判断使用本机关键词规则，不联网。可在识别设置里启用 AI。"
    else -> "分析时，文字会发送到你配置的“${mode.label}”服务。"
}

@Composable
internal fun AnalysisForm(
    text: String,
    onTextChange: (String) -> Unit,
    shown: AnalysisPreview?,
    onPreview: (AnalysisPreview?) -> Unit,
    extractor: Extractor,
    onSave: (String, List<Task>) -> Unit,
    onRepeat: (String) -> Unit,
    onDismiss: () -> Unit,
    header: @Composable () -> Unit,
) {
    val colors = UstcTheme.colors
    val type = UstcTheme.typography
    val context = LocalContext.current
    var showHistory by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(TriageService.load(context).mode) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        mode = TriageService.load(context).mode
    }
    var judging by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var readingImage by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            readingImage = true
            problem = null
            try {
                val transcription = runInterruptible(Dispatchers.IO) {
                    val model = OcrSettings.load(context).model
                    check(model.ready)
                    val jpeg = requireNotNull(OcrImages.readJpeg(context.contentResolver, uri))
                    try { VisionOcr().transcribe(model, jpeg) } catch (e: InterruptedException) { throw e }
                    catch (_: Exception) {
                        cn.edu.ustc.scheduler.feature.triage.AiRetries.draftPicture(context, jpeg, text, System.currentTimeMillis())
                        null
                    }
                }
                if (transcription == null) problem = "图片已保存，稍后自动重试。完成后在「任务与图片识别」确认添加。"
                else if (transcription.isBlank()) problem = "这张图片没有识别到文字"
                else onTextChange(listOf(text.trimEnd(), transcription).filter(String::isNotBlank).joinToString("\n"))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = "图片识别失败，请检查图片和视觉模型设置后重试"
            } finally {
                readingImage = false
            }
        }
    }
    // An AI judge can answer after the dialog has closed; that answer is dropped.
    val open = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { open[0] = false } }

    FormLayout(
        title = if (shown == null) "记录任务" else "识别到 ${shown.tasks.size} 项日程",
        onDismiss = onDismiss,
        onBack = if (shown == null) null else ({ onPreview(null) }),
    ) {
        if (shown == null) {
            header()
            OutlinedTextField(
                value = text,
                onValueChange = {
                    onTextChange(it)
                    problem = null
                },
                readOnly = judging || readingImage,
                label = { Text("要记录什么？") },
                placeholder = { Text("例如：明天下午3点前提交实验报告") },
                minLines = 4,
                maxLines = 12,
                isError = problem != null,
                supportingText = problem?.let { message -> { Text(message) } },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("extract_text"),
            )
            Text(analysisNote(mode), style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            PillButton(if (readingImage) "正在识别图片…" else "选取图片识别文字", primary = false,
                enabled = !judging && !readingImage, onClick = {
                    if (OcrSettings.load(context).model.ready) picker.launch("image/*")
                    else settings.launch(Intent(context, TriageSettingsActivity::class.java))
                })
            if (RecurrenceParser.looksRecurring(text)) {
                SurfaceCard(Modifier.padding(top = 12.dp), tone = CardTone.Notice) {
                    Text("这是重复的安排", style = type.titleMedium, color = colors.onHoneyContainer)
                    Text(
                        "记成重复任务后，每一次都会自动加进日程并提醒，不用每周再记。",
                        style = type.bodyMedium, color = colors.onHoneyContainer, modifier = Modifier.padding(top = 2.dp),
                    )
                    PillButton("记成重复任务", onClick = { onRepeat(text.trim()) }, modifier = Modifier.padding(top = 12.dp))
                }
            }
            PillButton(
                if (judging) "正在识别…" else "提取并预览",
                enabled = !judging && !readingImage,
                onClick = {
                    val raw = text.trim()
                    if (raw.isEmpty()) {
                        problem = "先输入一段文字"
                    } else {
                        judging = true
                        extractor.extract(raw) { outcome ->
                            if (open[0]) {
                                judging = false
                                if (outcome.tasks.isEmpty()) problem = outcome.problem else onPreview(AnalysisPreview(raw, outcome.tasks, outcome.existing, outcome.note))
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LinkText("识别设置", onClick = { settings.launch(Intent(context, TriageSettingsActivity::class.java)) })
                LinkText(if (showHistory) "收起记录" else "查看识别记录", onClick = { showHistory = !showHistory })
            }
            if (showHistory) TriageHistory(remember(problem) { TriageService.log(context) })
        } else {
            shown.note?.let { Text(it, style = type.bodySmall, color = colors.onSurfaceVariant) }
            shown.tasks.forEachIndexed { index, task ->
                val existing = shown.existing.getOrElse(index) { false }
                if (index > 0) HorizontalDivider(thickness = UstcDimens.hairline, color = colors.hairline)
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    Text(task.title, style = type.bodyLarge, color = if (existing) colors.onSurfaceVariant else colors.onSurface)
                    Text(
                        if (task.dueAt == 0L) "待确认截止时间" else TaskText.due(task.dueAt),
                        style = type.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    if (!task.notes.isNullOrBlank()) {
                        Text(task.notes, style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (existing) {
                        Text("日程里已经有了，不会重复保存", style = type.labelMedium, color = colors.primary, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            // Duplicates are passed along too: TaskStore skips them again under its lock and counts them.
            PillButton(
                if (shown.fresh == 0) "都已在日程里" else "保存日程",
                onClick = { onSave(shown.text, shown.tasks) },
                enabled = shown.fresh > 0,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            PillButton("返回修改", onClick = { onPreview(null) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), primary = false)
        }
    }
}
