package cn.edu.ustc.scheduler.update

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

class UpdateTest {
    private val keys = ManifestSignature.generateKeyPair()
    private val publicKey = Base64.getEncoder().encodeToString(keys.public.encoded)
    private val apkBytes = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val dir: File = Files.createTempDirectory("update-test").toFile()
    private val server = FakeUpdateServer()

    @After
    fun tearDown() {
        server.close()
        dir.deleteRecursively()
    }

    private fun manifest(
        versionCode: Int = 12,
        versionName: String = "0.7.0",
        releases: List<ReleaseNotes> = listOf(
            ReleaseNotes(12, "0.7.0", "2026-11-01", listOf("新增周视图")),
            ReleaseNotes(11, "0.6.0", "2026-10-13", listOf("自动检查更新")),
        ),
        sha256: String = sha(apkBytes),
        size: Long = apkBytes.size.toLong(),
        packageName: String = PACKAGE,
    ) = UpdateManifest(packageName, versionCode, versionName, ApkFile("apk/app-$versionCode.apk", size, sha256), releases)

    private fun envelope(m: UpdateManifest, signWith: ByteArray = keys.private.encoded): String {
        val json = m.toJson()
        return SignedManifest.wrap(json, ManifestSignature.sign(json.toByteArray(Charsets.UTF_8), signWith))
    }

    private fun client(base: String = server.base) = UpdateClient(base, publicKey, PACKAGE)

    // --- signature and parsing ---

    @Test
    fun signedManifestRoundTrips() {
        val m = manifest()
        assertEquals(m, SignedManifest.open(envelope(m), publicKey, PACKAGE))
    }

    @Test
    fun tamperedManifestIsRefused() {
        val text = envelope(manifest()).replace("新增周视图", "请到某网站下载新版")
        assertRefused("签名无效") { SignedManifest.open(text, publicKey, PACKAGE) }
    }

    @Test
    fun manifestSignedWithAnotherKeyIsRefused() {
        val other = ManifestSignature.generateKeyPair()
        assertRefused("签名无效") { SignedManifest.open(envelope(manifest(), other.private.encoded), publicKey, PACKAGE) }
        assertFalse(ManifestSignature.verify("x".toByteArray(), "not base64!", publicKey))
        assertFalse(ManifestSignature.verify("x".toByteArray(), "AAAA", "not a key"))
    }

    @Test
    fun manifestForAnotherAppIsRefused() {
        assertRefused("不属于本应用") { SignedManifest.open(envelope(manifest(packageName = "com.example.other")), publicKey, PACKAGE) }
    }

    @Test
    fun unsafeApkPathsAreRefused() {
        for (path in listOf("../secret.apk", "/abs.apk", "https://evil.example/a.apk", "apk/%2e%2e/a.apk", "apk/./a.apk", "")) {
            val json = manifest().copy(apk = ApkFile(path, 1, "0".repeat(64))).toJson()
            assertRefused("安装包地址无效") { UpdateManifest.parse(json) }
        }
        assertRefused("校验值无效") { UpdateManifest.parse(manifest(sha256 = "abc").toJson()) }
        assertRefused("格式不对") { UpdateManifest.parse("{\"packageName\": 1}") }
    }

    // --- when to update ---

    @Test
    fun noOfferWhenInstalledIsCurrentOrNewer() {
        assertNull(UpdatePolicy.offer(manifest(), 12, "0.7.0"))
        assertNull(UpdatePolicy.offer(manifest(), 13, "0.8.0"))
    }

    @Test
    fun ordinaryUpdateCanBeDeclinedAndListsOnlyNewerNotes() {
        val offer = UpdatePolicy.offer(manifest(), 11, "0.6.0")!!
        assertNull(offer.force)
        assertEquals(listOf(12), offer.pending.map { it.versionCode })
        assertTrue(UpdatePolicy.shouldPrompt(offer, skippedCode = 0))
        assertFalse(UpdatePolicy.shouldPrompt(offer, skippedCode = 12))
        // Skipping 0.7.0 does not hide a later version.
        val later = UpdatePolicy.offer(manifest(versionCode = 13, versionName = "0.7.1"), 11, "0.6.0")!!
        assertTrue(UpdatePolicy.shouldPrompt(later, skippedCode = 12))
    }

    @Test
    fun securityReleaseInBetweenForcesTheUpdate() {
        val releases = listOf(
            ReleaseNotes(13, "0.7.1", "", listOf("修复显示问题")),
            ReleaseNotes(12, "0.7.0", "", listOf("修复登录凭据泄露"), security = true),
            ReleaseNotes(11, "0.6.0", "", listOf("自动检查更新")),
        )
        val m = manifest(versionCode = 13, versionName = "0.7.1", releases = releases)
        val offer = UpdatePolicy.offer(m, 11, "0.6.0")!!
        assertEquals(ForceReason.SECURITY, offer.force)
        assertEquals(listOf(13, 12), offer.pending.map { it.versionCode })
        assertTrue(UpdatePolicy.shouldPrompt(offer, skippedCode = 13))
        // Already past the security release: optional again.
        assertNull(UpdatePolicy.offer(m, 12, "0.7.0")!!.force)
    }

    @Test
    fun majorVersionForcesTheUpdate() {
        val byName = UpdatePolicy.offer(manifest(versionName = "1.0.0", releases = emptyList()), 11, "0.6.0")!!
        assertEquals(ForceReason.MAJOR, byName.force)
        val releases = listOf(ReleaseNotes(12, "0.7.0", "", listOf("重做日程页"), major = true))
        assertEquals(ForceReason.MAJOR, UpdatePolicy.offer(manifest(releases = releases), 11, "0.6.0")!!.force)
        assertEquals(1, UpdatePolicy.major("v1.2.3"))
        assertEquals(0, UpdatePolicy.major("dev"))
    }

    // --- network ---

    @Test
    fun fetchVerifiesTheServedManifest() {
        server.manifest = envelope(manifest())
        val fetched = client().fetch()
        assertEquals(12, fetched.manifest.versionCode)
        assertEquals(server.manifest, fetched.envelope)
        assertTrue(server.requests.single().startsWith("GET /updates/update.json"))
    }

    @Test
    fun fetchReportsMissingAndForgedManifests() {
        assertRefused("还没有发布版本") { client().fetch() }
        server.manifest = envelope(manifest()).replace("0.7.0", "9.9.9")
        assertRefused("签名无效") { client().fetch() }
        server.redirect = true
        assertRefused("HTTP 302") { client().fetch() }
    }

    @Test
    fun onlyHttpsOrLoopbackIsAccepted() {
        assertRefused("必须是 HTTPS") { UpdateClient("http://example.com/updates/", publicKey, PACKAGE) }
        assertEquals("https://example.com/u/", UpdateClient("https://example.com/u", publicKey, PACKAGE).base.toString())
    }

    @Test
    fun downloadChecksSizeAndHash() {
        server.apk = apkBytes
        val m = manifest()
        val target = File(dir, "app.apk")
        var last = 0L
        client().download(m, target) { read, total -> assertEquals(apkBytes.size.toLong(), total); last = read }
        assertEquals(apkBytes.size.toLong(), last)
        assertTrue(apkBytes.contentEquals(target.readBytes()))
        assertEquals("GET /updates/apk/app-12.apk", server.requests.last())
        // A file that already matches is not downloaded again.
        val before = server.requests.size
        client().download(m, target)
        assertEquals(before, server.requests.size)
    }

    @Test
    fun corruptedOrOversizedDownloadsLeaveNoFile() {
        server.apk = apkBytes.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
        val target = File(dir, "app.apk")
        assertRefused("校验失败") { client().download(manifest(), target) }
        assertFalse(target.exists())
        assertFalse(File(dir, "app.apk.part").exists())

        server.apk = apkBytes + ByteArray(10)
        assertRefused("大小") { client().download(manifest(), target) }
        assertFalse(target.exists())

        server.apk = apkBytes.copyOf(1000)
        assertRefused("没有下载完整") { client().download(manifest(), target) }
        assertFalse(target.exists())
    }

    @Test
    fun throwingFromProgressCancelsTheDownload() {
        server.apk = apkBytes
        val target = File(dir, "app.apk")
        try {
            client().download(manifest(), target) { _, _ -> throw IllegalStateException("cancelled") }
            fail("download should stop")
        } catch (e: IllegalStateException) {
            assertEquals("cancelled", e.message)
        }
        assertFalse(target.exists())
        assertFalse(File(dir, "app.apk.part").exists())
    }

    private fun assertRefused(expected: String, block: () -> Unit) {
        try {
            block()
            fail("expected UpdateException containing \"$expected\"")
        } catch (e: UpdateException) {
            assertNotNull(e.message)
            assertTrue("\"${e.message}\" should contain \"$expected\"", e.message!!.contains(expected))
        }
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val PACKAGE = "cn.edu.ustc.scheduler"
    }
}

/** Serves /updates/update.json and /updates/apk/<name> like the nginx container does. */
class FakeUpdateServer : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val base: String get() = "http://127.0.0.1:${server.address.port}/updates/"
    val requests = ArrayList<String>()
    var manifest: String? = null
    var apk: ByteArray? = null
    var redirect = false

    init {
        server.createContext("/") { x ->
            requests += x.requestMethod + " " + x.requestURI
            val path = x.requestURI.path
            val body: ByteArray? = when {
                redirect -> null
                path == "/updates/update.json" -> manifest?.toByteArray(Charsets.UTF_8)
                path.startsWith("/updates/apk/") -> apk
                else -> null
            }
            when {
                redirect -> {
                    x.responseHeaders.add("Location", "https://example.com/update.json")
                    x.sendResponseHeaders(302, -1)
                }
                body == null -> x.sendResponseHeaders(404, -1)
                else -> {
                    x.sendResponseHeaders(200, body.size.toLong())
                    x.responseBody.use { it.write(body) }
                }
            }
            x.close()
        }
        server.start()
    }

    override fun close() = server.stop(0)
}
