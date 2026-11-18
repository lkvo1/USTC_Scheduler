package cn.edu.ustc.scheduler.triage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VisionOcrTest {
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
