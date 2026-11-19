package cn.edu.ustc.scheduler.feature.campus

import java.io.File

internal data class WordRun(val text: String, val bold: Boolean, val italic: Boolean, val underline: Boolean)
internal sealed interface WordBlock {
    data class Paragraph(val runs: List<WordRun>, val heading: Int?, val align: String?, val prefix: String) : WordBlock
    data class Picture(val path: String?, val description: String) : WordBlock
    data class Table(val rows: List<List<Cell>>) : WordBlock
    data class Cell(val span: Int, val content: List<WordBlock>)
}

internal fun WordBlock.plain(): String = when (this) {
    is WordBlock.Paragraph -> prefix + runs.joinToString("") { it.text }
    is WordBlock.Picture -> description
    is WordBlock.Table -> rows.joinToString("\n") { row -> row.joinToString("\t") { cell -> cell.content.joinToString("\n") { it.plain() } } }
}

internal data class WordPage(val blocks: List<WordBlock>)

/** Word pages reflow at the reader's font size. Author-supplied page breaks are retained. */
internal class BbWord(private val archive: OfficeArchive) {
    private val main = "word/document.xml"
    private val relations = archive.relations(main)
    private fun companionPart(type: String): OfficeNode? {
        val path = relations.values.firstOrNull { it.type == type }?.path ?: "word/$type.xml"
        return if (archive.zip.getEntry(path) != null) archive.xml(path) else null
    }
    private val styles = companionPart("styles")?.children.orEmpty().associateBy { it.attrs["styleId"] }
    private val numbering = companionPart("numbering")
    private val lists = numbering?.children.orEmpty().filter { it.name == "num" }.associateBy { it.attrs["numId"] }
    private val abstracts = numbering?.children.orEmpty().filter { it.name == "abstractNum" }.associateBy { it.attrs["abstractNumId"] }
    private val counters = mutableMapOf<Pair<String, Int>, Int>()
    private fun OfficeNode.value(tag: String) = child(tag)?.attrs?.get("val")
    private fun OfficeNode.on(tag: String) = child(tag)?.let { it.attrs["val"] !in setOf("0", "false", "off", "none") } == true

    private fun heading(props: OfficeNode?): Int? {
        val direct = props?.value("outlineLvl")?.toIntOrNull()
        if (direct != null) return direct.takeIf { it in 0..8 }?.plus(1)
        var id = props?.value("pStyle")
        val seen = HashSet<String>()
        while (id != null && seen.add(id)) {
            val style = styles[id]
            val level = style?.child("pPr")?.value("outlineLvl")?.toIntOrNull()
            if (level != null) return level.takeIf { it in 0..8 }?.plus(1)
            val name = style?.value("name") ?: id
            if (name.equals("Title", true) || name == "标题") return 1
            Regex("""(?:heading|标题)\s*([1-9])""", RegexOption.IGNORE_CASE).matchEntire(name)?.let { return it.groupValues[1].toInt() }
            id = style?.value("basedOn")
        }
        return null
    }

    private fun listPrefix(props: OfficeNode?): String {
        val properties = props?.child("numPr") ?: return ""
        val id = properties.value("numId")?.takeUnless { it == "0" } ?: return ""
        val depth = properties.value("ilvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
        val list = lists[id]
        val definition = list?.value("abstractNumId")?.let(abstracts::get)
        fun numberOverride(d: Int) = list?.children?.find { it.name == "lvlOverride" && it.attrs["ilvl"] == d.toString() }
        fun level(d: Int) = numberOverride(d)?.child("lvl") ?: definition?.children?.find { it.name == "lvl" && it.attrs["ilvl"] == d.toString() }
        val spec = level(depth)
        val start = numberOverride(depth)?.value("startOverride")?.toIntOrNull() ?: spec?.value("start")?.toIntOrNull() ?: 1
        counters[id to depth] = counters[id to depth]?.plus(1) ?: start
        for (n in depth + 1..8) counters.remove(id to n)
        val indent = "  ".repeat(depth)
        if (spec?.value("numFmt") == "none") return indent
        if (spec?.value("numFmt") in setOf(null, "bullet")) return indent + "•  "
        val pattern = spec?.value("lvlText") ?: "%${depth + 1}."
        return indent + Regex("%([1-9])").replace(pattern) {
            val n = it.groupValues[1].toInt() - 1
            (counters[id to n] ?: level(n)?.value("start")?.toIntOrNull() ?: 1).toString()
        } + "  "
    }

    private fun paragraph(node: OfficeNode, emit: (WordBlock) -> Unit, pageBreak: () -> Unit) {
        val props = node.child("pPr")
        val level = heading(props)
        val align = props?.value("jc")
        var prefix = listPrefix(props)
        if (props?.on("pageBreakBefore") == true) pageBreak()
        val runs = ArrayList<WordRun>()
        fun flush() {
            if (runs.isEmpty()) return
            emit(WordBlock.Paragraph(runs.toList(), level, align, prefix))
            prefix = ""
            runs.clear()
        }
        fun walk(part: OfficeNode, format: OfficeNode?) {
            fun append(value: String) {
                if (value.isNotEmpty()) runs += WordRun(value, format?.on("b") == true, format?.on("i") == true, format?.on("u") == true)
            }
            when (part.name) {
                "t" -> append(part.text.toString())
                "tab" -> append("\t")
                "br", "cr" -> if (part.attrs["type"] == "page") { flush(); pageBreak() } else append("\n")
                "lastRenderedPageBreak" -> { flush(); pageBreak() }
                "noBreakHyphen" -> append("‑")
                "softHyphen" -> append("\u00ad")
                "drawing", "pict" -> {
                    val embed = part.first("blip")?.attrs?.get("r:embed") ?: part.first("imagedata")?.attrs?.get("r:id")
                    val media = embed?.let(relations::get)?.takeIf { it.type == "image" }
                    val alt = part.first("docPr")?.attrs?.get("descr").orEmpty()
                    if (media != null || alt.isNotBlank()) { flush(); emit(WordBlock.Picture(media?.path, alt)) }
                }
                "AlternateContent" -> (part.child("Choice") ?: part.child("Fallback"))?.let { walk(it, format) }
                "r" -> {
                    val rp = part.child("rPr")
                    if (rp?.on("vanish") != true) part.children.forEach { walk(it, rp) }
                }
                "del", "moveFrom", "instrText", "pPr", "rPr", "delText" -> Unit
                else -> part.children.forEach { walk(it, format) }
            }
        }
        node.children.forEach { walk(it, null) }
        flush()
    }

    private fun blocks(node: OfficeNode, emit: (WordBlock) -> Unit, pageBreak: () -> Unit) {
        when (node.name) {
            "p" -> paragraph(node, emit, pageBreak)
            "tbl" -> {
                // Keep columns aligned and split long tables at row boundaries for mobile reading.
                val rows = ArrayList<List<WordBlock.Cell>>()
                var weight = 0
                fun flush() {
                    if (rows.isNotEmpty()) emit(WordBlock.Table(rows.toList()))
                    rows.clear(); weight = 0
                }
                for (row in node.children.filter { it.name == "tr" }) {
                    val cells = row.children.filter { it.name == "tc" }.map { cell ->
                        val content = mutableListOf<WordBlock>()
                        cell.children.forEach { blocks(it, { block -> content.add(block) }, {}) }
                        val span = cell.child("tcPr")?.value("gridSpan")?.toIntOrNull()?.coerceIn(1, 64) ?: 1
                        WordBlock.Cell(span, content)
                    }
                    if (cells.isEmpty()) continue
                    rows += cells
                    weight += cells.sumOf { cell -> cell.content.sumOf { it.plain().length } }
                    if (rows.size >= 12 || weight >= 2000) flush()
                }
                flush()
            }
            "body", "sdt", "sdtContent", "customXml", "ins", "moveTo" -> node.children.forEach { blocks(it, emit, pageBreak) }
            "AlternateContent" -> (node.child("Choice") ?: node.child("Fallback"))?.children?.forEach { blocks(it, emit, pageBreak) }
        }
    }

    private fun pages(): List<WordPage> {
        val pages = mutableListOf<WordPage>()
        var current = mutableListOf<WordBlock>()
        var weight = 0
        fun finish() {
            if (current.isEmpty()) return
            pages += WordPage(current)
            current = mutableListOf()
            weight = 0
        }
        val body = requireNotNull(archive.xml(main).child("body"))
        blocks(body, { block ->
            val added = if (block is WordBlock.Picture) 800 else block.plain().length + 32
            if (current.isNotEmpty() && weight + added > 2600) finish()
            current += block
            weight += added
        }, ::finish)
        finish()
        return pages.ifEmpty { listOf(WordPage(emptyList())) }
    }

    companion object {
        fun read(file: File): List<WordPage> = OfficeArchive(file, "word").use { BbWord(it).pages() }
    }
}
