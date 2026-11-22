package cn.edu.ustc.scheduler.feature.campus

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.*
import cn.edu.ustc.scheduler.feature.shell.closeCrashedWebPage
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.edu.ustc.scheduler.feature.shell.enableShellEdgeToEdge
import cn.edu.ustc.scheduler.ui.components.ShellTopBar
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.*
import kotlin.coroutines.resume

/** BB renders its own editor, upload fields, attempt restrictions and authoritative receipt. */
open class BbSubmissionActivity : ComponentActivity() {
    private var browser: WebView? = null
    private lateinit var formCookies: CookieManager
    private lateinit var formStorage: WebStorage
    private var opening: Job? = null
    private var selection: ValueCallback<Array<Uri>>? = null
    private var origin: Uri? = null
    private var loading by mutableStateOf(true)
    private var problem by mutableStateOf<String?>(null)
    private var leave by mutableStateOf(false)
    private var opened = false
    private var seededCookies = emptyList<String>()
    private val account by lazy { intent.getLongExtra("account", -1) }
    private val files = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = selection ?: return@registerForActivityResult
        selection = null
        val data = result.data
        val chosen = if (result.resultCode == Activity.RESULT_OK && data != null && onAssignment()) buildList {
            data.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add) }
            data.data?.let(::add)
        }.distinct().filter { uri -> uri.scheme == "content" && uri.authority != null &&
            uri.authority != "$packageName.bb.files" } else emptyList()
        callback.onReceiveValue(chosen.toTypedArray().takeIf { it.isNotEmpty() })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShellEdgeToEdge()
        if (!currentAccount()) { finish(); return }
        lifecycleScope.launch { CampusRepository.state.collect { if (!currentAccount()) finish() } }
        setContent { UstcTheme {
            fun close() { if (opened) leave = true else finish() }
            BackHandler { close() }
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                ShellTopBar(intent.getStringExtra("title").orEmpty().ifBlank { "提交 BB 作业" }, onBack = { close() })
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                problem?.let { message ->
                    Column(Modifier.padding(16.dp)) {
                        Text(message, color = UstcTheme.colors.onSurface)
                        FilledTonalButton(onClick = ::open) { Text("重新打开作业") }
                    }
                }
                AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = {
                    createBrowser().also { web -> browser = web; open() }
                })
            }
            if (leave) AlertDialog(onDismissRequest = { leave = false }, title = { Text("离开作业页？") },
                text = { Text("未提交的文字和文件可能丢失。返回课程后会刷新提交记录。") },
                confirmButton = { TextButton(onClick = ::finish) { Text("离开") } },
                dismissButton = { TextButton(onClick = { leave = false }) { Text("继续查看") } })
        } }
    }

    private fun currentAccount() = account == CampusRepository.accountVersion

    /** Opens a new read-only session before handing the student the school's form. */
    protected open suspend fun form(): Pair<String, List<String>> = withContext(Dispatchers.IO) {
        val course = requireNotNull(intent.getStringExtra("course"))
        val content = requireNotNull(intent.getStringExtra("content"))
        val session = CampusRepository.openBb(applicationContext, account).submission(course, content,
            intent.getStringExtra("sourceType").orEmpty(), intent.getStringExtra("grade").orEmpty())
        session.url to session.sessionCookies
    }

    private suspend fun cookieChange(start: (ValueCallback<Boolean>) -> Unit) = suspendCancellableCoroutine { cont ->
        start(ValueCallback<Boolean> { if (cont.isActive) cont.resume(it) })
    }

    private fun open() {
        val web = browser ?: return
        opening?.cancel()
        selection?.onReceiveValue(null); selection = null
        origin = null
        web.stopLoading()
        loading = true; problem = null
        opening = lifecycleScope.launch {
            try {
                val (url, session) = form()
                if (!currentAccount()) { finish(); return@launch }
                cookieChange(formCookies::removeAllCookies)
                val site = url.toUri()
                formStorage.deleteOrigin("${site.scheme}://${site.encodedAuthority}")
                for (cookie in session) check(cookieChange { done -> formCookies.setCookie(url, cookie, done) })
                if (!currentAccount()) { finish(); return@launch }
                origin = site
                seededCookies = session.map { it.substringBefore('=') + "=; Max-Age=0;" + it.substringAfter(';') }
                web.clearHistory()
                web.loadUrl(url)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed("无法打开 BB，请检查校园登录和网络。") }
        }
    }

    private fun sameSite(url: Uri): Boolean = origin?.let { site ->
        fun port(uri: Uri) = if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else 80
        url.scheme == site.scheme && url.host.equals(site.host, ignoreCase = true) && port(url) == port(site) && url.userInfo == null
    } == true

    private fun onAssignment(): Boolean = currentAccount() && browser?.url?.toUri()?.let {
        sameSite(it) && it.path.orEmpty().startsWith("/webapps/assignment/")
    } == true

    private fun failed(message: String) { loading = false; problem = message }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser() = WebView(this).apply {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(this, "bb-assignments")
            val profile = WebViewCompat.getProfile(this)
            formCookies = profile.cookieManager
            formStorage = profile.webStorage
        } else {
            formCookies = CookieManager.getInstance()
            formStorage = WebStorage.getInstance()
        }
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        formCookies.setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                browser = null
                return closeCrashedWebPage(view, "作业页已关闭，请重新打开核对提交记录。")
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame && request.url.toString() == "about:blank") return false
                if (currentAccount() && sameSite(request.url)) return false
                if (request.isForMainFrame) failed("页面已离开 BB。可重新打开作业，查看最近一次提交。")
                return true
            }
            override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                val uri = url.toUri()
                if (!currentAccount() || !sameSite(uri)) { view.stopLoading(); failed("校园登录已变更，请返回课程。"); return }
                loading = true
                if (uri.path.orEmpty().startsWith("/webapps/assignment/")) opened = true
            }
            override fun onPageFinished(view: WebView, url: String) { loading = false }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) failed("连接中断。如果刚点过提交，请重新打开作业核对记录。")
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (request.isForMainFrame) failed("BB 返回 ${error.statusCode}。重新打开作业可核对提交记录。")
            }
            override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) { dontResend.sendToTarget() }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                if (selection != null || !onAssignment() || params.mode !in setOf(FileChooserParams.MODE_OPEN, FileChooserParams.MODE_OPEN_MULTIPLE)) {
                    callback.onReceiveValue(null); return true
                }
                selection = callback
                val accepts = params.acceptTypes.flatMap { it.split(',') }.map(String::trim).mapNotNull { type ->
                    when {
                        '/' in type -> type
                        type.startsWith('.') -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(type.drop(1).lowercase())
                        else -> null
                    }
                }.distinct()
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
                    type = accepts.singleOrNull() ?: "*/*"
                    if (accepts.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, accepts.toTypedArray())
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                }
                try { files.launch(pick) } catch (_: ActivityNotFoundException) {
                    selection = null; callback.onReceiveValue(null); failed("系统文件选择器不可用。")
                }
                return true
            }
        }
    }

    override fun onResume() { super.onResume(); if (!currentAccount()) finish() }
    override fun onDestroy() {
        opening?.cancel()
        selection?.onReceiveValue(null); selection = null
        browser?.let { web -> web.stopLoading(); (web.parent as? ViewGroup)?.removeView(web); web.destroy() }
        browser = null
        origin?.let { site ->
            seededCookies.forEach { expired -> formCookies.setCookie(site.toString(), expired) }
            formStorage.deleteOrigin("${site.scheme}://${site.encodedAuthority}")
        }
        super.onDestroy()
    }
}
