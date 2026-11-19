package cn.edu.ustc.scheduler.feature.campus

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import androidx.core.graphics.createBitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

internal data class BbPage(val count: Int, val bitmap: Bitmap? = null, val text: String? = null, val note: String? = null)
internal data class ReadingHit(val page: Int, val block: Int = 0)

internal object DocumentPages {
    fun load(local: BbLocalFile, kind: BbGlyph, index: Int, width: Int, query: String): BbPage = when (kind) {
        BbGlyph.PDF -> pdf(local.file).use { renderer ->
            renderer.openPage(index.coerceIn(0, renderer.pageCount - 1)).use { page ->
                val scale = minOf(width.toFloat() / page.width, 2500f / page.height)
                val bitmap = createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                    (page.height * scale).toInt().coerceAtLeast(1))
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val text = if (Build.VERSION.SDK_INT >= 35) {
                    runCatching { pdfText(page, bitmap, query) }.getOrNull()
                } else null
                BbPage(renderer.pageCount, bitmap, text)
            }
        }
        BbGlyph.SLIDES -> if (local.mime == "application/vnd.ms-powerpoint") ClassicSlides.page(local.file, index, width)
            else BbSlides(local.file).use { it.page(index, width) }
        BbGlyph.IMAGE -> {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            local.file.inputStream().use { BitmapFactory.decodeStream(it, null, options) }
            sampleImage(options, width)
            val image = local.file.inputStream().use { BitmapFactory.decodeStream(it, null, options) }
            BbPage(1, bitmap = requireNotNull(image))
        }
        else -> if (local.mime.startsWith("text/")) {
            val buffer = CharArray(64 * 1024)
            val text = local.file.bufferedReader().use { reader ->
                var used = 0
                while (used < buffer.size) {
                    val n = reader.read(buffer, used, buffer.size - used)
                    if (n < 0) break
                    used += n
                }
                String(buffer, 0, used) + if (reader.read() >= 0) "\n…（后续内容请打开原文件）" else ""
            }
            BbPage(1, text = text)
        } else BbPage(1, note = "可用手机上支持此格式的应用打开原文件。")
    }

    @RequiresApi(35)
    private fun pdfText(page: PdfRenderer.Page, bitmap: Bitmap, query: String): String? {
        if (query.isNotBlank()) {
            val ink = Paint().apply { color = Color.argb(82, 46, 129, 99) }
            val canvas = Canvas(bitmap)
            canvas.scale(bitmap.width.toFloat() / page.width, bitmap.height.toFloat() / page.height)
            for (match in page.searchText(query)) for (rect in match.bounds) canvas.drawRect(rect, ink)
        }
        return page.textContents.joinToString("\n") { it.text }.takeIf { it.isNotBlank() }
    }

    @RequiresApi(35)
    suspend fun searchPdf(file: File, query: String): List<ReadingHit> = pdf(file).use { renderer ->
        val hits = mutableListOf<ReadingHit>()
        for (i in 0 until renderer.pageCount) {
            currentCoroutineContext().ensureActive()
            renderer.openPage(i).use { if (it.searchText(query).isNotEmpty()) hits.add(ReadingHit(i)) }
        }
        hits
    }

    private fun pdf(file: File): PdfRenderer {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return try { PdfRenderer(descriptor) } catch (e: Exception) { descriptor.close(); throw e }
    }
}

internal fun sampleImage(options: BitmapFactory.Options, maxSide: Int) {
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    var sample = 1
    while (maxOf(options.outWidth, options.outHeight) / sample > maxSide * 1.5) sample *= 2
    options.inSampleSize = sample
}
