package cn.edu.ustc.scheduler.campus

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.Charset

data class PageValidators(val target: String = "", val etag: String = "", val modified: String = "")
data class PageLine(val text: String, val links: String = "")
data class PageCopy(val lines: List<PageLine>, val validators: PageValidators)

/** A single configured page. Linked documents, scripts and embedded resources are never fetched. */
object CoursePage {
    private const val STAFF_HOST = "staff.ustc.edu.cn"
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_TEXT = 180_000
    private val spaces = Regex("[\\s\\u00a0]+")
    private val charsets = Regex("""(?i)charset\s*=\s*["']?([\w.-]+)""")
    private val blocks = setOf("article", "section", "div", "p", "li", "tr", "h1", "h2", "h3", "h4",
        "h5", "h6", "blockquote", "pre", "dt", "dd", "br", "hr")

    fun address(value: String): URI {
        val uri = runCatching { URI(value.trim().substringBefore('#')).normalize() }.getOrNull()
        require(uri != null && !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.port in -1..65535) {
            "请输入完整的主页网址，地址中不要包含账号或密码"
        }
        val staffHttp = uri.scheme.equals("http", true) && uri.host.equals(STAFF_HOST, true) &&
            (uri.port == -1 || uri.port == 80)
        require(uri.scheme.equals("https", true) || staffHttp) {
            "请使用 HTTPS。仅 $STAFF_HOST 的默认 HTTP 端口可用"
        }
        return uri
    }

    /** Null means the same resource returned HTTP 304. Validators stay associated with its final URL. */
    fun fetch(url: String, previous: PageValidators): PageCopy? = fetch(url, previous) {
        it.toURL().openConnection() as HttpURLConnection
    }

    internal fun fetch(url: String, previous: PageValidators, open: (URI) -> HttpURLConnection): PageCopy? {
        var target = address(url)
        repeat(6) {
            val connection = open(target).apply {
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("Accept", "text/html, application/xhtml+xml, text/plain")
                if (target.toString() == previous.target) {
                    if (previous.etag.isNotEmpty()) setRequestProperty("If-None-Match", previous.etag)
                    if (previous.modified.isNotEmpty()) setRequestProperty("If-Modified-Since", previous.modified)
                }
            }
            try {
                when (val code = connection.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: throw IOException("缺少跳转地址")
                        target = try {
                            address(target.resolve(location).toString())
                        } catch (e: IllegalArgumentException) {
                            throw IOException("网页跳转到了不支持的地址", e)
                        }
                    }
                    304 -> {
                        if (target.toString() != previous.target) throw IOException("网页缓存响应无效")
                        return null
                    }
                    200 -> {
                        val type = connection.contentType.orEmpty()
                        val mime = type.substringBefore(';').trim().lowercase()
                        if (mime !in setOf("", "text/html", "application/xhtml+xml", "text/plain")) throw IOException("此网址没有返回网页文字")
                        if (connection.contentLengthLong > MAX_BYTES) throw IOException("网页超过 2 MB")
                        val data = connection.inputStream.use { input ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (output.size() + count > MAX_BYTES) throw IOException("网页超过 2 MB")
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        }
                        val charset = charsets.find(type)?.groupValues?.get(1)?.let { runCatching { Charset.forName(it) }.getOrNull() }
                        val raw = if (mime == "text/plain") String(data, charset ?: Charsets.UTF_8).lines().map { PageLine(it) }
                            else paragraphs(data, charset, target.toString())
                        val lines = raw.flatMap { line ->
                            line.text.replace(spaces, " ").trim().chunked(900).map { PageLine(it, line.links) }
                        }
                        if (lines.isEmpty()) throw IOException("未读到正文，页面可能需要登录或执行脚本")
                        if (lines.size > 3000 || lines.sumOf { it.text.length } > MAX_TEXT) throw IOException("正文过长，请选择具体的通知列表页")
                        return PageCopy(lines, PageValidators(target.toString(), connection.getHeaderField("ETag").orEmpty(),
                            connection.getHeaderField("Last-Modified").orEmpty()))
                    }
                    else -> throw IOException("网页返回 HTTP $code")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("网页跳转次数过多")
    }

    private fun paragraphs(data: ByteArray, charset: Charset?, url: String): List<PageLine> {
        val document = Jsoup.parse(ByteArrayInputStream(data), charset?.name(), url)
        if (document.selectFirst("input[type=password]") != null) throw IOException("该网页需要登录")
        document.select("script,style,nav,footer,aside,form,noscript,template,svg,[hidden],[aria-hidden=true]").remove()
        val root = document.selectFirst("main,[role=main]") ?: document.body()
        val lines = mutableListOf<PageLine>()
        val line = StringBuilder()
        val links = mutableSetOf<String>()
        fun flush() {
            if (line.isNotBlank()) lines += PageLine(line.toString(), links.joinToString("\n"))
            line.setLength(0)
            links.clear()
        }
        var rowDepth = -1
        root.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when (node) {
                    is TextNode -> line.append(node.wholeText)
                    is Element -> {
                        val name = node.normalName()
                        if (rowDepth < 0 && name in blocks) flush()
                        if (rowDepth < 0 && name == "tr") rowDepth = depth
                        if (rowDepth >= 0 && name in setOf("td", "th", "br")) line.append(' ')
                        if (name == "a") node.absUrl("href").takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let(links::add)
                    }
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (rowDepth == depth) rowDepth = -1
                if (rowDepth < 0 && node is Element && node.normalName() in blocks) flush()
            }
        })
        flush()
        return lines
    }
}
