package com.vibeplayer.net

import com.vibeplayer.player.quietly
import java.io.StringReader
import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/** Small namespace-aware DOM helpers for the WebDAV and DLNA replies (P13). */
internal object Xml {
    /** Titles with a bare "&" or a control character are common in the lists of small servers: those are put right. */
    fun parse(text: String): Element? = read(text)
        ?: CONTROL.replace(BARE_AMPERSAND.replace(text, "&amp;"), "").takeIf { it != text }?.let(::read)

    private val BARE_AMPERSAND = Regex("&(?!(?:amp|lt|gt|quot|apos|#\\d{1,7}|#x[0-9a-fA-F]{1,6});)")
    private val CONTROL = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")

    private fun read(text: String): Element? = try {
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // No external entities or DTDs from a server.
            quietly { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }
        f.newDocumentBuilder().parse(InputSource(StringReader(text))).documentElement
    } catch (e: Exception) {
        null
    }

    fun children(e: Element, local: String): List<Element> {
        val out = ArrayList<Element>()
        val nodes = e.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && (n.localName ?: n.nodeName.substringAfter(':')) == local) out += n as Element
        }
        return out
    }

    fun child(e: Element, local: String): Element? = children(e, local).firstOrNull()

    /** All descendants with this local name. */
    fun all(e: Element, local: String): List<Element> {
        val nodes = e.getElementsByTagNameNS("*", local)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    fun text(e: Element?, local: String): String? = e?.let { child(it, local)?.textContent?.trim() }
}
