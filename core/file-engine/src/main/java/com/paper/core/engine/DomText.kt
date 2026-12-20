package com.paper.core.engine

import org.w3c.dom.Node

/**
 * XMLBeans' DOM (used by POI for every OOXML part) does not implement DOM Level 3, so
 * `Node.getTextContent()` / `setTextContent()` throw. These helpers do the same with Level 1/2 calls.
 */
fun Node.textOf(): String {
    if (nodeType == Node.TEXT_NODE || nodeType == Node.CDATA_SECTION_NODE) return nodeValue ?: ""
    val sb = StringBuilder()
    fun walk(n: Node) {
        var k = n.firstChild
        while (k != null) {
            if (k.nodeType == Node.TEXT_NODE || k.nodeType == Node.CDATA_SECTION_NODE) sb.append(k.nodeValue ?: "") else if (k.nodeType == Node.ELEMENT_NODE) walk(k)
            k = k.nextSibling
        }
    }
    walk(this)
    return sb.toString()
}

fun Node.setTextOf(text: String) {
    while (firstChild != null) removeChild(firstChild)
    if (text.isNotEmpty()) appendChild(ownerDocument.createTextNode(text))
}
