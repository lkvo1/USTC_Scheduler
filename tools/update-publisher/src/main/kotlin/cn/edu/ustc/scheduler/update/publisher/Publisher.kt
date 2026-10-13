package cn.edu.ustc.scheduler.update.publisher

import cn.edu.ustc.scheduler.update.ApkFile
import cn.edu.ustc.scheduler.update.ManifestSignature
import cn.edu.ustc.scheduler.update.ReleaseNotes
import cn.edu.ustc.scheduler.update.SignedManifest
import cn.edu.ustc.scheduler.update.UpdateClient
import cn.edu.ustc.scheduler.update.UpdateManifest
import org.json.JSONArray
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.system.exitProcess

/** How many releases' notes the manifest carries; older ones only matter to very stale installs. */
private const val MAX_RELEASES = 20

private const val USAGE = """用法：
  keygen  --out <私钥.pem>
          生成 ECDSA P-256 清单签名密钥（PKCS#8 PEM），打印要写进 gradle.properties 的 updatePublicKey。
  package --apk <release.apk> --version-code <n> --version-name <x> --package <包名>
          --releases <release/releases.json> --key <私钥.pem> --public-key <Base64> --out <目录>
          在 <目录> 下生成 update.json 和 apk/，即服务器网站根目录的内容。
  check   --base-url <https://.../> --public-key <Base64> --package <包名> [--download false]
          [--trust <证书.pem>,<证书.pem>]
          像 App 一样拉取 update.json、验签，再下载安装包核对大小和 SHA-256。--trust 时只信任
          这些证书（App 在 res/raw/update_cert_*.pem 里固定信任的那几张）。"""

fun main(args: Array<String>) {
    try {
        val options = options(args.drop(1))
        when (args.firstOrNull()) {
            "keygen" -> keygen(File(options.require("out")))
            "package" -> {
                val result = Publisher.packageRelease(
                    apk = File(options.require("apk")),
                    versionCode = options.require("version-code").toInt(),
                    versionName = options.require("version-name"),
                    packageName = options.require("package"),
                    releases = Publisher.readReleases(File(options.require("releases")).readText()),
                    privateKeyPem = File(options.require("key")).readText(),
                    publicKey = options.require("public-key"),
                    out = File(options.require("out")),
                )
                val m = result.manifest
                val latest = m.releases.first()
                println("已生成 ${result.out.path}")
                println("  版本：${m.versionName}（versionCode ${m.versionCode}）")
                println("  强制：" + listOfNotNull("安全更新".takeIf { latest.security }, "大版本".takeIf { latest.major }).ifEmpty { listOf("否") }.joinToString("、"))
                println("  安装包：${m.apk.path}，${m.apk.size} 字节")
                println("  SHA-256：${m.apk.sha256}")
            }
            "check" -> check(
                UpdateClient(
                    options.require("base-url"), options.require("public-key"), options.require("package"),
                    sslSocketFactory = options["trust"]?.let { pinnedTls(it) },
                ),
                download = options["download"] != "false",
            )
            else -> {
                System.err.println(USAGE)
                exitProcess(2)
            }
        }
    } catch (e: Exception) {
        System.err.println("错误：" + (e.message ?: e.javaClass.simpleName))
        exitProcess(1)
    }
}

/**
 * TLS that trusts only the given PEM certificates (comma-separated paths), standing in for the
 * app's network_security_config.xml pins on the update host.
 */
private fun pinnedTls(paths: String): SSLSocketFactory {
    val factory = CertificateFactory.getInstance("X.509")
    val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
    paths.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, path ->
        File(path).inputStream().use { store.setCertificateEntry("pin$i", factory.generateCertificate(it)) }
    }
    val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
    return SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory
}

/** Fetches and verifies a published site exactly as the app does, including the APK download. */
private fun check(client: UpdateClient, download: Boolean) {
    val m = client.fetch().manifest
    println("${client.base}${UpdateClient.MANIFEST}：签名有效，${m.versionName}（versionCode ${m.versionCode}）")
    if (!download) return
    val tmp = File.createTempFile("update-check", ".apk")
    try {
        tmp.delete()
        client.download(m, tmp)
        println("${client.apkUrl(m)}：${m.apk.size} 字节，SHA-256 一致")
    } finally {
        tmp.delete()
    }
}

private fun keygen(out: File) {
    require(!out.exists()) { "$out 已存在，不会覆盖已有的签名密钥" }
    out.absoluteFile.parentFile.mkdirs()
    val pair = ManifestSignature.generateKeyPair()
    val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pair.private.encoded)
    out.writeText("-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n")
    println("私钥已写入 $out（只保存在这台电脑上，并另外备份）。")
    println("updatePublicKey=" + Base64.getEncoder().encodeToString(pair.public.encoded))
}

private fun options(args: List<String>): Map<String, String> {
    val map = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        val key = args[i]
        require(key.startsWith("--") && i + 1 < args.size) { "参数格式不对：$key\n$USAGE" }
        map[key.removePrefix("--")] = args[i + 1]
        i += 2
    }
    return map
}

private fun Map<String, String>.require(key: String): String = this[key] ?: throw IllegalArgumentException("缺少 --$key\n$USAGE")

class Packaged(val out: File, val manifest: UpdateManifest)

object Publisher {
    fun readReleases(json: String): List<ReleaseNotes> {
        val array = JSONArray(json)
        return (0 until array.length()).map { ReleaseNotes.parse(array.getJSONObject(it)) }
    }

    /**
     * Writes `<out>/update.json` and `<out>/apk/<name>.apk`. The release being published must have
     * an entry in releases.json with the same version name and at least one note, and the private
     * key must match the public key the app embeds, so a mismatch fails here instead of on phones.
     */
    fun packageRelease(
        apk: File,
        versionCode: Int,
        versionName: String,
        packageName: String,
        releases: List<ReleaseNotes>,
        privateKeyPem: String,
        publicKey: String,
        out: File,
    ): Packaged {
        require(apk.isFile) { "找不到安装包 $apk" }
        val current = releases.firstOrNull { it.versionCode == versionCode }
            ?: throw IllegalArgumentException("release/releases.json 里没有 versionCode $versionCode 的更新说明")
        require(current.versionName == versionName) { "releases.json 里 $versionCode 的版本名是 ${current.versionName}，安装包是 $versionName" }
        require(current.notes.isNotEmpty()) { "$versionName 的更新说明是空的" }

        out.deleteRecursively()
        val name = "apk/ustc-scheduler-$versionName-$versionCode.apk"
        val target = File(out, name)
        target.parentFile.mkdirs()
        apk.copyTo(target)

        val manifest = UpdateManifest(
            packageName = packageName,
            versionCode = versionCode,
            versionName = versionName,
            apk = ApkFile(name, target.length(), UpdateClient.sha256(target)),
            releases = releases.filter { it.versionCode <= versionCode }.sortedByDescending { it.versionCode }.take(MAX_RELEASES),
        )
        val json = manifest.toJson()
        val signature = ManifestSignature.sign(json.toByteArray(Charsets.UTF_8), pkcs8(privateKeyPem))
        val envelope = SignedManifest.wrap(json, signature)
        // The same check the app runs, with the key the app will be built with.
        try {
            SignedManifest.open(envelope, publicKey, packageName)
        } catch (e: Exception) {
            throw IllegalStateException("签名私钥和 gradle.properties 里的 updatePublicKey 不匹配（${e.message}）", e)
        }
        File(out, UpdateClient.MANIFEST).writeText(envelope)
        return Packaged(out, manifest)
    }

    private fun pkcs8(pem: String): ByteArray {
        require(pem.contains("BEGIN PRIVATE KEY")) { "私钥不是 PKCS#8 PEM（应以 -----BEGIN PRIVATE KEY----- 开头）" }
        val body = pem.lineSequence().filterNot { it.startsWith("-----") }.joinToString("").trim()
        return Base64.getDecoder().decode(body)
    }
}
