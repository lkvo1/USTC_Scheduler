package cn.edu.ustc.scheduler.feature.triage

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.edit
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import cn.edu.ustc.scheduler.triage.LlmConfig
import cn.edu.ustc.scheduler.triage.LlmProtocol
import cn.edu.ustc.scheduler.ui.components.ActionRow
import cn.edu.ustc.scheduler.ui.components.GroupedSection
import cn.edu.ustc.scheduler.ui.components.SubpageScaffold
import cn.edu.ustc.scheduler.ui.components.ToggleRow
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import org.json.JSONObject
import java.net.URI

internal enum class OcrProvider(val label: String, val protocol: LlmProtocol, val base: String = protocol.defaultBase) {
    USTC("中国科大词元计划", LlmProtocol.OPENAI, "https://api.llm.ustc.edu.cn/v1"),
    OPENAI("OpenAI / 兼容服务", LlmProtocol.OPENAI),
    ANTHROPIC("Anthropic", LlmProtocol.ANTHROPIC),
    GEMINI("Google Gemini", LlmProtocol.GEMINI),
}

internal data class OcrConfig(val enabled: Boolean, val provider: OcrProvider, val model: LlmConfig)

object OcrSettings {
    private const val MODEL_CONFIG = "ocr_model_config"
    private fun prefs(context: Context) = context.getSharedPreferences("notification_ocr", Context.MODE_PRIVATE)

    @JvmStatic fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

    @Synchronized
    internal fun load(context: Context): OcrConfig {
        val stored = SecretStore(context).get(MODEL_CONFIG)
        val values = stored.takeIf { it.isNotEmpty() }?.let { runCatching { JSONObject(it) }.getOrNull() }
        val provider = OcrProvider.entries.find { it.name == values?.optString("provider") } ?: OcrProvider.USTC
        val model = LlmConfig(provider.protocol, values?.optString("base", provider.base) ?: provider.base,
            values?.optString("model").orEmpty(), values?.optString("key").orEmpty())
        return OcrConfig(enabled(context), provider, model)
    }

    @Synchronized
    internal fun save(context: Context, config: OcrConfig) {
        // Keep endpoint and matching credentials in one encrypted value.
        val model = config.model
        val values = JSONObject().put("provider", config.provider.name).put("base", model.baseUrl.trim())
            .put("model", model.model.trim()).put("key", model.apiKey.trim())
        SecretStore(context).put(MODEL_CONFIG, values.toString())
        // The UI reports a failed disk write; the KTX edit block discards commit's result.
        @Suppress("UseKtx")
        val saved = prefs(context).edit().putBoolean("enabled", config.enabled).remove("status").commit()
        check(saved)
    }

    fun status(context: Context): String? = prefs(context).getString("status", null)
    fun report(context: Context, message: String) = prefs(context).edit { putString("status", message) }
}

class OcrSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        setContent {
            var config by remember { mutableStateOf(OcrSettings.load(this)) }
            var error by remember { mutableStateOf<String?>(null) }
            val model = config.model
            UstcTheme {
                SubpageScaffold(title = "通知图片识别", onBack = ::finish) {
                    item {
                        GroupedSection(header = "图片 OCR", footer = "开启后，符合监听范围的通知图片会发给下方服务，转录文字沿用当前的任务识别方式。关闭时仍可在记录任务中手动选图。", rows = listOf(
                            { ToggleRow("自动识别通知中的图片", config.enabled, { config = config.copy(enabled = it) }) },
                        ))
                    }
                    item {
                        GroupedSection(header = "OCR 模型服务商", rows = OcrProvider.entries.map { provider ->
                            { ChoiceRow(provider.label, "", provider == config.provider) {
                                if (provider != config.provider) config = config.copy(provider = provider, model = LlmConfig(provider.protocol, provider.base))
                            } }
                        })
                    }
                    item {
                        GroupedSection(header = "视觉模型", footer = "填写项目已授权、支持图片输入的模型名称。OCR 的服务地址和密钥独立加密保存在本机。", rows = listOf(
                            { Field("Base URL", model.baseUrl, { config = config.copy(model = model.copy(baseUrl = it)) }, keyboard = KeyboardType.Uri) },
                            { Field("模型名称", model.model, { config = config.copy(model = model.copy(model = it)) }) },
                            { Field("API Key", model.apiKey, { config = config.copy(model = model.copy(apiKey = it)) }, secret = true) },
                        ))
                    }
                    item {
                        GroupedSection(rows = listOf({ ActionRow("保存", onClick = {
                            val uri = runCatching { URI(model.baseUrl.trim()) }.getOrNull()
                            val needsModel = config.enabled || model.model.isNotBlank() || model.apiKey.isNotBlank()
                            if (needsModel && (!model.ready || uri == null || uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null)) {
                                error = "请填写有效的 HTTPS 地址、视觉模型名称和 API Key。"
                            } else if (runCatching { OcrSettings.save(this@OcrSettingsActivity, config) }.isSuccess) finish()
                            else error = "设置保存失败，请重试。"
                        }) }), footer = error ?: OcrSettings.status(this@OcrSettingsActivity))
                    }
                }
            }
        }
    }
}
