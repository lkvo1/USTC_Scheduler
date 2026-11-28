package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.triage.*
import com.github.javakeyring.Keyring
import java.net.URI
import java.nio.file.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

internal fun digest(s: String) =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))

internal class Secrets(dir: Path, private val openKeyring: () -> Keyring? = { Keyring.create() }) {
    private val service = "WokeScheduler-" + digest(dir.toRealPath().toString()).take(24)
    private val labels = dir.resolve("credential-labels.txt")
    private val memory = ConcurrentHashMap<String, String>()
    private val ring by lazy { runCatching { openKeyring() }.getOrNull() }

    @Synchronized
    fun read(name: String): String =
        memory.getOrPut(name) {
            runCatching { ring?.getPassword(service, name) }.getOrNull().orEmpty()
        }

    @Synchronized
    fun save(name: String, value: String): Boolean {
        memory[name] = value
        return runCatching {
                val backend = ring ?: return false
                if (value.isEmpty()) backend.deletePassword(service, name)
                else {
                    val names =
                        if (Files.exists(labels)) Files.readAllLines(labels).toMutableSet()
                        else mutableSetOf()
                    if (names.add(name))
                        Files.writeString(
                            labels,
                            name + "\n",
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND,
                        )
                    backend.setPassword(service, name, value)
                }
            }
            .isSuccess
    }
}

internal class Imports(private val db: Store, private val secrets: Secrets) {
    private val random = SecureRandom()
    private val key by lazy {
        val file = db.directory.resolve("queue.key")
        if (!Files.exists(file)) {
            val temp = Files.createTempFile(db.directory, ".queue-", null)
            Files.write(temp, ByteArray(32).also(random::nextBytes))
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE)
        }
        SecretKeySpec(Files.readAllBytes(file), "AES")
    }

    private fun crypt(mode: Int, bytes: ByteArray, iv: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, key, GCMParameterSpec(128, iv))
            doFinal(bytes)
        }

    fun settings() =
        db.get("settings", "model")
            ?: obj(
                "base" to "https://api.llm.ustc.edu.cn/v1",
                "model" to "",
                "protocol" to "OPENAI",
            )

    private fun config(s: JSONObject) =
        LlmConfig(
            LlmProtocol.valueOf(s.getString("protocol")),
            s.getString("base"),
            s.getString("model"),
            secrets.read("model-" + digest(s.getString("base"))),
        )

    fun publicSettings(): JSONObject =
        settings().also { it.put("hasKey", config(it).apiKey.isNotBlank()) }

    fun configure(data: JSONObject): JSONObject {
        val uri = URI(data.getString("base").trim().trimEnd('/'))
        require(
            uri.host != null &&
                uri.userInfo == null &&
                uri.query == null &&
                uri.fragment == null &&
                (uri.scheme == "https" ||
                    (uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1")))
        ) {
            "请使用 HTTPS 模型地址或本机服务"
        }
        val s =
            obj(
                "base" to uri.toASCIIString(),
                "model" to data.optString("model").trim(),
                "protocol" to LlmProtocol.valueOf(data.optString("protocol", "OPENAI")).name,
            )
        val saved =
            data
                .optString("key")
                .takeIf { it.isNotBlank() }
                ?.let { secrets.save("model-" + digest(uri.toASCIIString()), it) }
        db.put("settings", "model", s)
        return publicSettings().put("sessionOnly", saved == false)
    }

    fun models(): JSONArray {
        val cfg = config(settings())
        require(cfg.apiKey.isNotBlank()) { "请先填写模型个人密钥" }
        return JSONArray(ModelCatalog().list(cfg))
    }

    fun enqueue(data: JSONObject): JSONObject {
        val s = settings()
        require(
            s.getString("model").isNotBlank() &&
                data.getString("model") == s.getString("model") &&
                data.getString("base") == s.getString("base")
        ) {
            "请先确认识别所用的模型和地址"
        }
        val bytes = Base64.getDecoder().decode(data.getString("jpeg"))
        require(
            bytes.size in 3..4_000_000 && bytes[0] == (-1).toByte() && bytes[1] == (-40).toByte()
        ) {
            "请选择 JPEG 图片"
        }
        val iv = ByteArray(12).also(random::nextBytes)
        val job =
            obj(
                "selected" to data.getLong("selected"),
                "model" to s,
                "next" to 0,
                "status" to "等待识别",
                "encrypted" to
                    Base64.getEncoder().encodeToString(iv + crypt(Cipher.ENCRYPT_MODE, bytes, iv)),
            )
        return publicJob(db.put("jobs", UUID.randomUUID().toString(), job))
    }

    fun jobs() = db.list("jobs").map(::publicJob).sortedByDescending { it.optLong("selected") }

    private fun publicJob(row: JSONObject) =
        obj(
            "id" to row.getString("id"),
            "selected" to row.getLong("selected"),
            "status" to row.getString("status"),
            "candidates" to row.optJSONArray("candidates"),
            "added" to row.optInt("added"),
            "skipped" to row.optInt("skipped"),
            "model" to row.getJSONObject("model").getString("model"),
        )

    fun confirm(id: String, selection: JSONArray): JSONObject =
        db.transaction {
            val job = db.get("jobs", id) ?: error("这条识别记录已移除")
            db.get("receipts", id)?.let {
                return@transaction it
            }
            val rows = job.optJSONArray("candidates") ?: error("这张图片没有待确认的结果")
            val indices =
                (0 until selection.length())
                    .map { selection.get(it) }
                    .filterIsInstance<Int>()
                    .distinct()
            require(
                indices.isNotEmpty() &&
                    indices.size == selection.length() &&
                    indices.all { it in 0 until rows.length() }
            ) {
                "请选择要添加的日程"
            }
            val receipt = db.importRows(indices.map(rows::getJSONObject))
            db.put("receipts", id, receipt)
            job.remove("candidates")
            db.put(
                "jobs",
                id,
                job.put("added", receipt.getInt("added"))
                    .put("skipped", receipt.getInt("skipped"))
                    .put("status", "已完成"),
            )
            receipt
        }

    fun process(now: Long = System.currentTimeMillis()) {
        for (job in db.list("jobs").filter { it.has("encrypted") && it.optLong("next") <= now }) {
            val id = job.getString("id")
            val cfg = config(job.getJSONObject("model"))
            try {
                require(cfg.ready)
                val bytes = Base64.getDecoder().decode(job.getString("encrypted"))
                val jpeg =
                    crypt(
                        Cipher.DECRYPT_MODE,
                        bytes.copyOfRange(12, bytes.size),
                        bytes.copyOfRange(0, 12),
                    )
                val monday =
                    db.get("campus", "snapshot")
                        ?.optJSONObject("semester")
                        ?.optString("firstMonday")
                        ?.takeIf { it.isNotBlank() }
                        ?.let(java.time.LocalDate::parse)
                val result =
                    VisionOcr(zone = zone)
                        .schedules(cfg, jpeg, "图片识别", job.getLong("selected"), monday)
                check(result.error == null)
                db.transaction {
                    if (db.get("jobs", id) == null) return@transaction
                    job.remove("encrypted")
                    if (result.tasks.isEmpty()) {
                        job.put("status", "未识别到日程")
                    } else {
                        job.put("candidates", JSONArray(result.tasks.map { it.entry() }))
                        job.put("status", "待确认")
                    }
                    db.put("jobs", id, job)
                }
            } catch (e: Exception) {
                db.transaction {
                    if (db.get("jobs", id) != null)
                        db.put(
                            "jobs",
                            id,
                            job.put(
                                    "status",
                                    if (!cfg.ready) "等待模型密钥"
                                    else if ((e as? TriageApiException)?.status in listOf(401, 403))
                                        "模型鉴权失败"
                                    else "等待重试",
                                )
                                .put("next", now + 300000),
                        )
                }
            }
        }
    }
}
