package cn.edu.ustc.scheduler.feature.watch

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import cn.edu.ustc.scheduler.feature.triage.TriageService
import cn.edu.ustc.scheduler.feature.triage.TriageSettingsActivity
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.Feedback
import cn.edu.ustc.scheduler.ui.components.FilterChips
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.NavigationRow
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.text.DateFormat
import java.util.Date

class PageWatchActivity : ComponentActivity() {
    private var watches by mutableStateOf(emptyList<Watch>())
    private var model by mutableStateOf("")
    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key.startsWith("watch/")) watches = PageSubscriptions.all(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        setContent { UstcTheme { Screen() } }
    }

    override fun onStart() {
        super.onStart()
        PageSubscriptions.prefs(this).registerOnSharedPreferenceChangeListener(changes)
        watches = PageSubscriptions.all(this)
        val llm = TriageService.load(this).llm
        model = if (llm.ready) llm.model else "待配置"
    }

    override fun onStop() {
        PageSubscriptions.prefs(this).unregisterOnSharedPreferenceChangeListener(changes)
        super.onStop()
    }

    private fun checkNow(watch: Watch) {
        val app = applicationContext
        PageChecks.workers.execute { PageChecks.run(app, watch.id) }
    }

    @Composable
    private fun Screen() {
        var editing by rememberSaveable { mutableStateOf<Int?>(null) }
        var deleting by rememberSaveable { mutableStateOf<Int?>(null) }
        SubpageScaffold(title = "课程与活动主页", onBack = ::finish) {
            item {
                GroupedSection(rows = listOf(
                    { ActionRow("添加监听主页", onClick = { editing = 0 }) },
                    { NavigationRow("网页识别模型", value = model, onClick = {
                        startActivity(Intent(this@PageWatchActivity, TriageSettingsActivity::class.java)
                            .putExtra(TriageSettingsActivity.MODEL_ONLY, true))
                    }) },
                ), footer = "首次读取记录当前页面。之后将新增或修改的文字及相邻上下文发送给所选模型，识别出的日程自动加入。后台检查时间由 Android 安排。")
            }
            watches.forEach { watch ->
                item(key = watch.id) {
                    val time = if (watch.checkedAt > 0) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(watch.checkedAt)) + " · " else ""
                    val status = if (watch.jobFailed) "系统未能安排后台监听，可手动检查或重新启用。\n" else ""
                    GroupedSection(header = watch.name, footer = status + time + watch.status, rows = listOf(
                        { NavigationRow("主页设置", subtitle = watch.url, value = if (watch.enabled) frequency(watch.hours) else "已暂停",
                            onClick = { editing = watch.id }) },
                        { ActionRow("立即检查", enabled = watch.enabled, onClick = { checkNow(watch); Feedback.show("已安排读取") }) },
                    ))
                }
            }
        }
        editing?.let { id ->
            val old = watches.find { it.id == id }
            if (id == 0 || old != null) {
                Editor(old, close = { editing = null }, remove = { deleting = id }, save = { name, url, hours, enabled ->
                    val watch = PageSubscriptions.save(this, old, name, url, hours, enabled)
                    PageJobs.schedule(this, watch.id)
                    if (watch.enabled && (old == null || old.url != watch.url || !old.enabled)) checkNow(watch)
                    editing = null
                })
            }
        }
        deleting?.let { id ->
            val watch = watches.find { it.id == id } ?: return@let
            AlertDialog(onDismissRequest = { deleting = null }, title = { Text("移除监听主页？") },
                text = { Text("停止检查“${watch.name}”。已添加的日程仍可在日程页查看。") },
                confirmButton = { TextButton(onClick = {
                    runCatching { PageSubscriptions.delete(this, id) }.onSuccess {
                        PageJobs.schedule(this, id)
                        deleting = null
                        editing = null
                    }.onFailure { Feedback.show("移除失败，请重试") }
                }) { Text("移除", color = UstcTheme.colors.urgent) } },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
        }
    }
}

private fun frequency(hours: Int) = when (hours) { 1 -> "每小时"; 24 -> "每天"; else -> "每 $hours 小时" }

@Composable
private fun Editor(old: Watch?, close: () -> Unit, remove: () -> Unit, save: (String, String, Int, Boolean) -> Unit) {
    var name by rememberSaveable(old?.id) { mutableStateOf(old?.name.orEmpty()) }
    var url by rememberSaveable(old?.id) { mutableStateOf(old?.url.orEmpty()) }
    var hours by rememberSaveable(old?.id) { mutableIntStateOf(old?.hours ?: 24) }
    var enabled by rememberSaveable(old?.id) { mutableStateOf(old?.enabled ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = close, title = { Text(if (old == null) "添加监听主页" else "主页设置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(url, { url = it; error = null }, label = { Text("HTTPS 网址") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                Text("选择可直接打开、正文在网页中显示的课程或活动主页。", style = UstcTheme.typography.bodySmall)
                Text("检查频率", style = UstcTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                FilterChips(PageSubscriptions.intervals.map(::frequency), PageSubscriptions.intervals.indexOf(hours),
                    { hours = PageSubscriptions.intervals[it] })
                ToggleRow("启用监听", enabled, { enabled = it })
                if (old != null) TextButton(onClick = remove) { Text("移除主页", color = UstcTheme.colors.urgent) }
                error?.let { Text(it, color = UstcTheme.colors.urgent) }
            }
        }, confirmButton = { TextButton(onClick = {
            runCatching { save(name, url, hours, enabled) }.onFailure { error = it.message ?: "保存失败" }
        }) { Text("保存") } }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
