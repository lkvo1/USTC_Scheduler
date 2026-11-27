package cn.edu.ustc.scheduler.triage

import cn.edu.ustc.scheduler.RuleParser
import cn.edu.ustc.scheduler.Task
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** What a judge decided about one notification. [explanation] is short Chinese for the UI. */
data class TriageResult(
    val tasks: List<Task>,
    val decidedBy: TriageMode,
    val isTask: Boolean,
    val explanation: String,
    val error: String? = null,
    val fallback: Boolean = false,
    val skippedByPrefilter: Boolean = false,
) {
    val needsAiRetry: Boolean get() = decidedBy == TriageMode.LLM && error != null
}

/** Mode 1. */
object KeywordJudge {
    /** Regexes that do not compile, with the compiler's reason, for the settings screen. */
    fun invalidRegexes(regexes: List<String>): List<String> = regexes.filter { it.isNotBlank() }.mapNotNull { regex ->
        try {
            Pattern.compile(regex)
            null
        } catch (e: PatternSyntaxException) {
            "$regex：${e.description}"
        }
    }

    fun options(config: KeywordConfig, firstTeachingMonday: LocalDate? = null): RuleParser.Options = RuleParser.Options().apply {
        this.firstTeachingMonday = firstTeachingMonday
        // An emptied list falls back to the built-in one rather than matching nothing or everything.
        trigger = RuleParser.wordPattern(config.triggers)
        exclude = RuleParser.wordPattern(config.excludes)
        extraDates = config.dateRegexes.filter { it.isNotBlank() }
            .mapNotNull { runCatching { Pattern.compile(it) }.getOrNull() }.toMutableList()
        requireDate = config.requireDate
    }

    fun judge(config: KeywordConfig, text: String, source: String, now: Long, firstTeachingMonday: LocalDate? = null): TriageResult {
        val tasks = RuleParser.extract(text, source, now, options(config, firstTeachingMonday))
        val explanation = when {
            tasks.isNotEmpty() -> "关键词规则识别出 ${tasks.size} 项任务"
            config.requireDate -> "没有同时出现任务关键词和日期"
            else -> "没有任务关键词"
        }
        return TriageResult(tasks, TriageMode.KEYWORD, tasks.isNotEmpty(), explanation)
    }
}

/** Mode 2: a chat model asked with a fixed prompt, answering in JSON. */
class LlmJudge(private val http: JsonHttp, private val zone: ZoneId = ZoneId.systemDefault()) {

    fun judge(config: LlmConfig, text: String, source: String, now: Long, firstTeachingMonday: LocalDate? = null): TriageResult {
        val prompt = prompt(text, source, now, firstTeachingMonday)
        val (url, headers, body) = request(config, prompt)
        val response = http.post(url, headers, body, ROUTE)
        val content = content(config.protocol, response)
        return parse(content, text, source, now)
    }

    fun prompt(text: String, source: String, now: Long, firstTeachingMonday: LocalDate? = null): String {
        val time = Instant.ofEpochMilli(now).atZone(zone)
        val weekday = time.format(DateTimeFormatter.ofPattern("EEEE", Locale.CHINA))
        return buildString {
            append(FIXED_PROMPT).append("。\n")
            append("当前时间：").append(time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))).append("（").append(weekday).append("）。")
            append("“明天”“下周一”等相对日期按当前时间换算。")
            if (firstTeachingMonday != null) append("本学期第 1 教学周从 ").append(firstTeachingMonday).append("（周一）开始，“第 N 周周 X”按此换算。")
            append('\n')
            append("只有需要读者去做、去参加或在截止前完成的事才算任务；闲聊、感谢、提问、已经结束或取消的事都不算。\n")
            append("只输出一个 JSON 对象，不要输出其他文字，格式：\n")
            append("{\"is_task\": true 或 false, \"tasks\": [{\"title\": \"不超过 30 字的标题\", \"due\": \"yyyy-MM-dd HH:mm，只有日期时写 yyyy-MM-dd，没有日期写 null\", ")
            append("\"priority\": \"high、normal 或 low\", \"notes\": \"地点、要求等补充，可为空\"}]}\n")
            append("is_task 为 false 时 tasks 为空数组。\n")
            append("通知来源：").append(source.ifBlank { "未知" }).append('\n')
            append("通知内容：\n").append(text.take(MAX_TEXT))
        }
    }

    /**
     * Free-text answer to [prompt] under [system], for callers outside triage (the wellbeing
     * module's task breakdown). Same protocols, HTTPS rules and retries as [judge].
     */
    fun ask(config: LlmConfig, system: String, prompt: String): String {
        val (url, headers, body) = request(config, prompt, system)
        return content(config.protocol, http.post(url, headers, body, ROUTE))
    }

    fun request(config: LlmConfig, prompt: String, system: String = SYSTEM): Triple<String, Map<String, String>, JSONObject> {
        val base = config.baseUrl.trim().ifBlank { config.protocol.defaultBase }.trimEnd('/')
        val key = config.apiKey.trim()
        return when (config.protocol) {
            LlmProtocol.OPENAI -> Triple(
                if (base.endsWith("/chat/completions")) base else "$base/chat/completions",
                mapOf("Authorization" to "Bearer $key") + attribution(base),
                JSONObject().put("model", config.model.trim()).put("temperature", 0)
                    .put("messages", JSONArray().put(message("system", system)).put(message("user", prompt))),
            )
            LlmProtocol.ANTHROPIC -> Triple(
                when {
                    base.endsWith("/messages") -> base
                    base.endsWith("/v1") -> "$base/messages"
                    else -> "$base/v1/messages"
                },
                mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"),
                JSONObject().put("model", config.model.trim()).put("max_tokens", 800).put("system", system)
                    .put("messages", JSONArray().put(message("user", prompt))),
            )
            LlmProtocol.GEMINI -> Triple(
                if (base.contains(":generateContent")) base
                else (if (base.endsWith("/v1beta") || base.endsWith("/v1")) base else "$base/v1beta") + "/models/${config.model.trim()}:generateContent",
                mapOf("x-goog-api-key" to key),
                JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                    .put("generationConfig", JSONObject().put("temperature", 0)),
            )
        }
    }

    /** The model's reply text from each protocol's response shape. */
    fun content(protocol: LlmProtocol, response: JSONObject): String {
        val text = when (protocol) {
            LlmProtocol.OPENAI -> response.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.let { message ->
                message.optJSONArray("content")?.let { parts -> (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() } }
                    ?: message.optString("content")
            }
            LlmProtocol.ANTHROPIC -> response.optJSONArray("content")?.let { parts ->
                (0 until parts.length()).mapNotNull { parts.optJSONObject(it) }.filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
            }
            LlmProtocol.GEMINI -> response.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.let { parts ->
                (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }
            }
        }
        return text?.takeIf { it.isNotBlank() } ?: throw TriageApiException(ROUTE, 200, "模型没有返回文字")
    }

    /** Reads the JSON answer, tolerating code fences or text around it. */
    fun parse(content: String, text: String, source: String, now: Long, imageInput: Boolean = false): TriageResult {
        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        if (start < 0 || end <= start) throw TriageApiException(ROUTE, 200, "模型没有按 JSON 格式回答")
        val answer = runCatching { JSONObject(content.substring(start, end + 1)) }
            .getOrElse { throw TriageApiException(ROUTE, 200, "模型返回的 JSON 无法解析") }
        val isTask = when (val value = answer.opt("is_task")) {
            is Boolean -> value
            is String -> when (value.trim().lowercase(Locale.ROOT)) {
                "true", "是" -> true
                "false", "否" -> false
                else -> null
            }
            else -> null
        } ?: throw TriageApiException(ROUTE, 200, "模型没有返回有效的任务判断")
        val rows = answer.optJSONArray("tasks")
        // A selected image is saved without review. An incomplete batch must stay retryable.
        if (imageInput && (rows == null || isTask != (rows.length() > 0) || rows.length() > 100 ||
                (0 until rows.length()).any { (rows.optJSONObject(it)?.opt("title") as? String).isNullOrBlank() })) {
            throw TriageApiException(ROUTE, 200, "图片日程列表不完整")
        }
        val items = rows ?: JSONArray()
        val tasks = if (!isTask) emptyList() else (0 until items.length()).mapNotNull { items.optJSONObject(it) }.mapNotNull { item ->
            val title = item.optString("title").trim().take(60)
            if (title.isEmpty()) return@mapNotNull null
            val (dueAt, dueNote) = due(item.opt("due"))
            Task().apply {
                createdAt = now
                this.source = source.ifBlank { "文本导入" }
                originalText = text
                this.title = title
                this.dueAt = dueAt
                if (imageInput) {
                    originalText = (item.opt("evidence") as? String).orEmpty().trim().take(500)
                    eventLocation = (item.opt("location") as? String).orEmpty().trim().take(200)
                    val minutes = item.optLong("duration_minutes", 0L)
                    if (dueAt > 0 && dueNote == null && minutes in 1L..1440L) eventDurationMillis = minutes * 60_000L
                }
                notes = listOfNotNull("AI 识别", dueNote, item.optString("notes").trim().takeIf { it.isNotEmpty() && it != "null" })
                    .joinToString("；")
                priority = when (item.optString("priority").lowercase(Locale.ROOT)) {
                    "high" -> 1
                    "low" -> 3
                    else -> 2
                }
            }
        }.take(if (imageInput) 100 else 20)
        if (isTask && tasks.isEmpty()) throw TriageApiException(ROUTE, 200, "模型判断是任务，但没有返回可用标题")
        val explanation = if (isTask) "AI 识别出 ${tasks.size} 项任务" else "AI 判断不是任务"
        return TriageResult(tasks, TriageMode.LLM, isTask, explanation)
    }

    private fun due(value: Any?): Pair<Long, String?> {
        val raw = (value as? String)?.trim().orEmpty()
        if (raw.isEmpty() || raw.equals("null", true)) return 0L to "AI 没有给出日期，请确认"
        runCatching { LocalDateTime.parse(raw.replace('T', ' ').take(16), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull()?.let {
            return it.atZone(zone).toInstant().toEpochMilli() to null
        }
        runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()?.let {
            return it.atTime(LocalTime.of(23, 59)).atZone(zone).toInstant().toEpochMilli() to "AI 只给出日期，暂按 23:59"
        }
        return 0L to "AI 给出的日期“${raw.take(20)}”无法识别，请确认"
    }

    private fun message(role: String, content: String) = JSONObject().put("role", role).put("content", content)

    companion object {
        /** The fixed instruction the user asked for; the rest of the prompt only pins the output format. */
        const val FIXED_PROMPT = "判断该通知是否是任务日程，并提取"
        const val SYSTEM = "你是大学生的日程助手，负责从群通知里识别需要处理的任务。只输出 JSON。"
        const val ROUTE = "AI 接口"
        private const val MAX_TEXT = 4000

        fun attribution(url: String): Map<String, String> =
            if (url.contains("openrouter.ai", ignoreCase = true)) mapOf("HTTP-Referer" to "https://ustc-scheduler.local", "X-Title" to "USTC Scheduler") else emptyMap()
    }
}

/**
 * Mode 3: the Jev decision model (OpenRouter Decisions API or a TypeSafe-compatible gateway).
 * Jev answers questions with probabilities but writes no text, so RuleParser extracts title and
 * date while Jev decides whether it is a task, its category and its urgency. Question wording
 * follows docs/third party techniques/jev-decision-model.md (English instructions, Chinese state).
 */
class JevJudge(private val http: JsonHttp, private val zone: ZoneId = ZoneId.systemDefault()) {

    fun judge(config: JevConfig, text: String, source: String, now: Long, firstTeachingMonday: LocalDate? = null): TriageResult {
        val candidates = RuleParser.extract(text, source, now, RuleParser.Options().apply {
            skipActionGate = true
            this.firstTeachingMonday = firstTeachingMonday
        })
        val body = JSONObject()
            .put("model", config.effectiveModel())
            .put("state", state(text, source, now, candidates))
            .put("questions", questions())
        val url = config.endpoint()
        val response = http.post(url, mapOf("Authorization" to "Bearer ${config.apiKey.trim()}") + LlmJudge.attribution(url), body, ROUTE)
        val answers = response.optJSONObject("answers") ?: throw TriageApiException(ROUTE, 200, "返回里没有 answers")
        return decide(config, answers, candidates, text, source, now, firstTeachingMonday)
    }

    fun state(text: String, source: String, now: Long, candidates: List<Task>): JSONObject {
        val iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        val channel = source.substringBefore(" · ")
        return JSONObject()
            .put("now", Instant.ofEpochMilli(now).atZone(zone).format(iso))
            .put("user", JSONObject().put("role", "university student"))
            .put("message", JSONObject()
                .put("channel", when (channel) { "QQ" -> "qq_group"; "微信" -> "wechat_group"; else -> channel })
                .put("group_label", source.substringAfter(" · ", ""))
                .put("text", text.take(4000)))
            .put("rule_extraction", JSONObject().put("candidates", JSONArray().apply {
                candidates.take(10).forEach { task ->
                    put(JSONObject().put("title", task.title).put("due_at",
                        if (task.dueAt > 0) Instant.ofEpochMilli(task.dueAt).atZone(zone).format(iso) else JSONObject.NULL))
                }
            }))
    }

    fun questions(): JSONObject = JSONObject()
        .put("is_task", JSONObject().put("type", "noul")
            .put("instructions", "Does this message ask the reader to do something, attend something, or meet a deadline? " +
                "Pure chat, thanks, questions to others, and items that are already finished or cancelled are false.")
            .put("criteria", JSONObject()
                .put("true", "There is a concrete action, event, or deadline for some readers of this group.")
                .put("false", "Chat, emoji, thanks, questions to others, or information that needs no action.")))
        .put("category", JSONObject().put("type", "choice")
            .put("instructions", "What kind of notice is this? Pick the single best fit.")
            .put("criteria", JSONObject().apply { CATEGORIES.forEach { (key, value) -> put(key, value.second) } }))
        .put("urgency", JSONObject().put("type", "score")
            .put("instructions", "How soon and how strongly must the reader act? Use the current time in state and the extracted due time.")
            .put("criteria", JSONArray(URGENCY)))

    fun decide(
        config: JevConfig,
        answers: JSONObject,
        candidates: List<Task>,
        text: String,
        source: String,
        now: Long,
        firstTeachingMonday: LocalDate? = null,
    ): TriageResult {
        val probability = answers.optJSONObject("is_task")?.optDouble("noul", Double.NaN)
            ?.takeIf { !it.isNaN() } ?: throw TriageApiException(ROUTE, 200, "缺少 is_task 的答案")
        val category = answers.optJSONObject("category")
        val categoryKey = category?.optString("choice").orEmpty()
        val categoryName = CATEGORIES[categoryKey]?.first ?: "其他"
        val categoryConfidence = category?.optDouble("confidence", Double.NaN)
        val urgency = answers.optJSONObject("urgency")?.optDouble("score", Double.NaN)?.takeIf { !it.isNaN() }
        val summary = buildString {
            append("Jev：是任务 ").append(format(probability))
            append(" · ").append(categoryName)
            if (categoryConfidence != null && !categoryConfidence.isNaN()) append("（").append(format(categoryConfidence)).append("）")
            if (urgency != null) append(" · 紧急度 ").append(format(urgency)).append("/").append(URGENCY.size - 1)
        }
        if (probability < config.threshold) {
            return TriageResult(emptyList(), TriageMode.JEV, false, "$summary，低于阈值 ${format(config.threshold)}")
        }
        // Every sentence is a candidate once the action gate is off, so keep the dated ones, else the
        // ones with action words, else one task from the first line.
        val dated = candidates.filter { it.dueAt > 0 }
        val gated = RuleParser.extract(text, source, now, RuleParser.Options().apply { this.firstTeachingMonday = firstTeachingMonday })
        val base = dated.ifEmpty { gated }.ifEmpty {
            listOf(Task().apply {
                createdAt = now
                this.source = source.ifBlank { "文本导入" }
                originalText = text
                title = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(30).ifEmpty { "群通知任务" }
                notes = "Jev 判断为任务，但规则没有读到日期，请确认"
            })
        }
        val tasks = base.map { task ->
            task.apply {
                notes = listOf(summary, notes).filter { it.isNotBlank() }.joinToString("；")
                if (urgency != null) priority = when {
                    urgency >= 3.5 -> 1
                    urgency <= 1.5 -> 3
                    else -> 2
                }
            }
        }
        return TriageResult(tasks, TriageMode.JEV, true, "$summary，识别出 ${tasks.size} 项")
    }

    private fun format(value: Double) = String.format(Locale.ROOT, "%.2f", value)

    companion object {
        const val ROUTE = "Jev 接口"

        val CATEGORIES = linkedMapOf(
            "exam" to ("考试" to "An exam, quiz, or midterm: time, room, seat, or scope."),
            "homework" to ("作业" to "An assignment, lab report, or project with a submission deadline."),
            "group_meeting" to ("组会" to "A research group meeting, seminar presentation, or advisor meeting."),
            "class_change" to ("调课" to "A class is cancelled, moved, rescheduled, or changes room."),
            "registration" to ("报名" to "A sign-up, form, survey, or application with a deadline."),
            "lecture_or_event" to ("讲座活动" to "A talk, competition, or campus event the reader may choose to attend."),
            "admin_notice" to ("行政通知" to "An administrative announcement such as fees, dorm, or policy."),
            "research_task" to ("科研任务" to "A research topic, data, or code task assigned to group members."),
            "other" to ("其他" to "None of the above."),
        )

        val URGENCY = listOf(
            "No action needed, or the item is purely optional information.",
            "Optional event or task more than a week away; missing it has little cost.",
            "Required task due in more than three days.",
            "Required task due within three days, or an exam within two weeks.",
            "Required task due within 24 hours, a group meeting today, or an exam within three days.",
            "Must act within two hours: a meeting or exam starts soon, or a room change for a class today.",
        )
    }
}

/** Picks the judge for the configured mode and handles prefiltering and fallback. */
class TriageEngine(http: JsonHttp = JsonHttp(maxAttempts = 1), zone: ZoneId = ZoneId.systemDefault(), jevHttp: JsonHttp = http) {
    private val llm = LlmJudge(http, zone)
    private val jev = JevJudge(jevHttp, zone)

    fun judge(config: TriageConfig, text: String, source: String, now: Long): TriageResult {
        val start = config.firstTeachingMonday
        if (config.mode == TriageMode.KEYWORD) return KeywordJudge.judge(config.keyword, text, source, now, start)
        val ready = if (config.mode == TriageMode.LLM) config.llm.ready else config.jev.ready
        if (!ready) return fallback(config, text, source, now, "${config.mode.label}还没有配置完整")
        if (config.prefilter && !RuleParser.looksRelevant(text)) {
            return TriageResult(
                emptyList(), config.mode, false,
                "没有日期和任务关键词，没有发送给${config.mode.label}（可在「任务与图片识别」里改成所有通知都发送）",
                skippedByPrefilter = true,
            )
        }
        return try {
            if (config.mode == TriageMode.LLM) llm.judge(config.llm, text, source, now, start) else jev.judge(config.jev, text, source, now, start)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        } catch (e: Exception) {
            fallback(config, text, source, now, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun fallback(config: TriageConfig, text: String, source: String, now: Long, error: String): TriageResult {
        if (config.mode == TriageMode.LLM) return TriageResult(emptyList(), TriageMode.LLM, false, error, error = error)
        if (!config.fallbackToKeywords) return TriageResult(emptyList(), config.mode, false, "没有判断：$error", error = error)
        val keyword = KeywordJudge.judge(config.keyword, text, source, now, config.firstTeachingMonday)
        return keyword.copy(explanation = "${config.mode.label}不可用（$error），改用关键词规则：${keyword.explanation}", error = error, fallback = true)
    }
}
