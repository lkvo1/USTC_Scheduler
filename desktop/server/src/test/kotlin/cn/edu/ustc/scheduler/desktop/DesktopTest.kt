package cn.edu.ustc.scheduler.desktop

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.*
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun importsStayAtomicAcrossConcurrentCallsAndRestoreFailures() {
        val dir = files.newFolder().toPath()
        val row = obj("title" to "交电磁学 C 作业", "start" to "2026-11-28T19:00", "kind" to "截止")
        Store(dir).use { db ->
            val pool = Executors.newFixedThreadPool(4)
            try {
                val tasks =
                    (1..8).map {
                        pool.submit<Int> {
                            db.importRows(listOf(JSONObject(row.toString()))).getInt("added")
                        }
                    }
                assertEquals(1, tasks.sumOf { it.get() })
            } finally {
                pool.shutdownNow()
            }
            assertEquals(
                1,
                db.importRows(listOf(obj("title" to "提交电磁学Ｃ作业", "start" to "2026-11-28T19:00:18")))
                    .getInt("skipped"),
            )
            val backup = db.backup()
            val drive = DeviceSync(db, Secrets(dir) { null })
            db.put("deviceSync", "config", obj("enabled" to true, "user" to "fixture"))
            val broken = JSONObject(backup.toString())
            broken
                .getJSONObject("buckets")
                .getJSONArray("events")
                .put(obj("id" to "bad", "title" to ""))
            assertTrue(runCatching { drive.restore(broken) }.isFailure)
            assertTrue(drive.status().getBoolean("enabled"))
            assertEquals(1, db.list("events").size)
            assertEquals(1, drive.restore(backup).getInt("count"))
        }
        Store(dir).use {
            val paused = DeviceSync(it, Secrets(dir) { null }).sync()
            assertFalse(paused.getBoolean("enabled"))
            assertTrue(paused.getString("message").contains("重新启用同步"))
            assertEquals(row.getString("title"), it.list("events").single().getString("title"))
        }
    }

    @Test
    fun recurringCalendarKeepsStableIdsChinaTimeExceptionsAndUtf8Folding() {
        Store(files.newFolder().toPath()).use { db ->
            val row =
                db.event(
                    obj(
                        "title" to "实验报告，".repeat(12),
                        "start" to "2026-11-23T09:00",
                        "minutes" to 90,
                        "repeat" to "weekly",
                    )
                )
            db.put(
                "states",
                "skip",
                obj("event" to row.getString("id"), "date" to "2026-11-30", "state" to "skip"),
            )
            val output = String(calendar(db.list("events"), db.list("states")))
            assertTrue(output.contains("DTSTART:20261123T010000Z\r\nDTEND:20261123T023000Z"))
            assertTrue(output.contains("RRULE:FREQ=WEEKLY\r\nEXDATE:20261130T010000Z"))
            assertTrue(output.split("\r\n").all { it.toByteArray().size <= 75 })
            assertEquals(output, String(calendar(db.list("events"), db.list("states"))))
        }
    }

    @Test
    fun offlineImageRestartsAtSelectionDateAndCompletesOnce() {
        val dir = files.newFolder().toPath()
        val selected =
            LocalDateTime.parse("2026-10-09T08:15").atZone(zone).toInstant().toEpochMilli()
        val address =
            java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use {
                InetSocketAddress("127.0.0.1", it.localPort)
            }
        val base = "http://127.0.0.1:" + address.port + "/v1"
        val server = HttpServer.create()
        var prompt = ""
        server.createContext("/v1/chat/completions") { x ->
            prompt = x.requestBody.bufferedReader().readText()
            val tasks =
                JSONArray()
                    .put(
                        obj("title" to "组会", "due" to "2026-10-10 10:00", "duration_minutes" to 60)
                    )
                    .put(obj("title" to "交报告", "due" to "2026-10-11 17:00"))
            val content = obj("is_task" to true, "tasks" to tasks).toString()
            val choice = obj("message" to obj("content" to content))
            val body = obj("choices" to JSONArray().put(choice)).toString().toByteArray()
            x.sendResponseHeaders(200, body.size.toLong())
            x.responseBody.use { it.write(body) }
        }
        try {
            val jpeg = Base64.getEncoder().encodeToString(byteArrayOf(-1, -40, 1, 2, 3, 4))
            val input =
                obj(
                    "model" to "fixture-vision",
                    "base" to base,
                    "jpeg" to jpeg,
                    "selected" to selected,
                )
            Store(dir).use { db ->
                val imports = Imports(db, Secrets(dir) { null })
                imports.configure(
                    obj("model" to "fixture-vision", "base" to base, "key" to "test-only")
                )
                imports.enqueue(input)
                imports.process(selected)
                assertEquals("等待重试", imports.jobs().single().getString("status"))
                assertFalse(db.list("jobs").single().toString().contains(jpeg))
            }
            server.bind(address, 0)
            server.start()
            Store(dir).use { db ->
                val imports = Imports(db, Secrets(dir) { null })
                imports.configure(
                    obj("model" to "fixture-vision", "base" to base, "key" to "test-only")
                )
                imports.process(selected + 86400000L)
                val job = imports.jobs().single()
                val id = job.getString("id")
                assertEquals("待确认", job.getString("status"))
                assertEquals(2, job.getJSONArray("candidates").length())
                assertTrue(db.list("events").isEmpty())
                assertTrue(prompt.contains("2026-10-09"))
                assertTrue(runCatching { imports.confirm(id, JSONArray().put(9)) }.isFailure)
                assertTrue(db.list("events").isEmpty())
            }
            Store(dir).use { db ->
                val imports = Imports(db, Secrets(dir) { null })
                val id = imports.jobs().single().getString("id")
                val selection = JSONArray().put(1)
                imports.confirm(id, selection)
                imports.confirm(id, selection)
                assertEquals("交报告", db.list("events").single().getString("title"))
                assertEquals("已完成", imports.jobs().single().getString("status"))
                assertEquals(1, db.list("receipts").size)
                assertFalse(db.list("jobs").any { it.has("encrypted") })
                assertFalse(db.backup().toString().contains("test-only"))
                assertTrue(Files.exists(dir.resolve("queue.key")))
            }
        } finally {
            server.stop(0)
        }
    }
}
