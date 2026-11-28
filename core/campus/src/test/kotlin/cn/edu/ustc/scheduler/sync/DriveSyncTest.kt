package cn.edu.ustc.scheduler.sync

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DriveSyncTest {
    @Test
    fun uploadAndDownloadShareTheSameByteLimit() {
        val name = "woke-v1-${UUID.randomUUID()}.json"
        val original = JSONObject().put("text", "图📚").toString()
        val limit = original.toByteArray().size.toLong()
        var remote = ""
        var puts = 0
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { call ->
            if (call.requestMethod == "PUT") {
                remote = call.requestBody.bufferedReader(Charsets.UTF_8).readText()
                puts++
            }
            val response = if (call.requestMethod == "GET") remote.toByteArray() else byteArrayOf()
            call.sendResponseHeaders(200, if (response.isEmpty()) -1 else response.size.toLong())
            call.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val drive = CloudDrive("user", "fixture", "test", "http://127.0.0.1:${server.address.port}/", limit)
            drive.push(name, original)
            assertEquals("图📚", drive.pull(name).getString("text"))
            assertThrows(IllegalArgumentException::class.java) { drive.push(name, original + " ") }
            assertEquals(1, puts)
            assertEquals(original, remote)
            remote += " "
            assertThrows(IllegalArgumentException::class.java) { drive.pull(name) }
        } finally {
            server.stop(0)
        }
    }

    private class Device {
        val id = UUID.randomUUID().toString()
        val rows = mutableMapOf<String, JSONObject>()
        val state = JSONObject()
        var checksum = ""

        fun merge(peers: List<JSONObject>): JSONObject {
            val replica = Replica(id, state)
            replica.reconcile(
                rows.toMap(),
                peers,
                { key, v -> if (v == null) rows.remove(key) else rows[key] = v },
                { rows },
            )
            return replica.document()
        }

        fun sync(drive: CloudDrive) {
            checksum = syncDrive(drive, id, checksum, ::merge)
        }
    }

    @Test
    fun webdavRoundTripMergesOfflineChangesDeletesAndKeepsAttachmentsLocal() {
        val files = mutableMapOf<String, String>()
        var failPut = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dav/") { x ->
            val key = x.requestURI.path.substringAfterLast('/')
            val (status, body) =
                when (x.requestMethod) {
                    "PROPFIND" ->
                        207 to
                            ("<d:multistatus xmlns:d='DAV:'>" +
                                files.keys.joinToString("") {
                                    "<d:response><d:href>/dav/test/$it</d:href></d:response>"
                                } +
                                "</d:multistatus>")
                    "GET" -> 200 to files.getValue(key)
                    "PUT" ->
                        if (failPut) 503 to ""
                        else {
                            files[key] = x.requestBody.reader().readText()
                            201 to ""
                        }
                    else -> 405 to ""
                }
            val bytes = body.toByteArray()
            x.sendResponseHeaders(status, bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val drive =
                CloudDrive(
                    "test",
                    "fixture",
                    "test",
                    "http://127.0.0.1:${server.address.port}/dav/",
                )
            val phone = Device()
            val desktop = Device()
            phone.rows["event/a"] = JSONObject().put("title", "原题").put("location", "旧址")
            phone.rows["section/course/作业"] =
                sectionFields(
                    JSONObject(
                        """{"rows":[{"id":"a","title":"实验","files":[{"text":"PRIVATE_ATTACHMENT"}]}]}"""
                    )
                )
            phone.rows["course/c"] = JSONObject().put("role", "TeachingAssistant")
            phone.rows["source/s"] =
                sourceFields(JSONObject("""{"address":"a","password":"PRIVATE_PASSWORD"}"""))
            phone.sync(drive)
            desktop.sync(drive)
            assertEquals("TeachingAssistant", desktop.rows.getValue("course/c").getString("role"))
            phone.rows.getValue("event/a").put("title", "新题")
            desktop.rows.getValue("event/a").put("location", "新址")
            desktop.sync(drive)
            phone.sync(drive)
            desktop.sync(drive)
            assertEquals("新址", phone.rows.getValue("event/a").getString("location"))
            assertEquals("新题", desktop.rows.getValue("event/a").getString("title"))
            phone.rows.remove("event/a")
            failPut = true
            assertTrue(runCatching { phone.sync(drive) }.isFailure)
            failPut = false
            phone.sync(drive)
            desktop.sync(drive)
            assertFalse(desktop.rows.containsKey("event/a"))
            assertFalse(files.values.any { "PRIVATE_" in it })
            assertEquals(2, files.size)
        } finally {
            server.stop(0)
        }
    }
}
