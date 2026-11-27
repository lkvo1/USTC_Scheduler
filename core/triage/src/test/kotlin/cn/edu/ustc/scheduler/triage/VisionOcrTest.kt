package cn.edu.ustc.scheduler.triage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class VisionOcrTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val picked = LocalDateTime.of(2026, 11, 27, 20, 17).atZone(zone).toInstant().toEpochMilli()

    @Test fun readsSeveralSchedulesInOneImageRequestPerProtocol() {
        FakeApi().use { api ->
            api.llmReply = """{"is_task":true,"tasks":[
                {"title":"组会","due":"2026-11-28 09:00","location":"三楼","duration_minutes":45,"evidence":"明早九点到三楼开组会"},
                {"title":"整理讲义","due":null}]}"""
            for ((index, protocol) in LlmProtocol.entries.withIndex()) {
                val tasks = VisionOcr(zone = zone).schedules(LlmConfig(protocol, api.base, "vision", "test"),
                    byteArrayOf(1, 2, 3), "图片日程", picked, LocalDate.of(2026, 9, 7)).tasks
                assertEquals(index + 1, api.seen.size)
                val request = api.seen.last().body.toString()
                assertTrue(request.contains("AQID"))
                assertTrue(request.contains("2026-11-27 20:17") && request.contains("2026-09-07"))
                assertEquals(listOf("组会", "整理讲义"), tasks.map { it.title })
                assertEquals("三楼", tasks.first().eventLocation)
                assertEquals(45 * 60_000L, tasks.first().eventDurationMillis)
                assertEquals("明早九点到三楼开组会", tasks.first().originalText)
                assertEquals(LocalDateTime.of(2026, 11, 28, 9, 0).atZone(zone).toInstant().toEpochMilli(), tasks.first().dueAt)
                assertEquals(0L, tasks.last().dueAt)
            }
        }
    }

    @Test fun onlyAnExplicitEmptyListCompletesAnImageWithoutSchedules() {
        FakeApi().use { api ->
            val vision = VisionOcr()
            val model = LlmConfig(LlmProtocol.OPENAI, api.base, "vision", "test")
            fun read() = vision.schedules(model, byteArrayOf(1), "图片日程", picked, null)
            api.llmReply = """{"is_task":false,"tasks":[]}"""
            assertTrue(read().tasks.isEmpty())
            for (invalid in listOf("图片中有一项日程", """{"is_task":false}""", """{"is_task":false,"tasks":[{}]}""",
                """{"is_task":true,"tasks":[{"title":"组会"},{"title":null}]}""")) {
                api.llmReply = invalid
                assertThrows(TriageApiException::class.java) { read() }
            }
        }
    }

    @Test fun sendsTheImageUsingTheSelectedProtocolAndPreservesTimesAndLines() {
        FakeApi().use { api ->
            val ocr = VisionOcr(JsonHttp(maxAttempts = 1))
            val image = byteArrayOf(1, 2, 3)
            api.llmReply = "明天下午三点\n到西区开会"
            for (protocol in LlmProtocol.entries) {
                val model = LlmConfig(protocol, api.base, "vision", "image-key")
                assertEquals(api.llmReply, ocr.transcribe(model, image))
                val req = api.seen.last()
                val body = req.body
                when (protocol) {
                    LlmProtocol.OPENAI -> {
                        val parts = body.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
                        assertEquals("data:image/jpeg;base64,AQID", parts.getJSONObject(1).getJSONObject("image_url").getString("url"))
                        assertEquals("Bearer image-key", req.headers["authorization"])
                    }
                    LlmProtocol.ANTHROPIC -> {
                        val parts = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
                        assertEquals("AQID", parts.getJSONObject(0).getJSONObject("source").getString("data"))
                        assertEquals("image-key", req.headers["x-api-key"])
                    }
                    LlmProtocol.GEMINI -> {
                        val parts = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
                        assertEquals("AQID", parts.getJSONObject(1).getJSONObject("inlineData").getString("data"))
                        assertEquals("image-key", req.headers["x-goog-api-key"])
                    }
                }
                assertFalse(body.toString().contains("image-key"))
            }
            api.llmReply = "【无文字】"
            assertEquals("", ocr.transcribe(LlmConfig(LlmProtocol.OPENAI, api.base, "vision", "image-key"), image))
        }
    }
}
