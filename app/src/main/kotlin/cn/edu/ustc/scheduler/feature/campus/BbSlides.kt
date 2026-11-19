package cn.edu.ustc.scheduler.feature.campus

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.Closeable
import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import kotlin.math.roundToInt

/** Read a single OOXML slide and its own relationships. External relationships are never followed. */
internal class BbSlides(file: File) : Closeable {
    private val zip = ZipFile(file)
    override fun close() = zip.close()

    private class Node(val name: String, val attrs: Map<String, String>) {
        val children = mutableListOf<Node>()
        val text = StringBuilder()
        fun child(tag: String) = children.find { it.name == tag }
        fun paragraphs(target: MutableList<String>) {
            if (name == "p") {
                val line = children.joinToString("") { it.child("t")?.text?.toString().orEmpty() }.trim()
                if (line.isNotEmpty()) target.add(line)
            } else children.forEach { it.paragraphs(target) }
        }
        fun first(tag: String): Node? = if (name == tag) this else children.firstNotNullOfOrNull { it.first(tag) }
        fun number(attr: String, fallback: Float = 0f) = attrs[attr]?.toFloatOrNull()?.takeIf(Float::isFinite) ?: fallback
    }

    private fun xml(path: String): Node {
        val entry = requireNotNull(zip.getEntry(path))
        require(entry.size in 1..4_194_304L)
        return zip.getInputStream(entry).use { stream ->
            val parser = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                setInput(stream, null)
            }
            val root = Node("", emptyMap())
            val stack = ArrayDeque<Node>().apply { addLast(root) }
            var count = 0
            while (true) {
                when (parser.nextToken()) {
                    XmlPullParser.END_DOCUMENT -> break
                    XmlPullParser.DOCDECL -> error("Unsupported document type")
                    XmlPullParser.START_TAG -> {
                        require(++count <= 80_000 && stack.size < 80)
                        val attrs = (0 until parser.attributeCount).associate { i ->
                            val key = parser.getAttributeName(i)
                            (if (parser.getAttributeNamespace(i).orEmpty().endsWith("/relationships")) "r:$key" else key) to parser.getAttributeValue(i)
                        }
                        val node = Node(parser.name, attrs)
                        stack.last().children.add(node)
                        stack.addLast(node)
                    }
                    XmlPullParser.END_TAG -> stack.removeLast()
                    XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> if (stack.last().name == "t" || stack.last().name == "v") {
                        stack.last().text.append(parser.text.orEmpty())
                    }
                }
            }
            root.children.single()
        }
    }

    private data class Rel(val path: String, val type: String)
    private fun relations(part: String): Map<String, Rel> {
        val dir = part.substringBeforeLast('/', "")
        val path = "$dir/_rels/${part.substringAfterLast('/')}.rels".trimStart('/')
        if (zip.getEntry(path) == null) return emptyMap()
        return xml(path).children.filter { it.name == "Relationship" && it.attrs["TargetMode"] != "External" }.mapNotNull { node ->
            val target = node.attrs["Target"] ?: return@mapNotNull null
            val resolved = runCatching { URI("/$part").resolve(target.replace(" ", "%20")).normalize() }.getOrNull() ?: return@mapNotNull null
            val local = resolved.path?.trimStart('/') ?: return@mapNotNull null
            if (resolved.isAbsolute || resolved.rawAuthority != null || !local.startsWith("ppt/") || ".." in local.split('/')) return@mapNotNull null
            node.attrs["Id"]?.let { it to Rel(local, node.attrs["Type"].orEmpty().substringAfterLast('/')) }
        }.toMap()
    }

    fun page(index: Int, pixels: Int): BbPage {
        val presentation = "ppt/presentation.xml"
        val doc = xml(presentation)
        val list = requireNotNull(doc.child("sldIdLst")).children.filter { it.name == "sldId" }
        val slideId = requireNotNull(list[index].attrs["r:id"])
        val relation = requireNotNull(relations(presentation)[slideId])
        val slide = xml(relation.path)
        val links = relations(relation.path)
        val size = doc.child("sldSz")
        val width = size?.number("cx", 9_144_000f) ?: 9_144_000f
        val height = size?.number("cy", 6_858_000f) ?: 6_858_000f
        require(width > 0 && height / width in 0.25f..3f)
        val w = minOf(pixels, (2200f * width / height).roundToInt()).coerceAtLeast(1)
        val h = (w * height / width).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val factor = 960f / width
        val layout = links.values.find { it.type == "slideLayout" }?.let { xml(it.path) }
        val masterRel = links.values.find { it.type == "slideLayout" }?.let { relations(it.path).values.find { r -> r.type == "slideMaster" } }
        val master = masterRel?.let { xml(it.path) }
        val theme = masterRel?.let { relations(it.path).values.find { r -> r.type == "theme" } }?.let { xml(it.path).first("clrScheme") }
        val palette = theme?.children.orEmpty().mapNotNull { swatch ->
            val rgb = swatch.children.firstOrNull()?.let { it.attrs["lastClr"] ?: it.attrs["val"] }
            color(rgb)?.let { swatch.name to it }
        }.toMap()
        fun fill(node: Node?): Int? {
            val rgb = node?.child("solidFill") ?: return null
            val key = rgb.child("schemeClr")?.attrs?.get("val")
            val swatch = when (key) { "tx1" -> "dk1"; "bg1" -> "lt1"; "tx2" -> "dk2"; "bg2" -> "lt2"; else -> key }
            return color(rgb.child("srgbClr")?.attrs?.get("val")) ?: swatch?.let(palette::get)
        }
        val bg = sequenceOf(slide, layout, master).filterNotNull().mapNotNull { fill(it.child("cSld")?.child("bg")?.child("bgPr")) }.firstOrNull()
            ?: Color.WHITE
        canvas.drawColor(bg)
        canvas.scale(w / 960f, w / 960f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fun rect(xf: Node?): RectF? {
            val off = xf?.child("off") ?: return null
            val ext = xf.child("ext") ?: return null
            val x = off.number("x") * factor
            val y = off.number("y") * factor
            return RectF(x,y,x + ext.number("cx") * factor,y + ext.number("cy") * factor)
        }
        fun xfrm(shape: Node) = shape.child("spPr")?.child("xfrm") ?: shape.child("xfrm")
        fun placeholder(tree: Node?, ph: Node?): Node? {
            if (ph == null) return null
            val shapes = tree?.child("cSld")?.child("spTree")?.children.orEmpty()
            return shapes.firstOrNull { s -> s.first("ph")?.let {
                val idx = ph.attrs["idx"]
                if (idx != null) it.attrs["idx"] == idx else it.attrs["type"] == ph.attrs["type"]
            } == true }
        }
        var partial = false
        fun draw(shape: Node) {
            if (shape.name == "grpSp") {
                val xf = shape.child("grpSpPr")?.child("xfrm")
                val bounds = rect(xf)
                val origin = xf?.child("chOff")
                val ext = xf?.child("chExt")
                canvas.save()
                if (bounds != null && origin != null && ext != null && ext.number("cx") > 0 && ext.number("cy") > 0) {
                    canvas.translate(bounds.left, bounds.top)
                    canvas.scale(bounds.width() / (ext.number("cx") * factor), bounds.height() / (ext.number("cy") * factor))
                    canvas.translate(-origin.number("x") * factor, -origin.number("y") * factor)
                }
                shape.children.forEach(::draw)
                canvas.restore()
                return
            }
            if (shape.name !in setOf("sp", "pic", "graphicFrame", "cxnSp")) return
            val ph = shape.first("ph")
            val inherited = placeholder(layout, ph)
            val xf = xfrm(shape) ?: inherited?.let(::xfrm) ?: placeholder(master, inherited?.first("ph") ?: ph)?.let(::xfrm)
            val box = rect(xf) ?: run { partial = true; return }
            if (box.width() < 1 || box.height() < 1) return
            canvas.save()
            canvas.rotate((xf?.number("rot") ?: 0f) / 60000f, box.centerX(), box.centerY())
            if (shape.name == "graphicFrame") {
                val table = shape.first("tbl")
                val chartPath = shape.first("chart")?.attrs?.get("r:id")?.let(links::get)?.path
                when {
                    table != null -> {
                        val rows = table.children.filter { it.name == "tr" }
                        val widths = table.child("tblGrid")?.children.orEmpty().map { it.number("w", 1f).coerceAtLeast(1f) }
                        val heights = rows.map { it.number("h", 1f).coerceAtLeast(1f) }
                        val totalWidth = widths.sum()
                        val totalHeight = heights.sum()
                        var top = box.top
                        rows.forEachIndexed { rowIndex, row ->
                            val height = box.height() * heights[rowIndex] / totalHeight
                            var left = box.left
                            row.children.filter { it.name == "tc" }.forEachIndexed { column, cell ->
                                val width = box.width() * (widths.getOrNull(column) ?: 1f) / totalWidth.coerceAtLeast(1f)
                                val bounds = RectF(left, top, left + width, top + height)
                                val words = mutableListOf<String>().also { cell.paragraphs(it) }
                                val field = cell.child("tcPr")
                                paint.color = fill(field) ?: Color.WHITE
                                canvas.drawRect(bounds, paint)
                                paint.color = Color.LTGRAY
                                canvas.drawLine(left, top, left + width, top, paint)
                                canvas.drawLine(left, top, left, top + height, paint)
                                val text = words.joinToString("\n")
                                val pen = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                                    textSize = (cell.first("rPr")?.number("sz", 1400f) ?: 1400f) * 127f * factor
                                    color = Color.BLACK
                                }
                                val lines = StaticLayout.Builder.obtain(text, 0, text.length, pen, (width - 6f).toInt().coerceIn(1,4800))
                                    .setIncludePad(false).setMaxLines(100).build()
                                canvas.save(); canvas.clipRect(bounds); canvas.translate(left + 3, top + 2)
                                lines.draw(canvas); canvas.restore()
                                left += width
                            }
                            top += height
                        }
                    }
                    chartPath != null -> {
                        val chart = xml(chartPath)
                        val plot = chart.first("plotArea")?.children?.firstOrNull { it.name.endsWith("Chart") }
                        if (plot != null) drawChart(canvas, box, plot, palette)
                        partial = true
                    }
                    else -> partial = true
                }
                canvas.restore()
                return
            }
            val props = shape.child("spPr")
            fill(props)?.let {
                paint.color = it
                if (props?.child("prstGeom")?.attrs?.get("prst") == "ellipse") canvas.drawOval(box, paint) else canvas.drawRect(box, paint)
            }
            val image = shape.child("blipFill")?.first("blip")?.attrs?.get("r:embed")?.let(links::get)?.path
            if (image != null) {
                zip.getEntry(image)?.takeIf { it.size in 1..32_000_000L }?.let { entry ->
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
                    if (options.outWidth > 0 && options.outHeight > 0) {
                        sampleImage(options, w)
                        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }?.let {
                            paint.color = Color.WHITE
                            canvas.drawBitmap(it, null, box, paint)
                            it.recycle()
                        }
                    }
                }
            }
            val body = shape.child("txBody")
            if (body != null) {
                canvas.clipRect(box)
                val pType = ph?.attrs?.get("type")
                var y = box.top + 3f
                for (paragraph in body.children.filter { it.name == "p" }) {
                    val string = buildString {
                        for (run in paragraph.children) when (run.name) {
                            "r", "fld" -> append(run.child("t")?.text?.toString().orEmpty())
                            "br" -> append('\n')
                        }
                    }
                    val rp = paragraph.children.firstNotNullOfOrNull { it.child("rPr") } ?: paragraph.first("defRPr")
                    val pt = (rp?.number("sz") ?: 0f) / 100f
                    val font = if (pt > 0) pt * 12700f * factor else if (pType in setOf("title","ctrTitle")) 39f else 24f
                    val pen = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = font.coerceIn(5f,180f)
                        color = fill(rp) ?: if (Color.luminance(bg) < 0.35f) Color.WHITE else Color.BLACK
                        isFakeBoldText = rp?.attrs?.get("b") == "1"
                    }
                    val alignment = when (paragraph.child("pPr")?.attrs?.get("algn")) {
                        "ctr" -> Layout.Alignment.ALIGN_CENTER; "r" -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL
                    }
                    val text = if (paragraph.first("buChar") != null) "• $string" else string
                    val lines = StaticLayout.Builder.obtain(text, 0, text.length, pen, (box.width() - 10).toInt().coerceIn(1, 4800))
                        .setAlignment(alignment).setIncludePad(false).setMaxLines(200).build()
                    canvas.save()
                    canvas.translate(box.left + 5, y)
                    lines.draw(canvas)
                    canvas.restore()
                    y += lines.height
                    if (y >= box.bottom) break
                }
            }
            canvas.restore()
        }
        slide.child("cSld")?.child("spTree")?.children?.forEach(::draw)
        val lines = mutableListOf<String>().also { slide.paragraphs(it) }
        return BbPage(list.size, bitmap, lines.takeIf { it.isNotEmpty() }?.joinToString("\n\n"),
            if (partial) "本页含有简化显示的对象，可用其他应用查看原版。" else "静态幻灯片预览")
    }

    /** Use cached chart values in the presentation. Embedded or external spreadsheets are not opened. */
    private fun drawChart(canvas: Canvas, box: RectF, plot: Node, palette: Map<String, Int>) {
        val series = plot.children.filter { it.name == "ser" }
        fun points(node: Node?): Map<Int, String> {
            val cache = node?.first("numCache") ?: node?.first("strCache") ?: node?.first("numLit") ?: node?.first("strLit")
            return cache?.children.orEmpty().filter { it.name == "pt" }.mapNotNull { p ->
                val index = p.attrs["idx"]?.toIntOrNull()?.takeIf { it in 0..1000 } ?: return@mapNotNull null
                index to p.child("v")?.text?.toString().orEmpty()
            }.toMap()
        }
        val datasets = series.map { points(it.child("val") ?: it.child("yVal")).mapValues { pt -> pt.value.toFloatOrNull()?.takeIf(Float::isFinite) } }
        val values = datasets.flatMap { it.values }.filterNotNull()
        if (values.isEmpty()) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun ink(i: Int) = palette["accent${i % 6 + 1}"] ?: listOf(Color.rgb(44,104,127),Color.rgb(179,109,62),Color.rgb(70,130,83))[i % 3]
        val labels = points(series.firstOrNull()?.child("cat"))
        val chart = RectF(box.left + box.width()*0.09f, box.top + box.height()*0.06f, box.right - box.width()*0.03f, box.bottom - box.height()*0.16f)
        canvas.save()
        canvas.clipRect(box)
        val grouped = plot.child("grouping")?.attrs?.get("val")
        val simpleBars = plot.name == "barChart" && plot.child("barDir")?.attrs?.get("val") == "col" && grouped in setOf(null, "clustered")
        val simpleLine = plot.name == "lineChart" && grouped in setOf(null, "standard")
        if (plot.name == "pieChart") {
            val slices = datasets.first().values.map { (it ?: 0f).coerceAtLeast(0f) }
            val total = slices.sum()
            var angle = -90f
            if (total > 0) slices.forEachIndexed { i, v ->
                val sweep = v / total * 360f
                paint.color = ink(i); canvas.drawArc(chart, angle, sweep, true, paint); angle += sweep
            }
        } else if (simpleBars || simpleLine) {
            val min = minOf(0f, values.min())
            val max = maxOf(0f, values.max())
            val range = (max - min).coerceAtLeast(0.0001f)
            fun y(v: Float) = chart.bottom - (v - min) / range * chart.height()
            val count = (datasets.maxOfOrNull { it.keys.maxOrNull() ?: 0 } ?: 0) + 1
            val step = chart.width() / count
            paint.color = Color.DKGRAY
            canvas.drawLine(chart.left, y(0f), chart.right, y(0f), paint)
            datasets.forEachIndexed { i, data ->
                paint.color = ink(i)
                var previous: PointF? = null
                for (n in 0 until count) {
                    val value = data[n] ?: continue
                    val x = chart.left + (n + 0.5f) * step
                    val end = y(value)
                    if (simpleLine) {
                        previous?.let { canvas.drawLine(it.x, it.y, x, end, paint) }
                        canvas.drawCircle(x, end, 2f, paint)
                        previous = PointF(x, end)
                    } else {
                        val bw = step * 0.8f / datasets.size
                        val left = chart.left + n * step + 0.1f * step + i * bw
                        canvas.drawRect(left, minOf(y(0f),end), left + bw, maxOf(y(0f),end), paint)
                    }
                }
            }
            paint.color = Color.DKGRAY
            paint.textSize = (box.height() * 0.055f).coerceIn(7f,16f)
            paint.textAlign = Paint.Align.CENTER
            for (n in 0 until count step (count / 5).coerceAtLeast(1)) {
                labels[n]?.let { canvas.drawText(it.take(12), chart.left + (n + 0.5f)*step, box.bottom - 1f, paint) }
            }
        } else {
            // Keep values and their real x/category labels for charts with non-category axes or stacking.
            paint.color = Color.DKGRAY
            paint.textSize = (box.height() / 13f).coerceIn(8f, 18f)
            var y = box.top + paint.textSize
            for (s in series) {
                val x = points(s.child("cat") ?: s.child("xVal"))
                val vals = points(s.child("val") ?: s.child("yVal"))
                val label = s.child("tx")?.first("v")?.text?.toString().orEmpty()
                if (label.isNotBlank()) { canvas.drawText(label, box.left + 3, y, paint); y += paint.textSize * 1.3f }
                for ((i,value) in vals) {
                    if (y > box.bottom) break
                    canvas.drawText(listOfNotNull(x[i], value).joinToString("   "), box.left + 3, y, paint)
                    y += paint.textSize * 1.3f
                }
            }
        }
        canvas.restore()
    }

    private fun color(rgb: String?) = rgb?.takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }?.let { Color.parseColor("#$it") }
}
