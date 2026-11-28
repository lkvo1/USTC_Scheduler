package cn.edu.ustc.scheduler.feature.campus

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import cn.edu.ustc.scheduler.campus.BbCourse
import cn.edu.ustc.scheduler.campus.BbAssignment
import cn.edu.ustc.scheduler.campus.BbLibrary
import cn.edu.ustc.scheduler.campus.BbResource
import java.io.File
import java.io.IOException
import java.util.Locale

internal data class BbSavedFile(val uri: Uri, val mime: String)

/** One user-selected SAF folder. Existing files, including same-named slides, are preserved. */
internal class BbDownloads(context: Context, tree: Uri) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val parentId = DocumentsContract.getTreeDocumentId(tree)
    private val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
    private val names = mutableSetOf<String>()

    init {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cursor = resolver.query(children, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?: throw IOException("不能读取所选目录")
        cursor.use { while (it.moveToNext()) names += it.getString(0).orEmpty().lowercase(Locale.ROOT) }
    }

    fun save(library: BbLibrary, file: BbResource, checkActive: () -> Unit): BbSavedFile {
        // Finish the network transfer before creating a visible file in the destination.
        val temp = File.createTempFile("bb-resource-", ".part", app.cacheDir)
        try {
            val header = temp.outputStream().buffered().use { library.download(file, it, checkActive) }
            checkActive()
            val details = BbFiles.describe(file, header, temp)
            return copyToFolder(temp, details.name, details.mime, checkActive)
        } finally {
            temp.delete()
        }
    }

    fun saveSubmissions(library: BbLibrary, course: BbCourse, assignment: BbAssignment, check: () -> Unit,
                        progress: (Int, Int) -> Unit): Int {
        val temp = File.createTempFile("bb-submissions-", ".part", app.cacheDir)
        try {
            val count = temp.outputStream().use { library.submissions.write(course, assignment.id, it, check, progress) }
            copyToFolder(temp, assignment.title.take(90) + "-学生作业.zip", "application/zip", check)
            return count
        } finally {
            temp.delete()
        }
    }

    fun save(local: BbLocalFile, check: () -> Unit) = copyToFolder(local.file, local.file.name, local.mime, check)

    private fun copyToFolder(source: File, displayName: String, mime: String, checkActive: () -> Unit): BbSavedFile {
        checkActive()
        val name = availableName(displayName)
        val dest = DocumentsContract.createDocument(resolver, parent, mime, name)
            ?: throw IOException("不能在所选目录创建文件")
        try {
            val out = resolver.openOutputStream(dest, "w") ?: throw IOException("无法写入文件")
            out.use { output -> source.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                }
            } }
            checkActive()
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, dest) }
            throw e
        }
        names += name.lowercase(Locale.ROOT)
        return BbSavedFile(dest, mime)
    }

    private fun availableName(input: String): String {
        val name = input.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
            .joinToString("").trim().trim('.').take(150).ifBlank { "课程资料" }
        val stem = name.substringBeforeLast('.', name)
        val extension = name.removePrefix(stem)
        var candidate = name
        var suffix = 2
        while (candidate.lowercase(Locale.ROOT) in names) candidate = "$stem (${suffix++})$extension"
        return candidate
    }
}
