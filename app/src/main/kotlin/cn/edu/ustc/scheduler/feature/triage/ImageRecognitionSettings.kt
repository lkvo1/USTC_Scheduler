package cn.edu.ustc.scheduler.feature.triage

import android.content.Context
import androidx.core.content.edit
import cn.edu.ustc.scheduler.triage.LlmConfig
import cn.edu.ustc.scheduler.triage.LlmProtocol
import org.json.JSONObject

internal data class ImageSettings(val enabled: Boolean, val model: LlmConfig)

/** Old keys are also read on upgrade. New installations share the text model by default. */
object OcrSettings {
    private const val MODEL = "ocr_model_config"
    private fun prefs(context: Context) = context.getSharedPreferences("notification_ocr", Context.MODE_PRIVATE)
    @JvmStatic fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

    internal fun legacyModel(context: Context): LlmConfig? {
        val raw = SecretStore(context).get(MODEL)
        if (raw.isBlank()) return null
        return runCatching {
            val json = JSONObject(raw)
            val wire = when (json.optString("provider")) {
                "ANTHROPIC" -> LlmProtocol.ANTHROPIC
                "GEMINI" -> LlmProtocol.GEMINI
                else -> LlmProtocol.OPENAI
            }
            LlmConfig(wire, json.optString("base"), json.optString("model"), json.optString("key")).takeIf { it.ready }
        }.getOrNull()
    }

    fun override(context: Context, primary: LlmConfig): LlmConfig? {
        val separate = prefs(context).getBoolean("separate_model", false)
        return legacyModel(context)?.takeIf { separate || (!prefs(context).contains("separate_model") && it != primary) }
    }

    internal fun load(context: Context): ImageSettings {
        val primary = TriageService.load(context).llm
        return ImageSettings(enabled(context), override(context, primary) ?: primary)
    }

    @Suppress("UseKtx")
    fun save(context: Context, enabled: Boolean, separate: LlmConfig?) {
        val json = separate?.let { JSONObject().put("provider", it.protocol.name).put("base", it.baseUrl.trim())
            .put("model", it.model.trim()).put("key", it.apiKey.trim()).toString() }.orEmpty()
        SecretStore(context).put(MODEL, json)
        check(prefs(context).edit().putBoolean("enabled", enabled).putBoolean("separate_model", separate != null).remove("status").commit())
    }

    fun status(context: Context): String? = prefs(context).getString("status", null)
    fun report(context: Context, message: String) = prefs(context).edit { putString("status", message) }
}
