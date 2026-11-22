package cn.edu.ustc.scheduler.feature.triage

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.triage.LlmConfig
import cn.edu.ustc.scheduler.triage.LlmProtocol
import cn.edu.ustc.scheduler.triage.ModelCatalog
import cn.edu.ustc.scheduler.triage.TriageApiException
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.NavigationRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.net.URI

internal const val TOKEN_PLAN_BASE = "https://api.llm.ustc.edu.cn/v1"

private enum class ModelSource(val label: String, val wire: LlmProtocol, val base: String) {
    USTC("科大词元计划", LlmProtocol.OPENAI, TOKEN_PLAN_BASE),
    OPENAI("OpenAI", LlmProtocol.OPENAI, LlmProtocol.OPENAI.defaultBase),
    ANTHROPIC("Anthropic", LlmProtocol.ANTHROPIC, LlmProtocol.ANTHROPIC.defaultBase),
    GEMINI("Google Gemini", LlmProtocol.GEMINI, LlmProtocol.GEMINI.defaultBase),
    CUSTOM("自定义服务商", LlmProtocol.OPENAI, "");

    companion object {
        fun of(config: LlmConfig) = if (config.baseUrl.isBlank()) USTC else entries.firstOrNull {
            it.base == config.baseUrl.trimEnd('/') && it.wire == config.protocol
        } ?: CUSTOM
    }
}

internal fun validModelAddress(value: String): Boolean = runCatching {
    val uri = URI(value.trim())
    uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null
}.getOrDefault(false)

@Composable
internal fun ModelEditor(title: String, model: LlmConfig, change: (LlmConfig) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(ModelSource.of(model)) }
    var sources by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf<List<String>>(emptyList()) }
    var showing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }

    fun edit(next: LlmConfig) {
        generation++
        choices = emptyList()
        status = null
        showing = false
        busy = false
        change(next)
    }
    fun connect(account: LlmConfig) {
        val revision = ++generation
        busy = true
        choices = emptyList()
        status = null
        scope.launch {
            try {
                val list = runInterruptible(Dispatchers.IO) { ModelCatalog().list(account) }
                if (revision == generation) {
                    choices = list
                    showing = list.isNotEmpty()
                    status = if (list.isEmpty()) "已连接，此密钥没有可用模型。" else "已连接，可用模型 ${list.size} 个。"
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (revision == generation) status = when ((e as? TriageApiException)?.status) {
                    401, 403 -> "密钥已被拒绝，请检查授权。"
                    404, 405 -> "服务未提供模型列表，请手动填入模型名。"
                    else -> if (source == ModelSource.USTC) "连接失败，请检查密钥和校园网或 iWAN。"
                    else "连接失败，请检查地址、网络和密钥。"
                }
            } finally { if (revision == generation) busy = false }
        }
    }

    val portal = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val key = result.data?.getStringExtra(TokenPlanActivity.KEY)
        if (result.resultCode == Activity.RESULT_OK && key != null && source == ModelSource.USTC) {
            val next = model.copy(baseUrl = TOKEN_PLAN_BASE, protocol = LlmProtocol.OPENAI, apiKey = key)
            edit(next)
            connect(next)
        }
    }
    GroupedSection(header = title, footer = status, rows = buildList<@Composable () -> Unit> {
        add { Box {
            NavigationRow("接口协议与服务商", value = source.label, onClick = { sources = true })
            DropdownMenu(expanded = sources, onDismissRequest = { sources = false }) {
                ModelSource.entries.forEach { entry ->
                    DropdownMenuItem(text = { Text(entry.label) }, onClick = {
                        sources = false
                        if (entry != source) { source = entry; edit(LlmConfig(entry.wire, entry.base)) }
                    })
                }
            }
        } }
        if (source == ModelSource.CUSTOM) {
            add { var menu by remember { mutableStateOf(false) }
                Box {
                    NavigationRow("兼容协议", value = model.protocol.label, onClick = { menu = true })
                    DropdownMenu(menu, { menu = false }) {
                        LlmProtocol.entries.forEach { wire -> DropdownMenuItem(text = { Text(wire.label) }, onClick = {
                            menu = false
                            if (wire != model.protocol) edit(LlmConfig(wire, model.baseUrl))
                        }) }
                    }
                }
            }
            add { Field("服务地址", model.baseUrl, { url -> edit(model.copy(baseUrl = url, apiKey = "", model = "")) },
                placeholder = "https://…", keyboard = KeyboardType.Uri) }
        }
        if (source == ModelSource.USTC) add { ActionRow("导入词元计划密钥", onClick = { portal.launch(Intent(context, TokenPlanActivity::class.java)) }) }
        add { Field("API Key", model.apiKey, { edit(model.copy(baseUrl = model.baseUrl.ifBlank { source.base }, apiKey = it)) }, secret = true) }
        add { ActionRow(if (busy) "正在连接…" else "获取可用模型", enabled = !busy && model.apiKey.isNotBlank() && validModelAddress(model.baseUrl),
            onClick = { connect(model) }) }
        if (choices.isNotEmpty()) add { NavigationRow("可用模型", value = model.model.ifBlank { "选择模型" }, onClick = { showing = true }) }
        add { Field("模型名称", model.model, { change(model.copy(baseUrl = model.baseUrl.ifBlank { source.base }, model = it)) },
            placeholder = "服务商提供的模型 ID") }
    })
    if (showing) {
        var query by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { showing = false }, title = { Text("选择可用模型") }, text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("搜索模型") }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(choices.filter { it.contains(query.trim(), true) }, key = { it }) { id ->
                        ChoiceRow(id, "", model.model == id) { change(model.copy(model = id)); showing = false }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { showing = false }) { Text("关闭") } })
    }
}
