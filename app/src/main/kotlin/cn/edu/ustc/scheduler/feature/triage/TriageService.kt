package cn.edu.ustc.scheduler.feature.triage

import android.content.Context
import androidx.core.content.edit
import cn.edu.ustc.scheduler.feature.campus.CampusRepository
import cn.edu.ustc.scheduler.triage.JevConfig
import cn.edu.ustc.scheduler.triage.JevProvider
import cn.edu.ustc.scheduler.triage.KeywordConfig
import cn.edu.ustc.scheduler.triage.LlmConfig
import cn.edu.ustc.scheduler.triage.LlmProtocol
import cn.edu.ustc.scheduler.triage.TriageConfig
import cn.edu.ustc.scheduler.triage.TriageEngine
import cn.edu.ustc.scheduler.triage.TriageMode
import cn.edu.ustc.scheduler.triage.TriageResult
import org.json.JSONArray
import org.json.JSONObject

/** One past decision, kept so the settings page can show why a notification was (not) imported. */
data class TriageLogEntry(val at: Long, val source: String, val mode: String, val isTask: Boolean, val count: Int, val explanation: String, val waiting: Boolean = false)

/**
 * Notification triage settings and the entry point the listener calls. Non-secret settings
 * live in SharedPreferences("triage"); API keys in [SecretStore].
 */
object TriageService {
    private const val FILE = "triage"
    private const val LOG_SIZE = 30
    private val engine = TriageEngine(jevHttp = cn.edu.ustc.scheduler.triage.JsonHttp())

    @Synchronized fun load(context: Context): TriageConfig {
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val secrets = SecretStore(context)
        val defaults = KeywordConfig()
        return TriageConfig(
            mode = enumOr(p.getString("mode", null), TriageMode.KEYWORD),
            keyword = KeywordConfig(
                triggers = p.getString("triggers", null)?.let(::lines) ?: defaults.triggers,
                excludes = p.getString("excludes", null)?.let(::lines) ?: defaults.excludes,
                dateRegexes = p.getString("date_regexes", null)?.let(::regexLines) ?: defaults.dateRegexes,
                requireDate = p.getBoolean("require_date", defaults.requireDate),
            ),
            llm = LlmConfig(
                protocol = enumOr(p.getString("llm_protocol", null), LlmProtocol.OPENAI),
                baseUrl = p.getString("llm_base", "").orEmpty(),
                model = p.getString("llm_model", "").orEmpty(),
                apiKey = secrets.get(SecretStore.LLM_KEY),
            ).let { primary ->
                if (primary.baseUrl.isBlank() && primary.apiKey.isBlank() && primary.model.isBlank() && !p.contains("shared_model_saved"))
                    OcrSettings.legacyModel(context) ?: primary else primary
            },
            jev = JevConfig(
                provider = enumOr(p.getString("jev_provider", null), JevProvider.OPENROUTER),
                baseUrl = p.getString("jev_base", "").orEmpty(),
                model = p.getString("jev_model", "").orEmpty(),
                apiKey = secrets.get(SecretStore.JEV_KEY),
                threshold = p.getFloat("jev_threshold", 0.5f).toDouble(),
            ),
            prefilter = p.getBoolean("prefilter", true),
            fallbackToKeywords = p.getBoolean("fallback", true),
            firstTeachingMonday = CampusRepository.load(context).snapshot?.semester?.firstMonday,
        )
    }

    /** Written synchronously: the listener may run in a fresh process right after this. */
    @Synchronized fun save(context: Context, config: TriageConfig) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) {
            putString("mode", config.mode.name)
            putString("triggers", config.keyword.triggers.joinToString("\n"))
            putString("excludes", config.keyword.excludes.joinToString("\n"))
            putString("date_regexes", config.keyword.dateRegexes.joinToString("\n"))
            putBoolean("require_date", config.keyword.requireDate)
            putString("jev_provider", config.jev.provider.name)
            putString("jev_base", config.jev.baseUrl.trim())
            putString("jev_model", config.jev.model.trim())
            putFloat("jev_threshold", config.jev.threshold.toFloat())
            putBoolean("prefilter", config.prefilter)
            putBoolean("fallback", config.fallbackToKeywords)
        }
        saveTextModel(context, config.llm)
        SecretStore(context).put(SecretStore.JEV_KEY, config.jev.apiKey)
    }

    @Suppress("ApplySharedPref", "UseKtx")
    @Synchronized fun saveTextModel(context: Context, model: LlmConfig) {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val secrets = SecretStore(context)
        val base = model.baseUrl.trim()
        // If the process stops between the two writes, a different endpoint must not inherit the old secret.
        if (base != prefs.getString("llm_base", "") || model.protocol.name != prefs.getString("llm_protocol", LlmProtocol.OPENAI.name))
            secrets.put(SecretStore.LLM_KEY, "")
        check(prefs.edit().putBoolean("shared_model_saved", true)
            .putString("llm_protocol", model.protocol.name).putString("llm_base", base)
            .putString("llm_model", model.model.trim()).commit()) { "无法保存接口设置" }
        secrets.put(SecretStore.LLM_KEY, model.apiKey)
    }

    /** Judges one notification with the saved settings and records the outcome. Runs on a worker thread. */
    @JvmStatic
    @JvmOverloads
    fun judge(context: Context, text: String, source: String, receivedAt: Long, hasRepeatDate: Boolean = false, requireAi: Boolean = false, retry: Boolean = false): TriageResult {
        val settings = load(context)
        check(!requireAi || settings.mode == TriageMode.LLM) { "等待启用 AI 识别" }
        val saved = if (retry && requireAi) settings.copy(prefilter = false) else settings
        // A parsed weekday pattern already supplies the date required by the keyword filter.
        val config = if (hasRepeatDate) saved.copy(keyword = saved.keyword.copy(requireDate = false)) else saved
        val result = engine.judge(config, text, source, receivedAt)
        record(context, source, result)
        return result
    }

    /**
     * Text entered or shared into the task recorder, judged with the saved settings as
     * [TriageConfig.forPastedText] adjusts them, and recorded like a notification. Blocking.
     */
    @JvmStatic
    @JvmOverloads
    fun judgePasted(context: Context, text: String, source: String, at: Long = System.currentTimeMillis(), requireAi: Boolean = false): TriageResult {
        val config = load(context).forPastedText()
        check(!requireAi || config.mode == TriageMode.LLM) { "等待启用 AI 识别" }
        val result = engine.judge(config, text, source, at)
        record(context, source, result)
        return result
    }

    /** Same as [judge] but with unsaved settings and nothing recorded, for the "试一试" box. */
    fun preview(config: TriageConfig, text: String, source: String): TriageResult =
        engine.judge(config, text, source, System.currentTimeMillis())

    /** Short label for the settings row, e.g. "关键词规则" or "Jev 判断模型 · OpenRouter". */
    @JvmStatic
    fun summary(context: Context): String {
        val config = load(context)
        return when (config.mode) {
            TriageMode.KEYWORD -> config.mode.label
            TriageMode.LLM -> config.mode.label + if (config.llm.ready) " · " + config.llm.model else " · 未配置"
            TriageMode.JEV -> config.mode.label + if (config.jev.ready) " · " + config.jev.provider.label else " · 未配置"
        }
    }

    fun log(context: Context): List<TriageLogEntry> {
        val raw = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("log", null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                TriageLogEntry(o.getLong("at"), o.optString("source"), o.optString("mode"), o.optBoolean("task"), o.optInt("count"), o.optString("why"), o.optBoolean("waiting"))
            }
        }.getOrDefault(emptyList())
    }

    fun clearLog(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) { remove("log") }

    /** Keeps the source label, mode and explanation only; the notification text is never stored here. */
    @Synchronized
    internal fun record(context: Context, source: String, result: TriageResult) {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val entries = JSONArray().put(
            JSONObject().put("at", System.currentTimeMillis()).put("source", source.take(80)).put("mode", result.decidedBy.label)
                .put("waiting", result.needsAiRetry).put("task", result.isTask).put("count", result.tasks.size).put("why", result.explanation.take(200)),
        )
        val old = runCatching { JSONArray(prefs.getString("log", "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until minOf(old.length(), LOG_SIZE - 1)) entries.put(old.get(i))
        prefs.edit { putString("log", entries.toString()) }
    }

    /** Word lists accept newlines or commas as separators. */
    fun lines(value: String): List<String> = value.split('\n', ',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }

    /** Regexes may contain commas (`\d{1,2}`), so only newlines separate them. */
    fun regexLines(value: String): List<String> = value.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: default
}
