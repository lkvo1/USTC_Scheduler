package cn.edu.ustc.scheduler.feature.triage

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import cn.edu.ustc.scheduler.feature.shell.closeCrashedWebPage
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.edu.ustc.scheduler.campus.CasClient
import cn.edu.ustc.scheduler.feature.campus.CredentialVault
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import cn.edu.ustc.scheduler.ui.components.ShellTopBar
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

/** The student selects and copies their own key in the official console. No page script or JS bridge reads keys. */
class TokenPlanActivity : ComponentActivity() {
    private val console = "https://llm.ustc.edu.cn"
    private val hosts = setOf("llm.ustc.edu.cn", "id.ustc.edu.cn", "passport.ustc.edu.cn")
    private var browser: WebView? = null
    private var onConsole by mutableStateOf(false)
    private var hint by mutableStateOf("在学校控制台复制自己的项目密钥，然后点「导入已复制的密钥」。")

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableShellEdgeToEdge()
        setContent { UstcTheme {
            Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                ShellTopBar("科大词元计划", onBack = ::finish)
                Text(hint, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = UstcTheme.typography.bodySmall,
                    color = UstcTheme.colors.onSurfaceVariant)
                FilledTonalButton(onClick = ::importKey, enabled = onConsole, modifier = Modifier.padding(horizontal = 16.dp)) { Text("导入已复制的密钥") }
                AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                    WebView(context).apply {
                        browser = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        webViewClient = object : WebViewClient() {
                            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                                browser = null
                                return closeCrashedWebPage(view, "词元计划页面已关闭，请重新打开。")
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                request.url.scheme != "https" || request.url.host !in hosts || request.url.userInfo != null || request.url.port !in setOf(-1, 443)
                            override fun onPageStarted(view: WebView, url: String?, icon: android.graphics.Bitmap?) {
                                onConsole = false
                            }
                            override fun onPageFinished(view: WebView, url: String?) {
                                onConsole = url?.let(Uri::parse)?.let { it.scheme == "https" && it.host == "llm.ustc.edu.cn" && it.port in setOf(-1, 443) } == true
                            }
                        }
                        val cookies = CookieManager.getInstance()
                        WebStorage.getInstance().deleteOrigin(console)
                        cookies.removeAllCookies {
                            if (isFinishing || isDestroyed) return@removeAllCookies
                            val tgc = CredentialVault(context).loadTgc()?.takeIf { it.isNotBlank() && it.all { ch -> ch.code in 33..126 && ch != ';' } }
                            if (tgc == null) loadUrl(console) else cookies.setCookie(CasClient.LOGIN_URL,
                                "${CasClient.TGC_COOKIE}=$tgc; Path=/; Secure; HttpOnly") {
                                if (!isFinishing && !isDestroyed) loadUrl(console)
                            }
                        }
                    }
                })
            }
        } }
    }

    private fun importKey() {
        if (!onConsole || !hasWindowFocus()) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        val key = if (clip != null && clip.itemCount == 1) clip.getItemAt(0).text?.toString()?.trim() else null
        if (key == null || !key.matches(Regex("""sk-[A-Za-z0-9._-]{8,512}"""))) {
            hint = "剪贴板里没有完整的项目密钥。请在学校控制台复制后再导入。"
            return
        }
        setResult(Activity.RESULT_OK, Intent().putExtra(KEY, key))
        finish()
    }

    override fun onDestroy() {
        browser?.stopLoading()
        browser?.destroy()
        browser = null
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteOrigin(console)
        super.onDestroy()
    }

    companion object { const val KEY = "token_plan_personal_key" }
}
