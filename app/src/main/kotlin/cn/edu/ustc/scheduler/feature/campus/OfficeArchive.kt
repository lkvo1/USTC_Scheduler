package cn.edu.ustc.scheduler.feature.campus

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.net.URI
import java.util.zip.ZipFile

internal class OfficeNode(val name: String, val attrs: Map<String, String>) {
    val children = mutableListOf<OfficeNode>()
    val text = StringBuilder()
    fun child(tag: String) = children.find { it.name == tag }
    fun paragraphs(target: MutableList<String>) {
        if (name == "p") {
            val line = children.joinToString("") { it.child("t")?.text?.toString().orEmpty() }.trim()
            if (line.isNotEmpty()) target.add(line)
        } else children.forEach { it.paragraphs(target) }
    }
    fun first(tag: String): OfficeNode? = if (name == tag) this else children.firstNotNullOfOrNull { it.first(tag) }
    fun number(attr: String, fallback: Float = 0f) = attrs[attr]?.toFloatOrNull()?.takeIf(Float::isFinite) ?: fallback
}

/** Both Office readers resolve parts inside the local ZIP and ignore external relationships. */
internal class OfficeArchive(file: File, private val folder: String) : Closeable {
    val zip = ZipFile(file)
    override fun close() = zip.close()

    fun xml(path: String): OfficeNode {
        val entry = requireNotNull(zip.getEntry(path))
        require(entry.size in 1..4_194_304L)
        val bytes = ByteArray(entry.size.toInt())
        DataInputStream(zip.getInputStream(entry)).use { input ->
            input.readFully(bytes)
            require(input.read() == -1)
        }
        return bytes.inputStream().use { stream ->
            val parser = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                setInput(stream, null)
            }
            val root = OfficeNode("", emptyMap())
            val stack = ArrayDeque<OfficeNode>().apply { addLast(root) }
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
                        val node = OfficeNode(parser.name, attrs)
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

    data class Rel(val path: String, val type: String)
    fun relations(part: String): Map<String, Rel> {
        val dir = part.substringBeforeLast('/', "")
        val path = "$dir/_rels/${part.substringAfterLast('/')}.rels".trimStart('/')
        if (zip.getEntry(path) == null) return emptyMap()
        return xml(path).children.filter { it.name == "Relationship" && it.attrs["TargetMode"] != "External" }.mapNotNull { node ->
            val target = node.attrs["Target"] ?: return@mapNotNull null
            val resolved = runCatching { URI("/$part").resolve(target.replace(" ", "%20")).normalize() }.getOrNull() ?: return@mapNotNull null
            val local = resolved.path?.trimStart('/') ?: return@mapNotNull null
            if (resolved.isAbsolute || resolved.rawAuthority != null || !local.startsWith("$folder/") || ".." in local.split('/')) return@mapNotNull null
            node.attrs["Id"]?.let { it to Rel(local, node.attrs["Type"].orEmpty().substringAfterLast('/')) }
        }.toMap()
    }
}
