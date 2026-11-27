package cn.edu.ustc.scheduler.desktop

import java.awt.Desktop
import java.awt.FlowLayout
import java.awt.GraphicsEnvironment
import java.net.*
import java.nio.channels.FileChannel
import java.nio.file.*
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.swing.*
import kotlin.system.exitProcess
import org.json.JSONObject

internal fun proof(secret: String, challenge: String): String =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        java.util.HexFormat.of().formatHex(doFinal(challenge.toByteArray()))
    }

private fun directory(): Path {
    val home = Path.of(System.getProperty("user.home"))
    val os = System.getProperty("os.name")
    val path =
        System.getenv("WOKE_DATA_DIR")?.let(Path::of)
            ?: when {
                os.startsWith("Windows") ->
                    Path.of(
                        System.getenv("LOCALAPPDATA") ?: home.resolve("AppData/Local").toString(),
                        "WokeScheduler",
                    )
                os.startsWith("Mac") -> home.resolve("Library/Application Support/WokeScheduler")
                else ->
                    (System.getenv("XDG_DATA_HOME")?.let(Path::of) ?: home.resolve(".local/share"))
                        .resolve("woke-scheduler")
            }
    val dir = Files.createDirectories(path.toAbsolutePath()).toRealPath()
    if ("posix" in dir.fileSystem.supportedFileAttributeViews())
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
    return dir
}

private data class Instance(val port: Int, val secret: String) {
    val origin = "http://127.0.0.1:$port"

    fun call(action: String): JSONObject {
        val c =
            URI("$origin/control/$action").toURL().openConnection(Proxy.NO_PROXY)
                as HttpURLConnection
        c.connectTimeout = 1500
        c.readTimeout = 3000
        c.instanceFollowRedirects = false
        if (!action.startsWith("identity?")) {
            c.requestMethod = "POST"
            c.setRequestProperty("X-Woke-Control", secret)
            c.doOutput = true
            c.outputStream.close()
        }
        return try {
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    fun ready() {
        val c =
            URI("$origin/api/health").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        c.connectTimeout = 1500
        c.readTimeout = 3000
        c.instanceFollowRedirects = false
        try {
            check(
                JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optBoolean("ready")
            ) {
                "本机数据库尚未就绪"
            }
        } finally {
            c.disconnect()
        }
    }

    fun open() {
        ready()
        val url = URI("$origin/launch?ticket=" + call("open").getString("ticket"))
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))
            Desktop.getDesktop().browse(url)
        else
            ProcessBuilder("xdg-open", url.toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
    }
}

private fun active(dir: Path): Instance? =
    runCatching {
            val record = JSONObject(Files.readString(dir.resolve("instance.json")))
            val i = Instance(record.getInt("port"), record.getString("secret"))
            val challenge = nonce()
            check(i.call("identity?" + challenge).getString("proof") == proof(i.secret, challenge))
            i
        }
        .getOrNull()

private fun serve(dir: Path) {
    FileChannel.open(
            dir.resolve("instance.lock"),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
        .use { channel ->
            val lock = channel.tryLock() ?: return
            lock.use {
                val stop = CountDownLatch(1)
                val dbPath = dir.resolve("scheduler.sqlite")
                val stamp = dir.resolve("installed-version")
                val installed =
                    if (Files.isRegularFile(stamp)) Files.readString(stamp).trim() else ""
                if (installed != VERSION && Files.isRegularFile(dbPath) && Files.size(dbPath) > 0) {
                    Files.copy(
                        dbPath,
                        dir.resolve(
                            "scheduler-before-update-" + System.currentTimeMillis() + ".sqlite"
                        ),
                    )
                }
                val db = Store(dir)
                if (installed != VERSION) {
                    val temp = Files.createTempFile(dir, ".version-", null)
                    Files.writeString(temp, VERSION)
                    Files.move(
                        temp,
                        stamp,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
                val secret = nonce()
                val requested = (System.getenv("WOKE_WEB_PORT") ?: "4173").toInt()
                require(requested in 1..65535)
                fun bind(port: Int) = Service(db, port, secret) { stop.countDown() }
                val service =
                    try {
                        bind(requested)
                    } catch (_: BindException) {
                        bind(0)
                    }
                val info = dir.resolve("instance.json")
                val closed = AtomicBoolean()
                fun close() {
                    if (closed.compareAndSet(false, true)) {
                        Files.deleteIfExists(info)
                        service.close()
                    }
                }
                val hook = Thread { close() }
                Runtime.getRuntime().addShutdownHook(hook)
                try {
                    service.start()
                    val tmp = Files.createTempFile(dir, "launch-", null)
                    Files.writeString(
                        tmp,
                        obj("port" to URI(service.origin).port, "secret" to secret).toString(),
                    )
                    Files.move(
                        tmp,
                        info,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                    stop.await()
                } finally {
                    close()
                    runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
                }
            }
        }
}

/**
 * Gradle updates installDist jars in place. Give a live source build its own immutable classpath.
 */
private fun serviceClasspath(dir: Path): String {
    val classpath = System.getProperty("java.class.path")
    val entries = classpath.split(java.io.File.pathSeparator).map(Path::of)
    if (entries.none { it.toString().replace('\\', '/').contains("/build/install/woke/lib/") })
        return classpath
    val cache = Files.createDirectories(dir.resolve("runtime"))
    return entries.joinToString(java.io.File.pathSeparator) { jar ->
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        Files.newInputStream(jar).use { input ->
            java.security.DigestInputStream(input, hash).use {
                it.transferTo(java.io.OutputStream.nullOutputStream())
            }
        }
        val target =
            cache.resolve(java.util.HexFormat.of().formatHex(hash.digest()) + "-" + jar.fileName)
        if (!Files.exists(target)) {
            val temp = Files.createTempFile(cache, "copy-", null)
            try {
                Files.copy(jar, temp, StandardCopyOption.REPLACE_EXISTING)
                Files.move(
                    temp,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        target.toString()
    }
}

private fun start(dir: Path): Instance {
    active(dir)?.let {
        if (it.call("status").optString("version") == VERSION) {
            it.ready()
            return it
        }
        stop(dir)
    }
    val log = dir.resolve("service.log").toFile()
    val process =
        javaProcess("serve", classpath = serviceClasspath(dir))
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            .redirectError(ProcessBuilder.Redirect.appendTo(log))
            .start()
    repeat(160) {
        active(dir)?.let {
            it.ready()
            return it
        }
        if (!process.isAlive && process.exitValue() != 0) error("本机服务启动失败，请查看 $log")
        Thread.sleep(100)
    }
    error("本机服务尚未就绪，请查看 $log")
}

private fun stop(dir: Path) {
    active(dir)?.call("stop")
    FileChannel.open(
            dir.resolve("instance.lock"),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
        .use { channel ->
            repeat(160) {
                channel.tryLock()?.use {
                    return
                }
                Thread.sleep(50)
            }
        }
    error("服务还在退出，请稍后再试")
}

/** Only files owned by this application are eligible, including when WOKE_DATA_DIR was supplied. */
private fun uninstallData(dir: Path) {
    if (!Files.exists(dir.resolve("scheduler.sqlite"))) return
    val options = arrayOf("保留个人数据", "删除蜗壳日程数据")
    val answer =
        JOptionPane.showOptionDialog(
            null,
            "是否保留日程、来源设置、凭据和已下载的课程资料？\n" + dir.toString(),
            "管理蜗壳日程个人数据",
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.QUESTION_MESSAGE,
            null,
            options,
            options[0],
        )
    if (answer != 1) return
    stop(dir)
    FileChannel.open(dir.resolve("instance.lock"), StandardOpenOption.WRITE).use { channel ->
        val lock = channel.tryLock() ?: error("服务正在运行")
        lock.use {
            val labels = dir.resolve("credential-labels.txt")
            if (Files.isRegularFile(labels)) {
                val secrets = Secrets(dir)
                val failed =
                    Files.readAllLines(labels).distinct().filter { label ->
                        label.matches(Regex("campus|(mail|model)-[0-9a-f]{64}")) &&
                            !secrets.save(label, "")
                    }
                if (failed.isEmpty()) Files.delete(labels)
                else {
                    Files.write(labels, failed)
                    JOptionPane.showMessageDialog(
                        null,
                        "部分凭据未从系统凭据库移除，请在系统凭据管理器中检查 WokeScheduler 条目。",
                    )
                }
            }
            for ((name, pattern) in
                mapOf(
                    "downloads" to "[0-9a-f]{64}|download-.*",
                    "exports" to "[A-Za-z0-9_-]{43}",
                    "runtime" to "[0-9a-f]{64}-.+\\.jar|copy-.*",
                )) {
                val folder = dir.resolve(name)
                if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) continue
                Files.list(folder).use { paths ->
                    paths
                        .filter { it.fileName.toString().matches(Regex(pattern)) }
                        .forEach { Files.deleteIfExists(it) }
                }
                if (Files.list(folder).use { it.findAny().isEmpty }) Files.delete(folder)
            }
            val names =
                setOf(
                    "installed-version",
                    "scheduler.sqlite",
                    "scheduler.sqlite-wal",
                    "scheduler.sqlite-shm",
                    "scheduler.sqlite-journal",
                    "queue.key",
                    "service.log",
                )
            Files.list(dir).use { paths ->
                paths
                    .filter { path ->
                        path.fileName.toString().let {
                            it in names ||
                                it.matches(
                                    Regex("scheduler-before-(v[0-9]+|update)-[0-9]+\\.sqlite")
                                )
                        }
                    }
                    .forEach { Files.deleteIfExists(it) }
            }
        }
    }
}

private fun window(i: Instance) =
    SwingUtilities.invokeLater {
        val frame = JFrame("蜗壳日程")
        frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        frame.layout = FlowLayout(FlowLayout.LEFT, 16, 16)
        frame.add(JLabel("后台运行 · " + i.origin))
        frame.add(JButton("再次打开").apply { addActionListener { i.open() } })
        frame.add(
            JButton("退出蜗壳日程").apply {
                addActionListener {
                    i.call("stop")
                    frame.dispose()
                }
            }
        )
        frame.pack()
        frame.setLocationRelativeTo(null)
        frame.isVisible = true
    }

fun main(args: Array<String>) {
    try {
        if (args.firstOrNull() == "campus-login") {
            loginWindow()
            return
        }
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone))
        val dir = directory()
        val flags = args.filterNot { it == "web" }
        when (val action = flags.firstOrNull() ?: "launch") {
            "serve" -> serve(dir)
            "uninstall-data" -> uninstallData(dir)
            "status" ->
                active(dir)?.let { println("蜗壳日程 " + VERSION + " · 数据库已就绪 · " + it.origin) }
                    ?: println("蜗壳日程已停止")
            "stop" -> {
                stop(dir)
                println("蜗壳日程已停止")
            }
            "launch",
            "start",
            "dev" -> {
                val instance = start(dir)
                val preferred = (System.getenv("WOKE_WEB_PORT") ?: "4173").toInt()
                if (instance.port != preferred) println("端口 $preferred 已被占用，本次使用 ${instance.port}")
                println("蜗壳日程 " + VERSION + " · " + instance.origin)
                if ("--no-open" !in flags) instance.open()
                if (action == "launch" && !GraphicsEnvironment.isHeadless()) window(instance)
            }
            else -> error("用法：woke web start | status | stop | dev")
        }
    } catch (e: Exception) {
        System.err.println(e.message ?: "蜗壳日程启动失败")
        exitProcess(1)
    }
}
