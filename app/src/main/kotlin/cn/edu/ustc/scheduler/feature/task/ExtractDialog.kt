package cn.edu.ustc.scheduler.feature.task

import android.content.ClipboardManager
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.feature.recurring.RecurrenceParser
import cn.edu.ustc.scheduler.feature.triage.OcrImages
import cn.edu.ustc.scheduler.feature.triage.OcrSettings
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.feature.triage.ReviewDialog
import cn.edu.ustc.scheduler.feature.triage.RetryStore
import cn.edu.ustc.scheduler.feature.triage.AiRetries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
internal fun ImageScheduleForm(onDismiss: () -> Unit, header: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var model by remember { mutableStateOf(OcrSettings.load(context).model) }
    var busy by remember { mutableStateOf(false) }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewKey by rememberSaveable { mutableStateOf<String?>(null) }
    val version by RetryStore.changed.collectAsState()
    var review by remember(reviewKey) { mutableStateOf<AiRetries.Review?>(null) }
    LaunchedEffect(reviewKey, version) {
        val key = reviewKey ?: return@LaunchedEffect
        if (review == null) review = withContext(Dispatchers.IO) { AiRetries.review(context, key) }
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model = OcrSettings.load(context).model
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val selectedAt = System.currentTimeMillis()
        busy = true
        reviewKey = null
        status = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val jpeg = OcrImages.readJpeg(context.contentResolver, uri)
                        ?: return@withContext null
                    TaskStore(context).use { AiRetries.selectedPicture(context, it, jpeg, selectedAt) }
                }
                reviewKey = result?.first
                status = result?.second ?: "读不到这张图片，请重新选择"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = "图片未能导入，请重新选择"
            } finally {
                busy = false
            }
        }
    }
    FormLayout(title = "记录任务", onDismiss = onDismiss) {
        header()
        Text(
            if (model.ready) "所选图片会发给 ${model.model}。识别后可以逐项勾选要添加的日程。"
            else "先在识别设置里选一个支持读图的模型。",
            style = UstcTheme.typography.bodyMedium, color = UstcTheme.colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
        PillButton(if (busy) "正在识别图片…" else if (model.ready) "选择图片并识别" else "设置图片模型",
            enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), onClick = {
                if (model.ready) picker.launch("image/*") else settings.launch(Intent(context, TriageSettingsActivity::class.java))
            })
        status?.let {
            Text(it, modifier = Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = UstcTheme.typography.bodyMedium, color = UstcTheme.colors.onSurface)
        }
        AnalysisLinks(status) { settings.launch(Intent(context, TriageSettingsActivity::class.java)) }
    }
    review?.takeIf { it.key == reviewKey }?.let {
        ReviewDialog(it, onClose = {
            reviewKey = null
            status = "结果已保留，可在「识别设置 → 重新识别」继续选择"
        }, onResult = { message -> reviewKey = null; status = message })
    }
}

@Composable
private fun AnalysisLinks(result: String?, openSettings: () -> Unit) {
    var showHistory by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        LinkText("识别设置", onClick = openSettings)
        LinkText(if (showHistory) "收起记录" else "查看识别记录", onClick = { showHistory = !showHistory })
    }
    if (showHistory) TriageHistory(remember(result) { TriageService.log(context) })
}

@Composable
internal fun TextScheduleForm(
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
    var mode by remember { mutableStateOf(TriageService.load(context).mode) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        mode = TriageService.load(context).mode
    }
    var judging by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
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
                onValueChange = { onTextChange(it); problem = null },
                label = { Text("通知原文") },
                placeholder = { Text("输入或粘贴要提取日程的文字") },
                readOnly = judging,
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("analysis_text"),
            )
            if (text.isBlank()) {
                LinkText("粘贴通知", onClick = {
                    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                    val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                    if (pasted.isNullOrBlank()) {
                        problem = "剪贴板中没有可粘贴的文字"
                    } else {
                        onTextChange(pasted.toString())
                        problem = null
                    }
                })
            }
            Text(analysisNote(mode), style = type.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            problem?.let { Text(it, style = type.bodySmall, color = colors.onSurfaceVariant) }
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
                enabled = !judging && text.isNotBlank(),
                onClick = {
                    val raw = text.trim()
                    judging = true
                    problem = null
                    extractor.extract(raw) { outcome ->
                        if (open[0]) {
                            judging = false
                            if (outcome.tasks.isEmpty()) problem = outcome.problem
                            else onPreview(AnalysisPreview(raw, outcome.tasks, outcome.existing, outcome.note))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            AnalysisLinks(problem) { settings.launch(Intent(context, TriageSettingsActivity::class.java)) }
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
            PillButton("返回原文", onClick = { onPreview(null) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), primary = false)
        }
    }
}
