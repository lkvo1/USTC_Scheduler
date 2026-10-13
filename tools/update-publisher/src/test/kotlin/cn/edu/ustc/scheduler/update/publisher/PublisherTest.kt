package cn.edu.ustc.scheduler.update.publisher

import cn.edu.ustc.scheduler.update.ManifestSignature
import cn.edu.ustc.scheduler.update.SignedManifest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class PublisherTest {
    private val dir: File = Files.createTempDirectory("publisher-test").toFile()
    private val keys = ManifestSignature.generateKeyPair()
    private val publicKey = Base64.getEncoder().encodeToString(keys.public.encoded)
    private val pem = "-----BEGIN PRIVATE KEY-----\n" +
        Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keys.private.encoded) + "\n-----END PRIVATE KEY-----\n"
    private val apk = File(dir, "app-release.apk").apply { writeBytes(ByteArray(4096) { it.toByte() }) }
    private val releases = Publisher.readReleases(
        """
        [
          {"versionCode": 12, "versionName": "0.7.0", "date": "2026-11-01", "notes": ["未来版本"]},
          {"versionCode": 11, "versionName": "0.6.0", "date": "2026-10-13", "security": true, "notes": ["自动检查更新", "修复 \"引号\" 和 </script>"]},
          {"versionCode": 10, "versionName": "0.5.0", "date": "2026-10-11", "notes": ["教务课表"]}
        ]
        """.trimIndent(),
    )

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun pack(versionName: String = "0.6.0", publicKey: String = this.publicKey) = Publisher.packageRelease(
        apk, 11, versionName, "cn.edu.ustc.scheduler", releases, pem, publicKey, File(dir, "site"),
    )

    @Test
    fun packagedSiteOpensWithThePublicKey() {
        val result = pack()
        val envelope = File(dir, "site/update.json").readText()
        val manifest = SignedManifest.open(envelope, publicKey, "cn.edu.ustc.scheduler")
        assertEquals(result.manifest, manifest)
        // Future entries in releases.json are left out; notes keep quotes and Chinese intact.
        assertEquals(listOf(11, 10), manifest.releases.map { it.versionCode })
        assertEquals("修复 \"引号\" 和 </script>", manifest.releases.first().notes[1])
        assertTrue(manifest.releases.first().security)
        val copied = File(dir, "site/" + manifest.apk.path)
        assertTrue(apk.readBytes().contentEquals(copied.readBytes()))
        assertEquals("apk/ustc-scheduler-0.6.0-11.apk", manifest.apk.path)
    }

    @Test
    fun refusesMismatchedVersionsAndKeys() {
        expectFailure("0.6.0") { pack(versionName = "0.6.1") }
        val other = Base64.getEncoder().encodeToString(ManifestSignature.generateKeyPair().public.encoded)
        expectFailure("不匹配") { pack(publicKey = other) }
        expectFailure("没有 versionCode 9") {
            Publisher.packageRelease(apk, 9, "0.4.0", "cn.edu.ustc.scheduler", releases, pem, publicKey, File(dir, "site"))
        }
    }

    private fun expectFailure(expected: String, block: () -> Unit) {
        try {
            block()
            fail("expected a failure containing \"$expected\"")
        } catch (e: RuntimeException) {
            assertTrue("\"${e.message}\" should contain \"$expected\"", e.message.orEmpty().contains(expected))
        }
    }
}
