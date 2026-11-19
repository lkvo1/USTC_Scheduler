package cn.edu.ustc.scheduler.feature.campus

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/** Static preview of the current slide list in PowerPoint 97–2003 files (MS-CFB, MS-PPT and MS-ODRAW). */
internal object ClassicSlides {
    private fun ByteArray.u16(p: Int) = (this[p].toInt() and 255) or ((this[p + 1].toInt() and 255) shl 8)
    private fun ByteArray.i32(p: Int) = u16(p) or (u16(p + 2) shl 16)
    private data class Record(val type: Int, val options: Int, val start: Int, val end: Int)
    private fun ByteArray.record(p: Int, limit: Int = size): Record {
        require(p >= 0 && p <= limit - 8 && limit <= size)
        val length = i32(p + 4)
        require(length in 0..limit - p - 8)
        return Record(u16(p + 2), u16(p), p + 8, p + 8 + length)
    }
    private fun ByteArray.children(parent: Record) = sequence {
        var p = parent.start
        while (p <= parent.end - 8) { val r = record(p, parent.end); yield(r); p = r.end }
    }

    fun isPowerPoint(file: File) = runCatching {
        RandomAccessFile(file, "r").use { Compound(it).stream("Current User", 128 * 1024).record(0).type == 4086 }
    }.getOrDefault(false)

    fun page(file: File, index: Int, pixels: Int): BbPage = RandomAccessFile(file, "r").use { input ->
        val ole = Compound(input)
        val user = ole.stream("Current User", 128 * 1024)
        val current = user.record(0)
        require(current.type == 4086 && current.end - current.start >= 12 && user.i32(current.start + 4) == 0xE391C05F.toInt())
        val bytes = ole.stream("PowerPoint Document", 48 * 1024 * 1024)
        var edit = user.i32(current.start + 8)
        val seen = HashSet<Int>()
        val objects = HashMap<Int, Int>()
        var documentId: Int? = null
        while (edit != 0) {
            require(seen.add(edit) && seen.size < 4096)
            val record = bytes.record(edit)
            require(record.type == 4085 && record.end - record.start >= 24)
            if (documentId == null) documentId = bytes.i32(record.start + 16)
            val directory = bytes.record(bytes.i32(record.start + 12))
            require(directory.type in 6001..6002)
            var p = directory.start
            while (p < directory.end) {
                val descriptor = bytes.i32(p)
                val first = descriptor and 0xfffff
                val count = descriptor ushr 20
                p += 4
                require(count > 0 && count <= (directory.end - p) / 4 && objects.size < 250_000)
                repeat(count) { n -> objects.putIfAbsent(first + n, bytes.i32(p)); p += 4 }
            }
            edit = bytes.i32(record.start + 8)
        }
        val doc = bytes.record(requireNotNull(objects[requireNotNull(documentId)]))
        require(doc.type == 1000)
        val list = bytes.children(doc).first { it.type == 4080 && it.options ushr 4 == 0 }
        var slide = -1
        var slideRef: Int? = null
        val paragraphs = mutableListOf<String>()
        fun addText(record: Record, target: MutableList<String>) {
            val charset = when (record.type) { 4000 -> Charsets.UTF_16LE; 4008 -> Charsets.ISO_8859_1; else -> return }
            require(record.end - record.start <= 2_000_000)
            val text = String(bytes, record.start, record.end - record.start, charset)
                .replace('\r', '\n').replace('\u000b','\n').trim('\u0000', ' ', '\n')
            if (text.isNotBlank()) target.add(text)
        }
        for (record in bytes.children(list)) {
            if (record.type == 1011) {
                slide++
                if (slide == index) slideRef = bytes.i32(record.start)
            } else if (slide == index) addText(record, paragraphs)
        }
        require(slide >= 0)
        if (index !in 0..slide) return@use BbPage(slide + 1)
        // A slide may store text boxes in its own OfficeArt ClientTextbox instead of in the outline.
        var rendered: Bitmap? = null
        slideRef?.let(objects::get)?.let { pos ->
            val own = mutableListOf<String>()
            fun visit(parent: Record, depth: Int) {
                require(depth < 48)
                for (child in bytes.children(parent)) when {
                    child.type in setOf(4000, 4008) -> addText(child, own)
                    child.options and 15 == 15 || child.type == 0xF00D -> visit(child, depth + 1)
                }
            }
            val slideRecord = bytes.record(pos)
            if (slideRecord.type == 1006) {
                visit(slideRecord, 0)
                rendered = runCatching { render(bytes, doc, slideRecord, paragraphs, pixels, ole) }.getOrNull()
            }
            val outline = paragraphs.toSet()
            paragraphs += own.filterNot { it in outline }
        }
        val body = paragraphs.joinToString("\n\n").takeIf { it.isNotBlank() }
        BbPage(slide + 1, rendered, body, if (rendered != null) "静态幻灯片预览" else if (body != null) "本页提供文字预览。"
            else "此页没有可显示的图文，可用其他应用查看原始版面。")
    }

    private fun ByteArray.descendants(root: Record, type: Int): List<Record> {
        val records = ArrayList<Record>()
        fun walk(parent: Record, depth: Int) {
            require(depth < 48)
            for (child in children(parent)) {
                if (child.type == type) records.add(child)
                else if (child.options and 15 == 15 || child.type in setOf(1035, 1036, 0xF00D)) walk(child, depth + 1)
            }
        }
        walk(root, 0)
        return records
    }

    private fun render(bytes: ByteArray, doc: Record, slide: Record, outline: List<String>, pixels: Int, ole: Compound): Bitmap? {
        val atom = bytes.children(doc).first { it.type == 1001 }
        val w = bytes.i32(atom.start)
        val h = bytes.i32(atom.start + 4)
        require(w > 0 && h.toFloat() / w in 0.25f..3f)
        val width = minOf(pixels, (2200L * w / h).toInt()).coerceAtLeast(1)
        val bitmap = createBitmap(width, (width.toLong() * h / w).toInt().coerceAtLeast(1))
        val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE); scale(width.toFloat() / w, width.toFloat() / w) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val store by lazy { bytes.descendants(doc, 0xF007) }
        val pictures by lazy { runCatching { ole.slices("Pictures") }.getOrNull() }
        var painted = false
        for (shape in bytes.descendants(slide, 0xF004)) {
            val parts = bytes.children(shape).toList()
            val anchor = parts.find { it.type == 0xF010 } ?: continue
            if (anchor.end - anchor.start != 8) continue
            fun coord(offset: Int) = bytes.u16(anchor.start + offset).toShort().toFloat()
            val box = RectF(coord(2), coord(0), coord(4), coord(6))
            if (box.width() < 1 || box.height() < 1) continue
            val props = parts.find { it.type == 0xF00B }
            fun property(id: Int): Int? {
                if (props == null) return null
                val count = minOf(props.options ushr 4, (props.end - props.start) / 6)
                for (i in 0 until count) {
                    val p = props.start + i * 6
                    if ((bytes.u16(p) and 0x3fff) == id) return bytes.i32(p + 2)
                }
                return null
            }
            property(385)?.takeIf { it ushr 24 == 0 }?.let { rgb ->
                paint.color = Color.rgb(rgb and 255, rgb ushr 8 and 255, rgb ushr 16 and 255)
                canvas.drawRect(box, paint)
            }
            property(260)?.let { index ->
                val bse = store.getOrNull(index - 1) ?: return@let
                val readPicture = pictures ?: return@let
                val pos = bytes.i32(bse.start + 28)
                val header = readPicture(pos, 8)
                if (header.u16(2) !in setOf(0xF01D, 0xF01E, 0xF029, 0xF02A)) return@let
                val skip = if (((header.u16(0) ushr 4) and 1) == 0) 17 else 33
                val len = header.i32(4) - skip
                if (len !in 1..16_777_216) return@let
                val data = readPicture(Math.addExact(pos, 8 + skip), len)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, len, options)
                if (options.outWidth <= 0 || options.outHeight <= 0) return@let
                sampleImage(options, width)
                BitmapFactory.decodeByteArray(data, 0, len, options)?.let {
                    paint.color = Color.WHITE
                    canvas.drawBitmap(it, null, box, paint)
                    it.recycle()
                    painted = true
                }
            }
            val textbox = parts.find { it.type == 0xF00D } ?: continue
            val content = bytes.children(textbox).mapNotNull { r -> when (r.type) {
                3998 -> outline.getOrNull(bytes.i32(r.start))
                4000, 4008 -> String(bytes, r.start, r.end - r.start, if (r.type == 4000) Charsets.UTF_16LE else Charsets.ISO_8859_1)
                else -> null
            } }.joinToString("\n").replace('\r','\n').trim()
            if (content.isEmpty()) continue
            val title = bytes.children(textbox).firstOrNull { it.type == 3999 }?.let { bytes.i32(it.start) } in setOf(0,6)
            val pen = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = minOf(w * (if (title) 0.047f else 0.027f), box.height() * 0.8f).coerceAtLeast(1f)
                isFakeBoldText = title
            }
            val lines = StaticLayout.Builder.obtain(content, 0, content.length, pen, box.width().toInt().coerceIn(1, 32000))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).setMaxLines(200).build()
            canvas.withClip(box) {
                translate(box.left, box.top)
                lines.draw(this)
            }
            painted = true
        }
        if (!painted) { bitmap.recycle(); return null }
        return bitmap
    }

    private class Compound(private val input: RandomAccessFile) {
        private fun read(at: Long, length: Int): ByteArray {
            require(at >= 0 && at <= input.length() - length)
            return ByteArray(length).also { input.seek(at); input.readFully(it) }
        }
        private val header = read(0, 512)
        private val width: Int
        private val sectors: Int
        private val fatIds = mutableListOf<Int>()
        private val fat = HashMap<Int, ByteArray>()
        private val directory: ByteArray
        private val smallFat by lazy { streamBytes(header.i32(60), null, 4 * 1024 * 1024) }
        private val miniSectors by lazy { chain(directory.i32(116), sectors) }

        init {
            require(header.i32(0) == 0xE011CFD0.toInt() && header.i32(4) == 0xE11AB1A1.toInt() && header.u16(28) == 0xfffe)
            require(header.u16(30) in setOf(9,12) && header.u16(32) == 6 && header.i32(56) == 4096)
            width = 1 shl header.u16(30)
            sectors = (input.length() / width - 1).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
            fun accept(id: Int) { if (id >= 0) { require(id < sectors); fatIds.add(id) } }
            repeat(109) { accept(header.i32(76 + 4 * it)) }
            val needed = header.i32(44)
            require(needed in 1..((sectors - 1) / (width / 4) + 1))
            var difat = header.i32(68)
            val seen = HashSet<Int>()
            while (fatIds.size < needed) {
                require(seen.add(difat) && seen.size <= sectors)
                val block = sector(difat)
                repeat(width / 4 - 1) { accept(block.i32(it * 4)) }
                difat = block.i32(width - 4)
            }
            require(fatIds.size == needed)
            directory = streamBytes(header.i32(48), null, 4 * 1024 * 1024)
            require(directory.size >= 128 && directory[66].toInt() == 5)
        }
        private fun sector(id: Int): ByteArray {
            require(id in 0 until sectors)
            return read((id + 1L) * width, width)
        }
        private fun next(id: Int): Int {
            val i = id / (width / 4)
            return fat.getOrPut(i) { sector(fatIds[i]) }.i32((id % (width / 4)) * 4)
        }
        private fun chain(first: Int, limit: Int): List<Int> {
            val result = LinkedHashSet<Int>()
            var id = first
            while (id != -2) { require(id in 0 until sectors && result.size < limit && result.add(id)); id = next(id) }
            return result.toList()
        }
        private fun streamBytes(first: Int, size: Int?, cap: Int): ByteArray {
            val chain = chain(first, (cap + width - 1) / width)
            val bytes = size ?: chain.size * width
            require(bytes <= cap && bytes <= chain.size * width)
            val result = ByteArray(bytes)
            for ((i,id) in chain.withIndex()) {
                val start = i * width
                if (start >= bytes) break
                val n = minOf(width, bytes - start)
                input.seek((id + 1L) * width)
                input.readFully(result, start, n)
            }
            return result
        }
        private fun entry(name: String): Pair<Int, Int> {
            // Only the root storage's siblings are candidates. Embedded Office objects have their own storages.
            val stack = ArrayDeque<Int>().apply { addLast(directory.i32(76)) }
            val seen = HashSet<Int>()
            while (stack.isNotEmpty()) {
                val id = stack.removeLast()
                if (id == -1) continue
                require(id in 0 until directory.size / 128 && seen.add(id))
                val p = id * 128
                stack.addLast(directory.i32(p + 68)); stack.addLast(directory.i32(p + 72))
                val length = directory.u16(p + 64)
                if (directory[p + 66].toInt() != 2 || length !in 2..64) continue
                if (!String(directory, p, length - 2, Charsets.UTF_16LE).equals(name, true)) continue
                val size = directory.i32(p + 120)
                require(size > 0 && (header.u16(26) == 3 || directory.i32(p + 124) == 0))
                return directory.i32(p + 116) to size
            }
            error("Missing PowerPoint stream")
        }

        fun stream(name: String, cap: Int): ByteArray {
            val (start, size) = entry(name)
            require(size <= cap)
            if (size >= 4096) return streamBytes(start, size, cap)
            var sid = start
            val result = ByteArrayOutputStream(size)
            val visited = HashSet<Int>()
            while (result.size() < size) {
                require(sid in 0 until smallFat.size / 4 && visited.add(sid))
                val offset = sid.toLong() * 64
                val parent = miniSectors[(offset / width).toInt()]
                result.write(read((parent + 1L) * width + offset % width, minOf(64, size - result.size())))
                sid = smallFat.i32(sid * 4)
            }
            return result.toByteArray()
        }

        /** Lecture decks can have a large Pictures stream. Only read the current slide's image bytes. */
        fun slices(name: String): (Int, Int) -> ByteArray {
            val (first, size) = entry(name)
            if (size < 4096) {
                val small = stream(name, 4096)
                return { offset, count ->
                    require(offset >= 0 && count >= 0 && offset <= size - count)
                    small.copyOfRange(offset, offset + count)
                }
            }
            val blocks = chain(first, ((size.toLong() + width - 1) / width).toInt())
            return { offset, count ->
                require(offset >= 0 && count >= 0 && offset <= size - count)
                val result = ByteArray(count)
                var used = 0
                while (used < count) {
                    val pos = offset + used
                    val sid = blocks[pos / width]
                    val n = minOf(width - pos % width, count - used)
                    input.seek((sid + 1L) * width + pos % width)
                    input.readFully(result, used, n)
                    used += n
                }
                result
            }
        }
    }
}
