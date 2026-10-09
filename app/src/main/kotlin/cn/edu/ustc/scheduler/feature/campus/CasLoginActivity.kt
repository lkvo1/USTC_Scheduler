package cn.edu.ustc.scheduler.feature.campus

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.edu.ustc.scheduler.campus.CampusHttp
import cn.edu.ustc.scheduler.campus.CasClient
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import java.util.concurrent.Executors

/**
 * Sign-in through the official id.ustc.edu.cn page in a WebView. The user types the password
 * (and any captcha) into the university's page; the app only reads the resulting SOURCEID_TGC
 * cookie, checks it, stores it encrypted and then clears the WebView's cookies.
 */
class CasLoginActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var status by mutableStateOf("请在统一身份认证页面登录。密码只在学校页面里输入，蜗壳不会读取或保存。")
    private var checking = false
    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (cn.edu.ustc.scheduler.BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        setContent {
            UstcTheme {
                val colors = UstcTheme.colors
                Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()) {
                    Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp)) {
                        Text(
                            "‹ 取消",
                            style = UstcTheme.typography.body,
                            color = colors.accent,
                            modifier = Modifier.align(Alignment.CenterStart).clickable(role = Role.Button) { finish() }.padding(8.dp),
                        )
                        Text("统一身份认证", style = UstcTheme.typography.headline, color = colors.label, modifier = Modifier.align(Alignment.Center))
                    }
                    Text(
                        status,
                        style = UstcTheme.typography.footnote,
                        color = colors.secondaryLabel,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        factory = { context ->
                            WebView(context).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                // Tablet WebViews omit "Mobile" from the user agent and the CAS page then serves a
                                // desktop layout wider than the screen; ask for the phone layout instead.
                                if (!settings.userAgentString.contains("Mobile")) {
                                    settings.userAgentString = settings.userAgentString.replace("Safari/", "Mobile Safari/")
                                }
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        // Stay on the university's sites; anything else is not part of signing in.
                                        val host = request.url.host.orEmpty()
                                        return !(host == "ustc.edu.cn" || host.endsWith(".ustc.edu.cn"))
                                    }

                                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = checkCookie()
                                    override fun onPageFinished(view: WebView, url: String?) = checkCookie()
                                }
                                webView = this
                                // Start from a clean jar so an old cookie cannot be mistaken for a fresh
                                // login. Clearing is asynchronous, so the page loads only once it is done.
                                CookieManager.getInstance().removeAllCookies { loadUrl(CasClient.LOGIN_URL) }
                            }
                        },
                    )
                }
            }
        }
    }

    private fun checkCookie() {
        if (checking) return
        val tgc = readTgc() ?: return
        checking = true
        status = "已登录，正在验证…"
        val userAgent = webView?.settings?.userAgentString ?: CampusHttp.DEFAULT_USER_AGENT
        worker.execute {
            val valid = runCatching { CasClient(CampusHttp(userAgent), tgc).isValid() }.getOrDefault(false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (valid) {
                    CampusRepository.onLoggedIn(this, tgc)
                    CookieManager.getInstance().removeAllCookies(null)
                    setResult(RESULT_OK)
                    finish()
                } else {
                    checking = false
                    status = "登录状态验证失败，请重试；如果反复失败，请检查网络。"
                }
            }
        }
    }

    private fun readTgc(): String? {
        val header = CookieManager.getInstance().getCookie(CasClient.LOGIN_URL) ?: return null
        return header.split(';').map { it.trim() }
            .firstOrNull { it.startsWith(CasClient.TGC_COOKIE + "=") }
            ?.substringAfter('=')?.takeIf { it.isNotBlank() }
    }

    override fun onDestroy() {
        webView?.destroy()
        webView = null
        worker.shutdown()
        super.onDestroy()
    }
}
