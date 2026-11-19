package cn.edu.ustc.scheduler.triage

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetSocketAddress

class ModelCatalogTest {
    @Test fun incompleteRepliesRemainEligibleForRetry() {
        val judge = LlmJudge(JsonHttp())
        for (bad in listOf("{}", """{"is_task":"unknown"}""", """{"is_task":true,"tasks":[]}""")) {
            assertThrows(TriageApiException::class.java) { judge.parse(bad, "提交报告", "合成通知", 0L) }
        }
        assertEquals(false, judge.parse("""{"is_task":false,"tasks":[]}""", "合成闲聊", "合成通知", 0L).isTask)
    }

    @Test fun discoveryUsesInferenceCredentialsAndListsOnlyGenerativeGeminiModels() {
        val seen = mutableListOf<Triple<String, String?, String?>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val url = exchange.requestURI
            val headers = exchange.requestHeaders
            val credential = listOf("Authorization", "x-api-key", "x-goog-api-key").firstNotNullOfOrNull(headers::getFirst)
            seen.add(Triple(url.toString(), credential, exchange.requestMethod))
            val response = when {
                url.path == "/open/v1/models" -> """{"data":[{"id":"b"},{"id":"a"},{"id":"a"}]}"""
                url.path == "/ant/v1/models" && "after_id" !in url.rawQuery -> """{"data":[{"id":"a"}],"has_more":true,"last_id":"a"}"""
                url.path == "/ant/v1/models" -> """{"data":[{"id":"b"}],"has_more":false}"""
                url.path == "/gem/v1/models" -> """{"models":[{"name":"models/a","supportedGenerationMethods":["generateContent"]},{"name":"models/embedding","supportedGenerationMethods":["embedContent"]}]}"""
                else -> null
            }
            val bytes = (response ?: "{}").toByteArray()
            exchange.sendResponseHeaders(if (response == null) 403 else 200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val catalog = ModelCatalog()
            fun list(wire: LlmProtocol, url: String) = catalog.list(LlmConfig(wire, base + url, "", "synthetic-key"))
            assertEquals(listOf("a", "b"), list(LlmProtocol.OPENAI, "/open/v1/chat/completions"))
            assertEquals(listOf("a", "b"), list(LlmProtocol.ANTHROPIC, "/ant/v1/messages"))
            assertEquals(listOf("a"), list(LlmProtocol.GEMINI, "/gem/v1/models/previous:generateContent"))
            assertEquals(listOf("Bearer synthetic-key", "synthetic-key", "synthetic-key", "synthetic-key"), seen.map { it.second })
            assertEquals(setOf("GET"), seen.map { it.third }.toSet())
            assertThrows(TriageApiException::class.java) { list(LlmProtocol.OPENAI, "/unknown") }
        } finally { server.stop(0) }
    }
}
