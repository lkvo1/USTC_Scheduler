package cn.edu.ustc.scheduler.feature.campus

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import cn.edu.ustc.scheduler.campus.BbLibrary
import cn.edu.ustc.scheduler.campus.BbResource
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.UUID

class BbFileProvider : FileProvider()

internal data class BbLocalFile(val resource: BbResource, val file: File, val mime: String)

internal object BbFiles {
    const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private fun root(context: Context) = File(context.cacheDir, "bb-share")
    fun clear(context: Context) {
        root(context).deleteRecursively()
        ReaderPosition.clear(context)
    }

    fun mime(resource: BbResource): String {
        val ext = resource.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val declared = resource.mime.substringBefore(';').trim().lowercase(Locale.ROOT)
        return when (ext) {
            "pdf" -> "application/pdf"
            "docx" -> DOCX
            "ppt", "pps" -> "application/vnd.ms-powerpoint"
            "pptx", "ppsx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> declared.takeUnless { it.isEmpty() || it == "application/octet-stream" }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    fun prepare(context: Context, library: BbLibrary, resource: BbResource, check: () -> Unit) =
        prepare(context, resource, check) { output -> library.download(resource, output, check) }

    fun prepare(context: Context, saved: BbSavedFile, resource: BbResource, check: () -> Unit) =
        prepare(context, resource, check) { output ->
            val input = context.contentResolver.openInputStream(saved.uri) ?: throw IOException("文件已移动")
            input.use {
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    check()
                    val n = it.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                }
            }
            saved.mime
        }

    private fun prepare(context: Context, resource: BbResource, check: () -> Unit, receive: (OutputStream) -> String?): BbLocalFile {
        val base = root(context)
        val cutoff = System.currentTimeMillis() - 86_400_000L
        base.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
        val dir = File(base, UUID.randomUUID().toString())
        if (!dir.mkdirs()) throw IOException("无法准备附件目录")
        try {
            val temp = File.createTempFile(".download-", ".part", dir)
            val header = temp.outputStream().buffered().use(receive)
            check()
            val details = describe(resource, header, temp)
            val dest = File(dir, details.name)
            if (!temp.renameTo(dest)) throw IOException("附件保存失败")
            check()
            return BbLocalFile(resource, dest, details.mime)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    data class FileDetails(val name: String, val mime: String)
    private val genericTypes = setOf("", "application/octet-stream", "binary/octet-stream", "application/download",
        "application/x-download", "application/force-download", "application/zip", "application/x-zip-compressed")

    fun describe(resource: BbResource, header: String?, file: File): FileDetails {
        val declared = mime(resource)
        val responseType = header?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val type = when {
            declared !in genericTypes -> declared
            responseType.isNotEmpty() && responseType !in genericTypes -> responseType
            else -> identify(file) ?: declared
        }
        val safeName = resource.name.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
            .joinToString("").trim().trim('.').ifBlank { "课程附件" }
        val suffix = safeName.substringAfterLast('.', "").takeIf { it.length in 1..10 }
        val name = if (suffix != null) safeName.substringBeforeLast('.').take(70) + "." + suffix else {
            val ext = when (type) {
                "application/pdf" -> "pdf"
                DOCX -> "docx"
                "application/vnd.ms-powerpoint" -> "ppt"
                "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
                else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
            }
            listOfNotNull(safeName.take(70), ext).joinToString(".")
        }
        return FileDetails(name, type)
    }

    private fun identify(file: File): String? {
        val head = ByteArray(8)
        if (file.inputStream().use { it.read(head) } < 5) return null
        if (String(head, 0, 5, Charsets.US_ASCII) == "%PDF-") return "application/pdf"
        if (head[0] == 0x50.toByte() && head[1] == 0x4b.toByte()) {
            return runCatching {
                java.util.zip.ZipFile(file).use { zip ->
                    when {
                        zip.getEntry("word/document.xml") != null -> DOCX
                        zip.getEntry("ppt/presentation.xml") != null -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                        else -> null
                    }
                }
            }.getOrNull()
        }
        if (head[0] == 0xd0.toByte() && ClassicSlides.isPowerPoint(file)) return "application/vnd.ms-powerpoint"
        return null
    }

    fun sendText(context: Context, title: String, body: String) {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title)
            .putExtra(Intent.EXTRA_TEXT, listOf(title, body).filter(String::isNotBlank).joinToString("\n\n"))
        context.startActivity(Intent.createChooser(intent, "转发正文"))
    }

    fun open(context: Context, item: BbLocalFile, share: Boolean) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".bb.files", item.file)
        val intent = if (share) Intent(Intent.ACTION_SEND).setType(item.mime).putExtra(Intent.EXTRA_STREAM, uri)
            else Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.mime)
        intent.clipData = ClipData.newRawUri(item.resource.name, uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, if (share) "转发附件" else "选择打开方式"))
    }
}
