package cn.edu.ustc.scheduler.feature.campus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.edu.ustc.scheduler.campus.BbResource
import cn.edu.ustc.scheduler.ui.theme.UstcTheme

internal enum class BbGlyph(val format: String? = null) {
    NOTICE, HOMEWORK, SUBMITTED, GRADES, FOLDER, PDF("PDF"), WORD("DOCX"), SLIDES("演示文稿"), IMAGE, TEXT, ARCHIVE, FILE;

    companion object {
        fun file(file: BbResource): BbGlyph = when (val mime = BbFiles.mime(file)) {
            "application/pdf" -> PDF
            BbFiles.DOCX -> WORD
            "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> SLIDES
            else -> when {
                mime.startsWith("image/") -> IMAGE
                mime.startsWith("text/") || mime.contains("word") -> TEXT
                listOf("zip", "rar", "7z", "gz").any { file.name.endsWith(".$it", true) } -> ARCHIVE
                else -> FILE
            }
        }
    }
}

@Composable
internal fun FileGlyph(kind: BbGlyph, side: Dp = 42.dp) {
    val colors = UstcTheme.colors
    Canvas(Modifier.size(side)) {
        val ink = colors.primary
        val paper = colors.tonal
        val stroke = Stroke(width = 2.25f, cap = StrokeCap.Round)
        fun line(x: Int, y: Int, xx: Int, yy: Int) = drawLine(ink, Offset(x.toFloat(), y.toFloat()),
            Offset(xx.toFloat(), yy.toFloat()), 2.25f, StrokeCap.Round)
        fun plate(path: Path) { drawPath(path, paper); drawPath(path, ink, style = stroke) }
        withTransform({ scale(size.width / 48f, size.height / 48f, Offset.Zero) }) {
            when (kind) {
                BbGlyph.FOLDER -> plate(Path().apply {
                    moveTo(4f, 15f); quadraticTo(4f, 12f, 7f, 12f); lineTo(18f, 12f); lineTo(22f, 16f)
                    lineTo(40f, 16f); quadraticTo(43f, 16f, 43f, 19f); lineTo(43f, 35f)
                    quadraticTo(43f, 38f, 40f, 38f); lineTo(7f, 38f); quadraticTo(4f, 38f, 4f, 35f); close()
                }).also { line(6, 20, 40, 20) }
                BbGlyph.NOTICE -> {
                    plate(Path().apply { moveTo(7f, 19f); lineTo(18f, 19f); lineTo(34f, 10f); lineTo(34f, 34f)
                        lineTo(18f, 26f); lineTo(7f, 26f); close() })
                    line(13, 27, 17, 37); line(17, 37, 21, 36); line(21, 36, 18, 28)
                    line(38, 21, 43, 20); line(37, 15, 40, 12)
                }
                BbGlyph.SLIDES -> {
                    drawRoundRect(paper, Offset(5f, 9f), Size(38f, 24f), CornerRadius(2f))
                    drawRoundRect(ink, Offset(5f, 9f), Size(38f, 24f), CornerRadius(2f), style = stroke)
                    line(4, 8, 44, 8); line(24, 33, 24, 37); line(24, 37, 17, 42); line(24, 37, 31, 42)
                    line(12, 26, 19, 19); line(19, 19, 24, 23); line(24, 23, 34, 15)
                }
                else -> {
                    plate(Path().apply { moveTo(11f, 5f); lineTo(29f, 5f); lineTo(39f, 15f); lineTo(39f, 40f)
                        quadraticTo(39f, 43f, 36f, 43f); lineTo(11f, 43f); quadraticTo(8f, 43f, 8f, 40f)
                        lineTo(8f, 8f); quadraticTo(8f, 5f, 11f, 5f); close() })
                    line(29, 6, 29, 15); line(29, 15, 38, 15)
                    when (kind) {
                        BbGlyph.PDF -> drawPath(Path().apply {
                            moveTo(15f, 34f); cubicTo(11f, 29f, 25f, 30f, 26f, 18f)
                            cubicTo(27f, 11f, 18f, 23f, 29f, 29f); cubicTo(39f, 34f, 25f, 23f, 15f, 34f)
                        }, ink, style = stroke)
                        BbGlyph.WORD -> {
                            drawPath(Path().apply {
                                moveTo(13f, 20f); lineTo(15.5f, 29f); lineTo(19f, 22f)
                                lineTo(22.5f, 29f); lineTo(25f, 20f)
                            }, ink, style = stroke)
                            line(28, 22, 33, 22); line(28, 27, 33, 27); line(14, 34, 32, 34)
                        }
                        BbGlyph.GRADES -> { line(14, 35, 33, 35); line(17, 31, 17, 26); line(23, 31, 23, 22); line(29, 31, 29, 18) }
                        BbGlyph.HOMEWORK -> { line(15, 23, 18, 23); line(22, 23, 31, 23); line(15, 30, 18, 30); line(22, 30, 31, 30) }
                        BbGlyph.SUBMITTED -> { line(15, 28, 21, 34); line(21, 34, 33, 21) }
                        BbGlyph.IMAGE -> { drawCircle(ink, 2.5f, Offset(16f, 21f)); line(13, 35, 21, 26); line(21, 26, 26, 30); line(26, 30, 32, 23) }
                        BbGlyph.ARCHIVE -> { for (y in 11..26 step 5) line(18, y, 21, y); drawCircle(ink, 3f, Offset(20f, 33f), style = stroke) }
                        BbGlyph.TEXT -> { line(15, 23, 32, 23); line(15, 29, 32, 29); line(15, 35, 25, 35) }
                        else -> Unit
                    }
                }
            }
        }
    }
}
