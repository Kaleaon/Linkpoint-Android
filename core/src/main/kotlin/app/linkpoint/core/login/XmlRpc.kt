package app.linkpoint.core.login

import app.linkpoint.core.util.XmlSupport
import java.util.Base64
import org.w3c.dom.Element

/**
 * The small slice of XML-RPC the login service speaks. Values map to Kotlin types:
 * string -> String, int/i4 -> Int, boolean -> Boolean, double -> Double, base64 -> ByteArray,
 * struct -> Map<String, Any?>, array -> List<Any?>.
 */
object XmlRpc {
    data class MethodCall(val method: String, val parameters: List<Any?>)

    fun methodCall(method: String, struct: Map<String, Any?>): String {
        val sb = StringBuilder("<?xml version=\"1.0\"?>\n<methodCall>\n<methodName>")
        sb.append(XmlSupport.escapeXml(method)).append("</methodName>\n<params>\n<param>\n")
        writeValue(sb, struct)
        sb.append("\n</param>\n</params>\n</methodCall>\n")
        return sb.toString()
    }

    fun methodResponse(value: Any?): String = buildString {
        append("<?xml version=\"1.0\"?><methodResponse><params><param>")
        writeValue(this, value)
        append("</param></params></methodResponse>")
    }

    fun parseMethodCall(xml: String): MethodCall {
        val doc = parseDocument(xml)
        val root = doc.documentElement
        require(root.tagName == "methodCall") { "Not an XML-RPC method call" }
        val method = XmlSupport.firstChildByTag(root, "methodName")?.textContent
            ?: throw IllegalArgumentException("No XML-RPC method name")
        val params = XmlSupport.firstChildByTag(root, "params")
        val values = params?.let { p ->
            XmlSupport.childElementsByTag(p, "param").map { param ->
                parseValue(XmlSupport.firstChildByTag(param, "value") ?: throw NoSuchElementException("No <value> in <param>"))
            }
        }.orEmpty()
        return MethodCall(method, values)
    }

    private fun writeValue(sb: StringBuilder, v: Any?) {
        sb.append("<value>")
        when (v) {
            null -> sb.append("<string></string>")
            is Boolean -> sb.append("<boolean>").append(if (v) 1 else 0).append("</boolean>")
            is Int -> sb.append("<int>").append(v).append("</int>")
            is Double -> sb.append("<double>").append(v).append("</double>")
            is String -> sb.append("<string>").append(XmlSupport.escapeXml(v)).append("</string>")
            is Map<*, *> -> {
                sb.append("<struct>")
                for ((k, x) in v) {
                    sb.append("<member><name>").append(XmlSupport.escapeXml(k.toString())).append("</name>")
                    writeValue(sb, x)
                    sb.append("</member>")
                }
                sb.append("</struct>")
            }
            is Iterable<*> -> {
                sb.append("<array><data>")
                for (x in v) writeValue(sb, x)
                sb.append("</data></array>")
            }
            else -> throw IllegalArgumentException("Cannot encode ${v::class.simpleName} as XML-RPC")
        }
        sb.append("</value>")
    }

    class Fault(val code: Int, val text: String) : Exception("XML-RPC fault $code: $text")

    /** Parse a methodResponse. Returns the single result value; throws [Fault] for a fault response. */
    fun parseResponse(xml: String): Any? {
        val root = parseDocument(xml).documentElement
        require(root.tagName == "methodResponse") { "Not an XML-RPC response" }
        val fault = XmlSupport.firstChildByTag(root, "fault")
        if (fault != null) {
            val value = (XmlSupport.firstChildByTag(fault, "value") ?: throw NoSuchElementException("No <value> in <fault>")).let(::parseValue) as? Map<*, *>
            throw Fault((value?.get("faultCode") as? Int) ?: 0, value?.get("faultString")?.toString() ?: "Unknown fault")
        }
        val params = XmlSupport.firstChildByTag(root, "params") ?: throw IllegalArgumentException("No params in response")
        val param = XmlSupport.firstChildByTag(params, "param") ?: throw NoSuchElementException("No <param> in <params>")
        return parseValue(XmlSupport.firstChildByTag(param, "value") ?: throw NoSuchElementException("No <value> in <param>"))
    }

    private fun parseDocument(xml: String): org.w3c.dom.Document = try {
        XmlSupport.parseDocument(xml.toByteArray(Charsets.UTF_8))
    } catch (e: Exception) {
        throw IllegalArgumentException("The server's response was not valid XML", e)
    }

    private fun parseValue(value: Element): Any? {
        val inner = XmlSupport.childElements(value).firstOrNull() ?: return value.textContent ?: ""
        val text = inner.textContent ?: ""
        return when (inner.tagName) {
            "string" -> text
            "int", "i4", "i8" -> text.trim().toLongOrNull()?.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else it } ?: 0
            "boolean" -> text.trim() == "1" || text.trim().equals("true", true)
            "double" -> text.trim().toDoubleOrNull() ?: 0.0
            "base64" -> Base64.getMimeDecoder().decode(text.trim())
            "dateTime.iso8601" -> text.trim()
            "nil" -> null
            "struct" -> {
                val map = LinkedHashMap<String, Any?>()
                for (member in XmlSupport.childElementsByTag(inner, "member")) {
                    val name = (XmlSupport.firstChildByTag(member, "name") ?: throw NoSuchElementException("No <name> in <member>")).textContent ?: ""
                    map[name] = parseValue(XmlSupport.firstChildByTag(member, "value") ?: throw NoSuchElementException("No <value> in <member>"))
                }
                map
            }
            "array" -> {
                val data = XmlSupport.firstChildByTag(inner, "data") ?: throw NoSuchElementException("No <data> in <array>")
                XmlSupport.childElementsByTag(data, "value").map { parseValue(it) }
            }
            else -> throw IllegalArgumentException("Unknown XML-RPC type <${inner.tagName}>")
        }
    }
}
