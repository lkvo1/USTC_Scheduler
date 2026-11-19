package cn.edu.ustc.scheduler.feature.campus

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.ui.theme.UstcTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal data class BbPage(val count: Int, val bitmap: Bitmap? = null, val text: String? = null, val note: String? = null)

@Composable
internal fun BbFilePreview(local: BbLocalFile, onShare: () -> Unit, onOpen: () -> Unit) {
    val colors = UstcTheme.colors
    var page by rememberSaveable(local.file.path) { mutableIntStateOf(0) }
    var zoom by rememberSaveable(local.file.path) { mutableFloatStateOf(1f) }
    var textMode by rememberSaveable(local.file.path) { mutableStateOf(false) }
    val kind = BbGlyph.file(local.resource.copy(name = local.file.name, mime = local.mime))
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            TextButton(onClick = onShare) { Text("转发附件") }
            TextButton(onClick = onOpen) { Text("用其他应用打开") }
        }
        HorizontalDivider(color = colors.hairline)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val displayedWidth = maxWidth * zoom
            val pixels = with(LocalDensity.current) { displayedWidth.roundToPx().coerceIn(320, 2048) }
            val result by produceState<BbPage?>(null, local.file.path, page, pixels) {
                value = null
                value = withContext(Dispatchers.IO) {
                    try {
                        when (kind) {
                            BbGlyph.PDF -> pdfPage(local.file, page, pixels)
                            BbGlyph.SLIDES -> if (local.mime == "application/vnd.ms-powerpoint") ClassicSlides.page(local.file, page, pixels)
                                else BbSlides(local.file).use { it.page(page, pixels) }
                            BbGlyph.IMAGE -> BbPage(1, bitmap = local.file.inputStream().use { bounds ->
                                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeStream(bounds, null, options)
                                sampleImage(options, pixels)
                                local.file.inputStream().use { BitmapFactory.decodeStream(it, null, options) } ?: error("image")
                            })
                            else -> if (local.mime.startsWith("text/")) {
                                val buffer = CharArray(64 * 1024)
                                val text = local.file.bufferedReader().use { reader ->
                                    var used = 0
                                    while (used < buffer.size) {
                                        val read = reader.read(buffer, used, buffer.size - used)
                                        if (read < 0) break
                                        used += read
                                    }
                                    String(buffer, 0, used) + if (reader.read() >= 0) "\n…（后续内容请打开原文件）" else ""
                                }
                                BbPage(1, text = text)
                            } else BbPage(1, note = "可用手机上支持此格式的应用打开原文件。")
                        }
                    } catch (e: CancellationException) { throw e } catch (_: Exception) {
                        BbPage(1, note = "无法生成此附件的预览。可以打开或转发原文件。")
                    }
                }
            }
            val shown = result
            if (shown == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = colors.primary)
            else Column(Modifier.fillMaxSize()) {
                if (shown.count > 1 || shown.bitmap != null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (shown.count > 1) {
                        TextButton(onClick = { page-- }, enabled = page > 0) { Text("上一页") }
                        Text("${page + 1} / ${shown.count}", style = UstcTheme.typography.numerals, color = colors.onSurface)
                        TextButton(onClick = { page++ }, enabled = page + 1 < shown.count) { Text("下一页") }
                    }
                    if (shown.bitmap != null && shown.text != null) TextButton(onClick = { textMode = !textMode }) {
                        Text(if (textMode) "查看版面" else "查看文字")
                    }
                    if (shown.bitmap != null && !textMode) TextButton(onClick = { zoom = when (zoom) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f } }) {
                        Text("缩放 ${(zoom * 100).toInt()}%")
                    }
                }
                shown.note?.let { Text(it, Modifier.padding(12.dp), style = UstcTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                key(local.file.path, page) {
                    val bitmap = shown.bitmap
                    if (bitmap != null && (!textMode || shown.text == null)) Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                        Image(bitmap.asImageBitmap(), "${local.resource.name}，第 ${page + 1} 页",
                            Modifier.width(displayedWidth).aspectRatio(bitmap.width.toFloat() / bitmap.height), contentScale = ContentScale.Fit)
                    } else shown.text?.let { body -> SelectionContainer {
                        Text(body, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                            style = UstcTheme.typography.bodyLarge, color = colors.onSurface)
                    } }
                }
            }
        }
    }
}

private fun pdfPage(file: File, index: Int, width: Int): BbPage {
    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val pdf = try { PdfRenderer(descriptor) } catch (e: Exception) { descriptor.close(); throw e }
    return pdf.use { renderer ->
        renderer.openPage(index).use { page ->
            val scale = minOf(width.toFloat() / page.width, 2500f / page.height)
            val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            BbPage(renderer.pageCount, bitmap = bitmap)
        }
    }
}

internal fun sampleImage(options: BitmapFactory.Options, maxSide: Int) {
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    var sample = 1
    while (maxOf(options.outWidth, options.outHeight) / sample > maxSide * 1.5) sample *= 2
    options.inSampleSize = sample
}
