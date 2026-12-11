package app.linkpoint.core.util

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * Shared XXE-hardened DOM parsing, child-element traversal, and XML escaping helpers for `:core`.
 */
internal object XmlSupport {
    private val XXE_FEATURES = listOf(
        "http://apache.org/xml/features/disallow-doctype-decl" to true,
        "http://xml.org/sax/features/external-general-entities" to false,
        "http://xml.org/sax/features/external-parameter-entities" to false,
    )

    fun newSafeDocumentBuilder(): DocumentBuilder {
        val factory = DocumentBuilderFactory.newInstance()
        // Never resolve DTDs or external entities on untrusted XML inputs.
        for ((feature, value) in XXE_FEATURES) {
            runCatching { factory.setFeature(feature, value) }.getOrNull()
        }
        factory.isExpandEntityReferences = false
        return factory.newDocumentBuilder()
    }

    fun parseDocument(bytes: ByteArray): Document =
        newSafeDocumentBuilder().parse(ByteArrayInputStream(bytes))

    fun childElements(parent: Element?): List<Element> {
        parent ?: return emptyList()
        val out = ArrayList<Element>()
        var node: Node? = parent.firstChild
        while (node != null) {
            if (node is Element) out.add(node)
            node = node.nextSibling
        }
        return out
    }

    fun firstChildByTag(parent: Element?, tag: String): Element? {
        parent ?: return null
        var node: Node? = parent.firstChild
        while (node != null) {
            if (node is Element && node.tagName == tag) return node
            node = node.nextSibling
        }
        return null
    }

    fun childElementsByTag(parent: Element?, tag: String): List<Element> {
        parent ?: return emptyList()
        val out = ArrayList<Element>()
        var node: Node? = parent.firstChild
        while (node != null) {
            if (node is Element && node.tagName == tag) out.add(node)
            node = node.nextSibling
        }
        return out
    }

    fun escapeXml(text: String, escapeQuotes: Boolean = false): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> if (escapeQuotes) append("&quot;") else append(c)
                '\'' -> if (escapeQuotes) append("&apos;") else append(c)
                else -> append(c)
            }
        }
    }
}
