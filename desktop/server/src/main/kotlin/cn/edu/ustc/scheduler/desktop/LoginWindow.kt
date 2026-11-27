package cn.edu.ustc.scheduler.desktop

import cn.edu.ustc.scheduler.campus.CasClient
import java.net.CookieHandler
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import javafx.animation.KeyFrame
import javafx.animation.Timeline
import javafx.application.Platform
import javafx.scene.Scene
import javafx.scene.control.Label
import javafx.scene.layout.BorderPane
import javafx.scene.web.WebView
import javafx.stage.Stage
import javafx.util.Duration

/** Isolated process. Its WebKit session never becomes the service's default cookie handler. */
internal fun loginWindow() {
    val cookies = CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
    CookieHandler.setDefault(cookies)
    val profile = Files.createTempDirectory("woke-campus-")
    Runtime.getRuntime().addShutdownHook(Thread { profile.toFile().deleteRecursively() })
    Platform.startup {
        val view = WebView()
        val bar =
            Label(CasClient.LOGIN_URL).apply { style = "-fx-padding: 8 16; -fx-font-size: 13px;" }
        val window =
            Stage().apply {
                title = "蜗壳日程 · 科大统一身份认证"
                scene = Scene(BorderPane(view, bar, null, null, null), 920.0, 720.0)
            }
        val engine = view.engine
        engine.userDataDirectory = profile.toFile()
        engine.loadWorker.stateProperty().addListener { _, _, state ->
            if (state == javafx.concurrent.Worker.State.FAILED) {
                bar.text = "学校页面未能载入，请检查校园网络，关闭窗口后重试"
                println("WOKE_LOGIN_FAILED")
            } else if (
                state == javafx.concurrent.Worker.State.SUCCEEDED &&
                    engine.location.startsWith(CasClient.DEFAULT_BASE + "/")
            ) {
                println("WOKE_LOGIN_READY")
            }
        }
        engine.locationProperty().addListener { _, _, location ->
            val uri = runCatching { URI(location) }.getOrNull()
            bar.text = uri?.let { "${it.scheme}://${it.host}${it.path.orEmpty()}" }.orEmpty()
            if (
                uri?.scheme != "https" ||
                    (uri.host != "ustc.edu.cn" && uri.host?.endsWith(".ustc.edu.cn") != true)
            ) {
                engine.loadWorker.cancel()
                bar.text = "登录窗口仅打开科大的 HTTPS 页面"
            }
        }
        val watch = Timeline()
        watch.keyFrames.add(
            KeyFrame(
                Duration.millis(450.0),
                javafx.event.EventHandler {
                    val ticket =
                        cookies.cookieStore.get(URI(CasClient.LOGIN_URL)).firstOrNull {
                            it.name == CasClient.TGC_COOKIE &&
                                !it.hasExpired() &&
                                it.value.isNotBlank()
                        }
                    if (ticket != null) {
                        watch.stop()
                        println(
                            "WOKE_SIGNED_IN " +
                                Base64.getEncoder().encodeToString(ticket.value.toByteArray())
                        )
                        window.close()
                    }
                },
            )
        )
        watch.cycleCount = Timeline.INDEFINITE
        window.setOnHidden {
            watch.stop()
            Platform.exit()
        }
        window.show()
        engine.load(CasClient.LOGIN_URL)
        watch.play()
    }
}

internal fun javaProcess(
    vararg args: String,
    classpath: String = System.getProperty("java.class.path"),
): ProcessBuilder {
    val binary = if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java"
    return ProcessBuilder(
        listOf(
            Path.of(System.getProperty("java.home"), "bin", binary).toString(),
            "-cp",
            classpath,
            "cn.edu.ustc.scheduler.desktop.LauncherKt",
        ) + args
    )
}
