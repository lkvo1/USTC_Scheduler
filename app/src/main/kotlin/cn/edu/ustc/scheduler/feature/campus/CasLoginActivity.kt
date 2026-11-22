package cn.edu.ustc.scheduler.feature.campus

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import cn.edu.ustc.scheduler.feature.shell.closeCrashedWebPage
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import cn.edu.ustc.scheduler.BuildConfig
import cn.edu.ustc.scheduler.campus.CampusHttp
import cn.edu.ustc.scheduler.campus.CasClient
import cn.edu.ustc.scheduler.feature.home.HomeEmbed
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Sign-in through the official id.ustc.edu.cn page in a WebView. The user types the password
 * (and any captcha) into the university's page; the app only reads the resulting SOURCEID_TGC
 * cookie, checks it, stores it encrypted and then clears the WebView's cookies.
 *
 * Plain Views on purpose, not Compose: hosted in a Compose AndroidView, every character typed
 * into the page's fields landed before the previous one ("PB" became "BP") with every input
 * method, while the same page worked in the phone's browser. An ordinary view hierarchy gives
 * the WebView the same input path as a browser.
 */
class CasLoginActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var checking = false
    private var webView: WebView? = null
    private lateinit var status: TextView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        val palette = HomeEmbed.palette(this)
        fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
        }
        // The moss Material top app bar of the Compose pages (ShellTopBar): back arrow and title.
        val header = FrameLayout(this).apply { setBackgroundColor(palette.shell) }
        header.addView(
            ImageView(this).apply {
                setImageResource(cn.edu.ustc.scheduler.designsystem.R.drawable.ustc_ic_back)
                imageTintList = ColorStateList.valueOf(palette.onShell)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = "返回"
                val ripple = TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }
                setBackgroundResource(ripple.resourceId)
                isClickable = true
                isFocusable = true
                setOnClickListener { finish() }
            },
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(4) },
        )
        header.addView(
            TextView(this).apply {
                text = "统一身份认证"
                textSize = 21f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(palette.onShell)
            },
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(64) },
        )
        root.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { height = WRAP_CONTENT })
        header.minimumHeight = dp(64)
        status = TextView(this).apply {
            text = "请在统一身份认证页面登录。密码只在学校页面里输入，蜗壳不会读取或保存。"
            textSize = 13f
            setTextColor(palette.secondaryLabel)
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }
        root.addView(status)

        val web = WebView(this).apply {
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
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    webView = null
                    return closeCrashedWebPage(view, "登录页已关闭，请重新登录。")
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // Stay on the university's sites; anything else is not part of signing in.
                    val host = request.url.host.orEmpty()
                    return !(host == "ustc.edu.cn" || host.endsWith(".ustc.edu.cn"))
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = checkCookie()
                override fun onPageFinished(view: WebView, url: String?) = checkCookie()
            }
        }
        webView = web
        root.addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)

        // Edge to edge (enforced from Android 15): pad for the system bars, and for the keyboard so
        // the page shrinks above it instead of being covered.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // The page's ground shows under a transparent navigation bar, without the system scrim.
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = !palette.dark
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            // The moss bar reaches under the status bar; the rest of the page starts below it.
            view.setPadding(bars.left, 0, bars.right, maxOf(bars.bottom, ime.bottom))
            header.setPadding(0, bars.top, 0, 0)
            header.minimumHeight = dp(64) + bars.top
            WindowInsetsCompat.CONSUMED
        }

        // Start from a clean jar so an old cookie cannot be mistaken for a fresh login. Clearing
        // is asynchronous, so the page loads only once it is done.
        CookieManager.getInstance().removeAllCookies {
            if (webView === web && !isFinishing && !isDestroyed) web.loadUrl(CasClient.LOGIN_URL)
        }
    }

    private fun checkCookie() {
        if (checking) return
        val tgc = readTgc() ?: return
        checking = true
        status.text = "已登录，正在验证…"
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
                    status.text = "登录状态验证失败，请重试；如果反复失败，请检查网络。"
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
