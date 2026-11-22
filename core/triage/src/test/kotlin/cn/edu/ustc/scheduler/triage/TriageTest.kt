package cn.edu.ustc.scheduler.triage

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.time.LocalDateTime
import java.time.ZoneId

/** Local stand-in for every cloud API the judges talk to. Responses are synthetic. */
class FakeApi : AutoCloseable {
    data class Seen(val path: String, val headers: Map<String, String>, val body: JSONObject)

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val base: String get() = "http://127.0.0.1:${server.address.port}"
    val seen = ArrayList<Seen>()
    var llmReply = """{"is_task": true, "tasks": [{"title": "提交实验报告", "due": "2026-10-11 18:00", "priority": "high", "notes": "交到 BB"}]}"""
    var jevTaskProbability = 0.9
    var busyResponses = 0
    var delayMillis = 0L
    var status = 200

    init {
        server.createContext("/") { x ->
            val body = x.requestBody.readBytes().toString(Charsets.UTF_8)
            seen += Seen(x.requestURI.path, x.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }, JSONObject(body.ifBlank { "{}" }))
            if (delayMillis > 0) Thread.sleep(delayMillis)
            val (code, reply) = when {
                busyResponses > 0 -> { busyResponses--; 429 to "{}" }
                status != 200 -> status to """{"error":"denied"}"""
                x.requestURI.path.endsWith("/chat/completions") ->
                    200 to JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", llmReply)))).toString()
                x.requestURI.path.endsWith("/messages") ->
                    200 to JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", llmReply))).toString()
                x.requestURI.path.contains(":generateContent") ->
                    200 to JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", llmReply)))))).toString()
                x.requestURI.path.endsWith("/alpha/decisions") || x.requestURI.path.endsWith("/v1/systemone") ->
                    200 to JSONObject().put("answers", JSONObject()
                        .put("is_task", JSONObject().put("type", "noul").put("noul", jevTaskProbability))
                        .put("category", JSONObject().put("type", "choice").put("choice", "homework").put("confidence", 0.81))
                        .put("urgency", JSONObject().put("type", "score").put("score", 4.2).put("confidence", 0.7)))
                        .put("usage", JSONObject().put("cost", 0.00004)).toString()
                else -> 404 to "{}"
            }
            val bytes = reply.toByteArray(Charsets.UTF_8)
            x.sendResponseHeaders(code, bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    override fun close() = server.stop(0)
}

private val ZONE = ZoneId.of("Asia/Shanghai")
private val NOW = LocalDateTime.of(2026, 10, 10, 14, 0).atZone(ZONE).toInstant().toEpochMilli()
private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(ZONE).toInstant().toEpochMilli()
private fun engine() = TriageEngine(JsonHttp(sleep = {}), ZONE)

class KeywordJudgeTest {
    @Test fun requireDateDropsChatter() {
        val config = KeywordConfig()
        assertFalse(KeywordJudge.judge(config, "我在开会，晚点回复", "QQ · 课程群", NOW).isTask)
        assertFalse(KeywordJudge.judge(config, "记得准备一下", "QQ · 课程群", NOW).isTask)
        val ok = KeywordJudge.judge(config, "明天18:00前提交实验报告", "QQ · 课程群", NOW)
        assertEquals(1, ok.tasks.size)
        assertTrue(ok.tasks[0].dueAt > 0)
    }

    @Test fun withoutRequireDateUndatedActionsStay() {
        val result = KeywordJudge.judge(KeywordConfig(requireDate = false), "记得准备汇报材料", "QQ · 课程群", NOW)
        assertEquals(1, result.tasks.size)
        assertEquals(0L, result.tasks[0].dueAt)
    }

    @Test fun customWordsReplaceDefaults() {
        val config = KeywordConfig(triggers = listOf("组会"), excludes = listOf("取消"), requireDate = false)
        assertTrue(KeywordJudge.judge(config, "周五下午组会，地点三楼", "微信 · 课题组", NOW).isTask)
        assertFalse(KeywordJudge.judge(config, "明天18:00前提交实验报告", "QQ · 课程群", NOW).isTask)
        assertFalse(KeywordJudge.judge(config, "周五组会取消一次", "微信 · 课题组", NOW).isTask)
    }

    @Test fun customDateRegexCountsAsDate() {
        val config = KeywordConfig(dateRegexes = listOf("月底前?"))
        val result = KeywordJudge.judge(config, "月底前提交课程设计", "QQ · 课程群", NOW)
        assertEquals(1, result.tasks.size)
        assertEquals(0L, result.tasks[0].dueAt)
        assertTrue(result.tasks[0].notes, result.tasks[0].notes.contains("自定义日期格式"))
        assertFalse(KeywordJudge.judge(KeywordConfig(), "月底前提交课程设计", "QQ · 课程群", NOW).isTask)
    }

    @Test fun teachingWeekDates() {
        val monday = java.time.LocalDate.of(2026, 8, 31)
        val result = KeywordJudge.judge(KeywordConfig(), "第8周周三晚上8点前提交课程设计", "QQ · 课程群", NOW, monday)
        assertEquals(at(2026, 10, 21, 20, 0), result.tasks.single().dueAt)
        assertEquals(at(2026, 11, 8, 23, 59), KeywordJudge.judge(KeywordConfig(), "第十周星期日提交报告", "QQ · 课程群", NOW, monday).tasks.single().dueAt)
        val prompt = LlmJudge(JsonHttp(), ZONE).prompt("第8周周三交", "QQ · 群", NOW, monday)
        assertTrue(prompt.contains("2026-08-31"))
    }

    @Test fun invalidRegexesAreReported() {
        val errors = KeywordJudge.invalidRegexes(listOf("第\\d+周", "[未闭合", ""))
        assertEquals(1, errors.size)
        assertTrue(errors[0], errors[0].startsWith("[未闭合"))
    }

    @Test fun emptyListsFallBackToBuiltIns() {
        val config = KeywordConfig(triggers = emptyList(), excludes = emptyList())
        assertTrue(KeywordJudge.judge(config, "明天18:00前提交实验报告", "QQ · 课程群", NOW).isTask)
        assertFalse(KeywordJudge.judge(config, "验证码 123456，明天18:00前提交", "QQ · 课程群", NOW).isTask)
    }
}

class LlmJudgeTest {
    private fun config(api: FakeApi, protocol: LlmProtocol, base: String = api.base) =
        TriageConfig(mode = TriageMode.LLM, llm = LlmConfig(protocol, base, "test-model", "sk-test"))

    @Test fun openAiRequestAndParse() { FakeApi().use { api ->
        val result = engine().judge(config(api, LlmProtocol.OPENAI, api.base + "/v1"), "明天18:00前把实验报告交到BB", "QQ · 物理实验", NOW)
        assertTrue(result.isTask)
        val task = result.tasks.single()
        assertEquals("提交实验报告", task.title)
        assertEquals(at(2026, 10, 11, 18, 0), task.dueAt)
        assertEquals(1, task.priority)
        assertTrue(task.notes, task.notes.startsWith("AI 识别") && task.notes.contains("交到 BB"))
        val seen = api.seen.single()
        assertEquals("/v1/chat/completions", seen.path)
        assertEquals("Bearer sk-test", seen.headers["authorization"])
        assertEquals("test-model", seen.body.getString("model"))
        val prompt = seen.body.getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue(prompt.startsWith(LlmJudge.FIXED_PROMPT))
        assertTrue(prompt.contains("2026-10-10 14:00"))
        assertTrue(prompt.contains("明天18:00前把实验报告交到BB"))
    } }

    @Test fun anthropicShape() { FakeApi().use { api ->
        val result = engine().judge(config(api, LlmProtocol.ANTHROPIC), "明天18:00前把实验报告交到BB", "QQ · 物理实验", NOW)
        assertTrue(result.isTask)
        val seen = api.seen.single()
        assertEquals("/v1/messages", seen.path)
        assertEquals("sk-test", seen.headers["x-api-key"])
        assertEquals("2023-06-01", seen.headers["anthropic-version"])
        assertNull(seen.headers["authorization"])
        assertEquals(LlmJudge.SYSTEM, seen.body.getString("system"))
    } }

    @Test fun geminiShape() { FakeApi().use { api ->
        val result = engine().judge(config(api, LlmProtocol.GEMINI), "明天18:00前把实验报告交到BB", "QQ · 物理实验", NOW)
        assertTrue(result.isTask)
        val seen = api.seen.single()
        assertEquals("/v1beta/models/test-model:generateContent", seen.path)
        assertEquals("sk-test", seen.headers["x-goog-api-key"])
    } }

    @Test fun notATaskAndFencedJson() { FakeApi().use { api ->
        api.llmReply = "```json\n{\"is_task\": false, \"tasks\": []}\n```"
        val result = engine().judge(config(api, LlmProtocol.OPENAI), "明天聚餐吗？大家报名一下", "QQ · 班群", NOW)
        assertFalse(result.isTask)
        assertTrue(result.tasks.isEmpty())
        assertEquals("AI 判断不是任务", result.explanation)
    } }

    @Test fun requestCarriesACustomSystemInstruction() {
        val judge = LlmJudge(JsonHttp(), ZONE)
        val openai = judge.request(LlmConfig(LlmProtocol.OPENAI, "https://x.example/v1", "m", "k"), "拆一下", "只输出步骤").third
        assertEquals("只输出步骤", openai.getJSONArray("messages").getJSONObject(0).getString("content"))
        val anthropic = judge.request(LlmConfig(LlmProtocol.ANTHROPIC, "https://x.example", "m", "k"), "拆一下", "只输出步骤").third
        assertEquals("只输出步骤", anthropic.getString("system"))
        val gemini = judge.request(LlmConfig(LlmProtocol.GEMINI, "https://x.example", "m", "k"), "拆一下", "只输出步骤").third
        assertEquals("只输出步骤", gemini.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        // Triage keeps its own instruction.
        val default = judge.request(LlmConfig(LlmProtocol.ANTHROPIC, "https://x.example", "m", "k"), "通知").third
        assertEquals(LlmJudge.SYSTEM, default.getString("system"))
    }

    @Test fun dateOnlyAndMissingDates() {
        val judge = LlmJudge(JsonHttp(), ZONE)
        val result = judge.parse(
            """{"is_task":true,"tasks":[{"title":"交表","due":"2026-10-12"},{"title":"读论文","due":null},{"title":"x","due":"下周"}]}""",
            "原文", "QQ · 群", NOW,
        )
        assertEquals(at(2026, 10, 12, 23, 59), result.tasks[0].dueAt)
        assertTrue(result.tasks[0].notes.contains("23:59"))
        assertEquals(0L, result.tasks[1].dueAt)
        assertTrue(result.tasks[2].notes.contains("无法识别"))
    }

    @Test fun badJsonLeavesTheDecisionPending() { FakeApi().use { api ->
        api.llmReply = "我觉得这是一个任务"
        val result = engine().judge(config(api, LlmProtocol.OPENAI), "明天18:00前提交实验报告", "QQ · 物理实验", NOW)
        assertFalse(result.fallback)
        assertEquals(TriageMode.LLM, result.decidedBy)
        assertTrue(result.needsAiRetry)
        assertTrue(result.tasks.isEmpty())
        assertTrue(result.explanation, result.explanation.contains("JSON"))
    } }
}

class JevJudgeTest {
    private fun config(api: FakeApi, provider: JevProvider = JevProvider.OPENROUTER, threshold: Double = 0.5) =
        TriageConfig(mode = TriageMode.JEV, jev = JevConfig(provider, if (provider == JevProvider.CUSTOM) api.base + "/v1/systemone" else api.base, "", "or-key", threshold))

    @Test fun endpointsFollowProviders() {
        assertEquals("https://openrouter.ai/api/alpha/decisions", JevConfig(JevProvider.OPENROUTER).endpoint())
        assertEquals("https://jev.bocha.cn/v1/systemone", JevConfig(JevProvider.BOCHA).endpoint())
        assertEquals("https://api.typesafe.ai/v1/systemone", JevConfig(JevProvider.TYPESAFE).endpoint())
        assertEquals("typesafe/jev-1.13", JevConfig(JevProvider.OPENROUTER).effectiveModel())
        assertEquals("bocha-jev-v1", JevConfig(JevProvider.BOCHA).effectiveModel())
        assertEquals("https://x.example/full", JevConfig(JevProvider.CUSTOM, baseUrl = "https://x.example/full").endpoint())
        assertFalse(JevConfig(JevProvider.CUSTOM, apiKey = "k").ready)
    }

    @Test fun taskAboveThreshold() { FakeApi().use { api ->
        val result = engine().judge(config(api), "各位同学：第三次作业明天18:00前提交到BB。谢谢大家", "QQ · 数据结构", NOW)
        assertTrue(result.isTask)
        val task = result.tasks.single()
        assertEquals(at(2026, 10, 11, 18, 0), task.dueAt)
        assertEquals(1, task.priority)
        assertTrue(task.notes, task.notes.contains("作业") && task.notes.contains("0.90"))
        val seen = api.seen.single()
        assertEquals("/alpha/decisions", seen.path)
        assertEquals("Bearer or-key", seen.headers["authorization"])
        assertEquals("typesafe/jev-1.13", seen.body.getString("model"))
        val state = seen.body.getJSONObject("state")
        assertEquals("qq_group", state.getJSONObject("message").getString("channel"))
        assertEquals("数据结构", state.getJSONObject("message").getString("group_label"))
        assertEquals(setOf("is_task", "category", "urgency"), seen.body.getJSONObject("questions").keySet())
    } }

    @Test fun belowThresholdIsDropped() { FakeApi().use { api ->
        api.jevTaskProbability = 0.3
        val result = engine().judge(config(api), "明天18:00前提交实验报告", "QQ · 物理实验", NOW)
        assertFalse(result.isTask)
        assertTrue(result.explanation, result.explanation.contains("低于阈值"))
    } }

    @Test fun customProviderUsesSystemOnePath() { FakeApi().use { api ->
        engine().judge(config(api, JevProvider.CUSTOM).let { it.copy(jev = it.jev.copy(model = "my-jev")) }, "明天18:00前提交实验报告", "QQ · 物理实验", NOW)
        assertEquals("/v1/systemone", api.seen.single().path)
        assertEquals("my-jev", api.seen.single().body.getString("model"))
    } }

    @Test fun undatedTaskGetsOneFallbackItem() { FakeApi().use { api ->
        val result = engine().judge(config(api), "请组内同学准备好下次汇报的材料", "微信 · 课题组", NOW)
        assertEquals(1, result.tasks.size)
        assertEquals(0L, result.tasks[0].dueAt)
    } }
}

class TriageEngineTest {
    @Test fun prefilterSkipsChatWithoutCalling() { FakeApi().use { api ->
        val config = TriageConfig(mode = TriageMode.LLM, llm = LlmConfig(LlmProtocol.OPENAI, api.base, "m", "k"))
        val result = engine().judge(config, "哈哈哈好的", "QQ · 班群", NOW)
        assertTrue(result.skippedByPrefilter)
        assertTrue(api.seen.isEmpty())
        engine().judge(config.copy(prefilter = false), "哈哈哈好的", "QQ · 班群", NOW)
        assertEquals(1, api.seen.size)
    } }

    @Test fun sendAllLetsTheJudgeDecideNotificationsWithoutKeywords() { FakeApi().use { api ->
        // No date and no action word: the prefilter stops it and says how to send everything.
        val text = "20点中区体育馆体测"
        val llm = TriageConfig(mode = TriageMode.LLM, llm = LlmConfig(LlmProtocol.OPENAI, api.base, "m", "k"))
        val skipped = engine().judge(llm, text, "QQ · 班群", NOW)
        assertTrue(skipped.skippedByPrefilter)
        assertTrue(skipped.explanation.contains("所有通知都发送"))
        assertTrue(api.seen.isEmpty())

        val byLlm = engine().judge(llm.copy(prefilter = false), text, "QQ · 班群", NOW)
        assertTrue(byLlm.isTask)
        assertEquals(TriageMode.LLM, byLlm.decidedBy)
        assertFalse(byLlm.fallback)
        assertEquals(1, api.seen.size)
        api.llmReply = """{"is_task": false, "tasks": []}"""
        assertFalse(engine().judge(llm.copy(prefilter = false), "哈哈哈好的", "QQ · 班群", NOW).isTask)
        assertEquals(2, api.seen.size)

        val jev = TriageConfig(mode = TriageMode.JEV, jev = JevConfig(JevProvider.CUSTOM, baseUrl = api.base + "/v1/systemone", model = "jev", apiKey = "k"))
        assertTrue(engine().judge(jev, text, "QQ · 班群", NOW).skippedByPrefilter)
        val byJev = engine().judge(jev.copy(prefilter = false), text, "QQ · 班群", NOW)
        assertTrue(byJev.isTask)
        assertEquals(TriageMode.JEV, byJev.decidedBy)
        assertEquals(3, api.seen.size)
    } }

    @Test fun pastedTextSkipsPrefilterAndKeepsUndatedTasks() { FakeApi().use { api ->
        val config = TriageConfig(mode = TriageMode.LLM, llm = LlmConfig(LlmProtocol.OPENAI, api.base, "m", "k"))
        // A clock time is not a date, and 体测 is not an action word, so a notification stops at the prefilter.
        assertTrue(engine().judge(config, "20点中区体育馆体测", "QQ · 班群", NOW).skippedByPrefilter)
        assertTrue(api.seen.isEmpty())
        val pasted = engine().judge(config.forPastedText(), "20点中区体育馆体测", "粘贴通知", NOW)
        assertTrue(pasted.isTask)
        assertEquals(TriageMode.LLM, pasted.decidedBy)
        assertEquals(1, api.seen.size)
        assertTrue(config.forPastedText().fallbackToKeywords)

        assertFalse(engine().judge(TriageConfig(), "请提交实验报告", "QQ · 班群", NOW).isTask)
        assertEquals(0L, engine().judge(TriageConfig().forPastedText(), "请提交实验报告", "粘贴通知", NOW).tasks.single().dueAt)
        api.status = 401
        val pending = engine().judge(config.forPastedText(), "请提交实验报告", "粘贴通知", NOW)
        assertTrue(pending.needsAiRetry)
        assertFalse(pending.fallback)
        assertTrue(pending.tasks.isEmpty())
    } }

    @Test fun timeoutStaysWithAiEvenWhenLegacyFallbackIsOn() { FakeApi().use { api ->
        api.delayMillis = 250
        val config = TriageConfig(mode = TriageMode.LLM, llm = LlmConfig(LlmProtocol.OPENAI, api.base, "m", "k"),
            fallbackToKeywords = true)
        val result = TriageEngine(JsonHttp(readTimeoutMs = 60, maxAttempts = 1), ZONE)
            .judge(config, "明天18:00前提交实验报告", "QQ", NOW)
        assertEquals(TriageMode.LLM, result.decidedBy)
        assertTrue(result.needsAiRetry)
        assertFalse(result.fallback)
        assertTrue(result.tasks.isEmpty())
        assertTrue(result.explanation, "超时" in result.explanation)
    } }

    @Test fun missingAiConfigurationAlsoRemainsPending() {
        val result = TriageEngine().judge(TriageConfig(mode = TriageMode.LLM), "明天提交报告", "邮箱", NOW)
        assertTrue(result.needsAiRetry)
        assertTrue(result.tasks.isEmpty())
    }

    @Test fun unconfiguredFallsBack() {
        val result = engine().judge(TriageConfig(mode = TriageMode.JEV), "明天18:00前提交实验报告", "QQ · 群", NOW)
        assertTrue(result.fallback)
        assertTrue(result.isTask)
        assertTrue(result.explanation.contains("没有配置完整"))
    }

    @Test fun unauthorizedWithoutFallbackImportsNothing() { FakeApi().use { api ->
        api.status = 401
        val config = TriageConfig(mode = TriageMode.LLM, llm = LlmConfig(LlmProtocol.OPENAI, api.base, "m", "bad"), fallbackToKeywords = false)
        val result = engine().judge(config, "明天18:00前提交实验报告", "QQ · 群", NOW)
        assertFalse(result.isTask)
        assertTrue(result.error!!, result.error!!.contains("HTTP 401"))
        assertFalse(result.error!!.contains("bad"))
        assertEquals(1, api.seen.size)
    } }

    @Test fun busyIsRetried() { FakeApi().use { api ->
        api.busyResponses = 2
        val config = TriageConfig(mode = TriageMode.JEV, jev = JevConfig(JevProvider.OPENROUTER, api.base, "", "k"))
        val result = engine().judge(config, "明天18:00前提交实验报告", "QQ · 群", NOW)
        assertTrue(result.isTask)
        assertFalse(result.fallback)
        assertEquals(3, api.seen.size)
    } }

    @Test fun plainHttpIsRefused() {
        val error = assertThrows(TriageApiException::class.java) { JsonHttp().post("http://example.org/v1", emptyMap(), JSONObject(), "AI 接口") }
        assertTrue(error.message!!.contains("HTTPS"))
    }
}
