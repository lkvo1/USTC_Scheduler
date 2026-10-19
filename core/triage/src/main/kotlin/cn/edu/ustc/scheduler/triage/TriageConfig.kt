package cn.edu.ustc.scheduler.triage

import cn.edu.ustc.scheduler.RuleParser

/** How a notification is judged to be a task. */
enum class TriageMode(val label: String) {
    KEYWORD("关键词规则"),
    LLM("AI 接口"),
    JEV("Jev 判断模型"),
}

/** Mode 1: user-editable keyword lists and date regexes on top of RuleParser. */
data class KeywordConfig(
    val triggers: List<String> = RuleParser.DEFAULT_TRIGGERS.toList(),
    val excludes: List<String> = RuleParser.DEFAULT_EXCLUDES.toList(),
    /** Extra date formats (Java regex), one per entry. */
    val dateRegexes: List<String> = emptyList(),
    /** Only import segments with a date; the main defence against chat noise. */
    val requireDate: Boolean = true,
)

/** Wire protocols for mode 2. */
enum class LlmProtocol(val label: String, val defaultBase: String, val modelHint: String) {
    OPENAI("OpenAI 兼容（Chat Completions）", "https://api.openai.com/v1", "如 gpt-4o-mini、deepseek-chat、qwen-plus"),
    ANTHROPIC("Anthropic（Messages）", "https://api.anthropic.com", "Anthropic 模型名"),
    GEMINI("Google Gemini（generateContent）", "https://generativelanguage.googleapis.com", "如 gemini-2.0-flash"),
}

/** Mode 2: any chat model reached over one of [LlmProtocol]. */
data class LlmConfig(
    val protocol: LlmProtocol = LlmProtocol.OPENAI,
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
) {
    val ready: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank() && apiKey.isNotBlank()
}

/**
 * Mode 3 providers, copied from Jev Chat Jarvis (cn/app/.../core/Prefs.kt): OpenRouter speaks
 * `/alpha/decisions`; TypeSafe and the TypeSafe-compatible gateways speak `/v1/systemone`.
 * Request and response bodies are the same on both paths.
 */
enum class JevProvider(val label: String, val defaultBase: String, val path: String, val defaultModel: String) {
    OPENROUTER("OpenRouter", "https://openrouter.ai/api", "/alpha/decisions", "typesafe/jev-1.13"),
    BOCHA("博查 Jev（限时免费）", "https://jev.bocha.cn", "/v1/systemone", "bocha-jev-v1"),
    TYPESAFE("TypeSafe 官方", "https://api.typesafe.ai", "/v1/systemone", "jev-latest"),
    VERCEL("Vercel AI Gateway", "https://ai-gateway.vercel.sh/typesafe", "/v1/systemone", "typesafe-ai/jev"),
    ZEN("OpenCode Zen", "https://opencode.ai/zen", "/v1/systemone", "jev-1.13"),
    CUSTOM("自定义（填完整地址）", "", "", ""),
}

data class JevConfig(
    val provider: JevProvider = JevProvider.OPENROUTER,
    /** Blank means the provider's preset. For CUSTOM it is the full POST URL. */
    val baseUrl: String = "",
    /** Blank means the provider's preset. */
    val model: String = "",
    val apiKey: String = "",
    /** Minimum probability for "this is a task". */
    val threshold: Double = 0.5,
) {
    fun endpoint(): String = when (provider) {
        JevProvider.CUSTOM -> baseUrl.trim()
        else -> baseUrl.trim().ifBlank { provider.defaultBase }.trimEnd('/') + provider.path
    }

    fun effectiveModel(): String = model.trim().ifBlank { provider.defaultModel }

    val ready: Boolean get() = apiKey.isNotBlank() && endpoint().isNotBlank() && effectiveModel().isNotBlank()
}

data class TriageConfig(
    val mode: TriageMode = TriageMode.KEYWORD,
    val keyword: KeywordConfig = KeywordConfig(),
    val llm: LlmConfig = LlmConfig(),
    val jev: JevConfig = JevConfig(),
    /**
     * Cloud modes only see notifications that contain a date or an action word. The settings page
     * shows the inverse, “所有通知都交给 AI 判断”.
     */
    val prefilter: Boolean = true,
    /** When a cloud call fails, decide with the keyword rules instead of dropping the notification. */
    val fallbackToKeywords: Boolean = true,
    /** Monday of teaching week 1 from the campus sync, so “第8周周三” resolves; null when unknown. */
    val firstTeachingMonday: java.time.LocalDate? = null,
) {
    /**
     * The same mode, model and fallback for text the user pasted or shared on purpose: the cloud
     * judge always sees it (no prefilter), and an action without a date is kept as “待确认”.
     */
    fun forPastedText(): TriageConfig = copy(prefilter = false, keyword = keyword.copy(requireDate = false))
}
