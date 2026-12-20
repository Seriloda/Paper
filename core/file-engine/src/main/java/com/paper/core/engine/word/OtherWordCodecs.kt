package com.paper.core.engine.word

import com.paper.core.common.tr
import android.util.Xml
import org.apache.poi.hwpf.HWPFDocument
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.zip.ZipFile

/** Plain text: one paragraph per line; encoding detected (UTF-8 with BOM, UTF-16, else GBK fallback). */
/**
 * How a text file is encoded: charset, byte-order mark, line endings (and the delimiter for CSV).
 * Detected on open and reused on save, so editing a GBK, CRLF or semicolon-separated file keeps it that way.
 */
data class TextDialect(val charset: String = "UTF-8", val bom: Boolean = false, val crlf: Boolean = false, val delimiter: Char = ',') {
    fun encode(text: String): ByteArray {
        val lf = text.replace("\r\n", "\n")
        val t = if (crlf) lf.replace("\n", "\r\n") else lf
        val cs = Charset.forName(charset)
        // A character the original encoding cannot hold (e.g. emoji in a GBK file): fall back to UTF-8 with BOM rather than lose it.
        if (!cs.newEncoder().canEncode(t)) return copy(charset = "UTF-8", bom = true).encode(text)
        val mark = if (!bom) ByteArray(0) else when (charset) {
            "UTF-8" -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
            "UTF-16LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            "UTF-16BE" -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            else -> ByteArray(0)
        }
        return mark + t.toByteArray(cs)
    }

    companion object {
        /** New CSV files: UTF-8 with BOM and CRLF, which Excel opens with Chinese intact. */
        val CSV_DEFAULT = TextDialect(bom = true, crlf = true)

        fun detect(bytes: ByteArray, text: String = TxtCodec.decode(bytes)): TextDialect {
            val (cs, bom) = when {
                bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> "UTF-8" to true
                bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> "UTF-16LE" to true
                bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> "UTF-16BE" to true
                TxtCodec.isUtf8(bytes) -> "UTF-8" to false
                else -> "GBK" to false
            }
            val crlf = text.contains("\r\n")
            val firstLine = text.lineSequence().firstOrNull().orEmpty()
            val delim = listOf(',', '\t', ';', '|').maxByOrNull { d -> firstLine.count { it == d } }?.takeIf { d -> firstLine.contains(d) } ?: ','
            return TextDialect(cs, bom, crlf, delim)
        }
    }
}

object TxtCodec {
    fun read(file: File): WordDocument {
        val bytes = file.readBytes()
        val text = decode(bytes)
        val paras = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { Block.Paragraph(listOf(TextRun(it, RunStyle(sizePt = 11f))), ParaStyle(baseSizePt = 11f)) }
        return WordDocument(paras.ifEmpty { listOf(Block.Paragraph(listOf(TextRun("")))) }, textDialect = TextDialect.detect(bytes, text))
    }

    fun isUtf8(bytes: ByteArray) = isValidUtf8(bytes)

    fun decode(bytes: ByteArray): String = when {
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        isValidUtf8(bytes) -> String(bytes, Charsets.UTF_8)
        else -> String(bytes, Charset.forName("GBK"))
    }

    private fun isValidUtf8(b: ByteArray): Boolean {
        var i = 0
        while (i < b.size) {
            val c = b[i].toInt() and 0xFF
            val n = when { c < 0x80 -> 0; c shr 5 == 0x6 -> 1; c shr 4 == 0xE -> 2; c shr 3 == 0x1E -> 3; else -> return false }
            if (i + n >= b.size && n > 0) return i + n < b.size + 1 && false
            for (k in 1..n) if ((b[i + k].toInt() and 0xC0) != 0x80) return false
            i += n + 1
        }
        return true
    }

    fun write(model: WordDocument, out: OutputStream) {
        out.write((model.textDialect ?: TextDialect()).encode(model.plainText.replace('\u2028', '\n')))
    }
}

/** Minimal but real RTF reader/writer: text, bold/italic/underline/strike, size, colour, font, alignment, Unicode/GBK. */
object RtfCodec {
    private class St(var bold: Boolean = false, var italic: Boolean = false, var underline: Boolean = false, var strike: Boolean = false,
                     var size: Float = 12f, var color: Int? = null, var font: Int = -1, var skip: Boolean = false, var uc: Int = 1) {
        fun copy() = St(bold, italic, underline, strike, size, color, font, skip, uc)
    }

    fun read(file: File): WordDocument {
        val src = String(file.readBytes(), Charsets.ISO_8859_1)
        val fonts = HashMap<Int, String>()
        val colors = ArrayList<Int?>()
        var charset: Charset = Charset.forName("GBK")
        val paras = ArrayList<Block.Paragraph>()
        var runs = ArrayList<TextRun>()
        var align = Align.LEFT
        var st = St()
        val stack = ArrayDeque<St>()
        val pendingBytes = ByteArrayOutputStream()
        val text = StringBuilder()
        var dest: String? = null
        var destDepth = -1
        var fontNum = -1
        var colR = 0; var colG = 0; var colB = 0; var colSet = false

        fun flushBytes() { if (pendingBytes.size() > 0) { text.append(String(pendingBytes.toByteArray(), charset)); pendingBytes.reset() } }
        fun flushRun() {
            flushBytes()
            if (text.isEmpty()) return
            val rs = RunStyle(st.bold, st.italic, st.underline, st.strike, fonts[st.font], st.size, st.color)
            val last = runs.lastOrNull()
            if (last != null && last.style == rs) runs[runs.lastIndex] = last.copy(text = last.text + text) else runs += TextRun(text.toString(), rs)
            text.setLength(0)
        }
        fun endPara() {
            flushRun()
            paras += Block.Paragraph(runs.ifEmpty { listOf(TextRun("")) }, ParaStyle(align = align, baseSizePt = 12f))
            runs = ArrayList()
        }

        var i = 0
        var skipChars = 0
        while (i < src.length) {
            val ch = src[i]
            when {
                ch == '{' -> { flushRun(); stack.addLast(st.copy()); i++ }
                ch == '}' -> {
                    flushRun()
                    if (dest == "fonttbl" && fontNum >= 0) { /* names set while reading */ }
                    if (dest != null && stack.size == destDepth) { dest = null; destDepth = -1 }
                    st = stack.removeLastOrNull() ?: St(); i++
                }
                ch == '\\' -> {
                    i++
                    if (i >= src.length) break
                    val c = src[i]
                    if (c == '\'' && i + 2 < src.length) {
                        val hex = src.substring(i + 1, i + 3).toIntOrNull(16)
                        i += 3
                        if (skipChars > 0) { skipChars--; continue }
                        if (!st.skip && dest == null && hex != null) { if (text.isNotEmpty() && pendingBytes.size() == 0) {}; pendingBytes.write(hex) }
                        else if (dest == "fonttbl" && hex != null) pendingBytes.write(hex)
                        continue
                    }
                    if (!c.isLetter()) {
                        when (c) {
                            '\\', '{', '}' -> if (!st.skip && dest == null) { flushBytes(); text.append(c) }
                            '~' -> if (!st.skip && dest == null) text.append('\u00A0')
                            '*' -> st.skip = true
                            '\n', '\r' -> if (!st.skip && dest == null) endPara()
                        }
                        i++; continue
                    }
                    val wStart = i
                    while (i < src.length && src[i].isLetter()) i++
                    val word = src.substring(wStart, i)
                    var num: Int? = null
                    if (i < src.length && (src[i] == '-' || src[i].isDigit())) {
                        val nStart = i; i++
                        while (i < src.length && src[i].isDigit()) i++
                        num = src.substring(nStart, i).toIntOrNull()
                    }
                    if (i < src.length && src[i] == ' ') i++
                    when (word) {
                        "fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer", "footnote", "object", "themedata", "colorschememapping", "datastore", "latentstyles", "listtable", "listoverridetable", "rsidtbl", "generator", "xmlnstbl", "mmathPr" -> {
                            flushRun(); dest = word; destDepth = stack.size
                            if (word == "colortbl") colors.clear()
                        }
                        "ansicpg" -> runCatching { charset = Charset.forName("cp$num") }
                        "f" -> if (dest == "fonttbl") fontNum = num ?: -1 else { flushRun(); st.font = num ?: -1 }
                        "red" -> { colR = num ?: 0; colSet = true }
                        "green" -> { colG = num ?: 0; colSet = true }
                        "blue" -> { colB = num ?: 0; colSet = true }
                        "b" -> { flushRun(); st.bold = num != 0 }
                        "i" -> { flushRun(); st.italic = num != 0 }
                        "ul" -> { flushRun(); st.underline = num != 0 }
                        "ulnone" -> { flushRun(); st.underline = false }
                        "strike" -> { flushRun(); st.strike = num != 0 }
                        "fs" -> { flushRun(); st.size = (num ?: 24) / 2f }
                        "cf" -> { flushRun(); st.color = colors.getOrNull(num ?: 0) }
                        "plain" -> { flushRun(); st.bold = false; st.italic = false; st.underline = false; st.strike = false; st.size = 12f; st.color = null }
                        "par" -> if (dest == null && !st.skip) endPara()
                        "pard" -> align = Align.LEFT
                        "qc" -> align = Align.CENTER
                        "qr" -> align = Align.RIGHT
                        "qj" -> align = Align.JUSTIFY
                        "ql" -> align = Align.LEFT
                        "line" -> if (dest == null && !st.skip) { flushBytes(); text.append('\u2028') }
                        "tab" -> if (dest == null && !st.skip) { flushBytes(); text.append('\t') }
                        "uc" -> st.uc = num ?: 1
                        "u" -> {
                            if (dest == null && !st.skip && num != null) { flushBytes(); text.append((if (num < 0) num + 65536 else num).toChar()) }
                            skipChars = st.uc
                        }
                        "emdash" -> if (dest == null) text.append('—')
                        "endash" -> if (dest == null) text.append('–')
                        "bullet" -> if (dest == null) text.append('•')
                        "lquote" -> if (dest == null) text.append('‘')
                        "rquote" -> if (dest == null) text.append('’')
                        "ldblquote" -> if (dest == null) text.append('“')
                        "rdblquote" -> if (dest == null) text.append('”')
                    }
                }
                ch == ';' && dest == "colortbl" -> { colors += if (colSet) (0xFF shl 24) or (colR shl 16) or (colG shl 8) or colB else null; colSet = false; colR = 0; colG = 0; colB = 0; i++ }
                ch == ';' && dest == "fonttbl" -> {
                    val name = (String(pendingBytes.toByteArray(), charset) + text).trim(); pendingBytes.reset(); text.setLength(0)
                    if (fontNum >= 0 && name.isNotEmpty()) fonts[fontNum] = name
                    i++
                }
                ch == '\r' || ch == '\n' -> i++
                else -> {
                    if (skipChars > 0) { skipChars--; i++; continue }
                    if (dest == "fonttbl") { text.append(ch) }
                    else if (!st.skip && dest == null) { flushBytes(); text.append(ch) }
                    i++
                }
            }
        }
        flushRun()
        if (runs.isNotEmpty()) endPara()
        return WordDocument(paras.ifEmpty { listOf(Block.Paragraph(listOf(TextRun("")))) }, defaultSizePt = 12f)
    }

    fun write(model: WordDocument, out: OutputStream) {
        val fonts = LinkedHashSet<String>().apply { add("Calibri") }
        val colors = LinkedHashSet<Int>()
        model.blocks.filterIsInstance<Block.Paragraph>().forEach { p -> p.runs.forEach { r -> r.style.font?.let(fonts::add); r.style.color?.let(colors::add) } }
        val fl = fonts.toList(); val cl = colors.toList()
        val sb = StringBuilder("{\\rtf1\\ansi\\ansicpg936\\deff0{\\fonttbl")
        fl.forEachIndexed { i, f -> sb.append("{\\f$i ").append(escape(f)).append(";}") }
        sb.append("}{\\colortbl ;")
        cl.forEach { c -> sb.append("\\red${(c shr 16) and 0xFF}\\green${(c shr 8) and 0xFF}\\blue${c and 0xFF};") }
        sb.append("}\n")
        for (b in model.blocks) {
            val paraText: List<TextRun> = when (b) {
                is Block.Paragraph -> b.runs
                is Block.Table -> b.rows.map { TextRun(it.joinToString("\t")) }.flatMap { listOf(it, TextRun("\u2028")) }
                is Block.Locked -> listOf(TextRun(b.preview))
                else -> emptyList()
            }
            val align = (b as? Block.Paragraph)?.style?.align ?: Align.LEFT
            sb.append("\\pard").append(when (align) { Align.CENTER -> "\\qc"; Align.RIGHT -> "\\qr"; Align.JUSTIFY -> "\\qj"; else -> "\\ql" }).append(' ')
            for (r in paraText) {
                val s = r.style
                sb.append("{\\plain")
                if (s.bold) sb.append("\\b"); if (s.italic) sb.append("\\i"); if (s.underline) sb.append("\\ul"); if (s.strike) sb.append("\\strike")
                sb.append("\\f").append(fl.indexOf(s.font ?: "Calibri").coerceAtLeast(0))
                sb.append("\\fs").append(((s.sizePt ?: 11f) * 2).toInt())
                s.color?.let { sb.append("\\cf").append(cl.indexOf(it) + 1) }
                sb.append(' ').append(escape(r.text)).append('}')
            }
            sb.append("\\par\n")
        }
        sb.append('}')
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    private fun escape(s: String): String {
        val sb = StringBuilder()
        for (c in s) when {
            c == '\\' || c == '{' || c == '}' -> sb.append('\\').append(c)
            c == '\t' -> sb.append("\\tab ")
            c == '\u2028' -> sb.append("\\line ")
            c.code < 128 -> sb.append(c)
            else -> sb.append("\\u").append(c.code.toShort()).append('?')
        }
        return sb.toString()
    }
}

/** ODT import (text, headings, lists, basic character styles, tables, images). Saved as DOCX. */
object OdtCodec {
    private data class TS(val bold: Boolean? = null, val italic: Boolean? = null, val underline: Boolean? = null, val strike: Boolean? = null, val size: Float? = null, val color: Int? = null, val font: String? = null, val align: Align? = null)

    fun read(file: File): WordDocument {
        ZipFile(file).use { zip ->
            val styles = HashMap<String, TS>()
            zip.getEntry("styles.xml")?.let { e -> zip.getInputStream(e).use { parseStyles(it, styles) } }
            val content = zip.getEntry("content.xml") ?: error(tr("不是有效的 ODT 文件"))
            val blocks = ArrayList<Block>()
            zip.getInputStream(content).use { input ->
                parseStyles(zip.getInputStream(content), styles)
                val p = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true); setInput(input, "UTF-8") }
                var runs = ArrayList<TextRun>()
                var paraStyle: TS? = null
                var heading = 0
                val spanStack = ArrayDeque<TS?>()
                var listDepth = 0
                var inPara = false
                var table: ArrayList<ArrayList<String>>? = null
                var cellText: StringBuilder? = null
                fun cur(): RunStyle {
                    var b = paraStyle?.bold ?: (heading > 0); var it = paraStyle?.italic ?: false; var u = paraStyle?.underline ?: false; var s = paraStyle?.strike ?: false
                    var size = paraStyle?.size ?: if (heading > 0) listOf(20f, 16f, 14f).getOrElse(heading - 1) { 13f } else 11f
                    var color = paraStyle?.color; var font = paraStyle?.font
                    for (t in spanStack) if (t != null) { t.bold?.let { b = it }; t.italic?.let { x -> it = x }; t.underline?.let { u = it }; t.strike?.let { s = it }; t.size?.let { size = it }; t.color?.let { color = it }; t.font?.let { font = it } }
                    return RunStyle(b, it, u, s, font, size, color)
                }
                fun addText(t: String) {
                    if (cellText != null) { cellText!!.append(t); return }
                    if (!inPara) return
                    val st = cur(); val last = runs.lastOrNull()
                    if (last != null && last.style == st) runs[runs.lastIndex] = last.copy(text = last.text + t) else runs += TextRun(t, st)
                }
                while (p.next() != XmlPullParser.END_DOCUMENT) {
                    when (p.eventType) {
                        XmlPullParser.START_TAG -> when (p.name) {
                            "p", "h" -> if (table == null) {
                                inPara = true; runs = ArrayList()
                                paraStyle = styles[p.getAttributeValue(TEXT_NS, "style-name") ?: ""]
                                heading = if (p.name == "h") (p.getAttributeValue(TEXT_NS, "outline-level")?.toIntOrNull() ?: 1) else 0
                            }
                            "span" -> spanStack.addLast(styles[p.getAttributeValue(TEXT_NS, "style-name") ?: ""])
                            "s" -> addText(" ".repeat(p.getAttributeValue(TEXT_NS, "c")?.toIntOrNull() ?: 1))
                            "tab" -> addText("\t")
                            "line-break" -> addText(if (cellText != null) "\n" else "\u2028")
                            "list" -> listDepth++
                            "table" -> if (p.namespace == TABLE_NS) table = ArrayList()
                            "table-row" -> table?.add(ArrayList())
                            "table-cell" -> if (table != null) cellText = StringBuilder()
                            "image" -> {
                                val href = p.getAttributeValue("http://www.w3.org/1999/xlink", "href")
                                val bytes = href?.let { h -> zip.getEntry(h)?.let { zip.getInputStream(it).use { s -> s.readBytes() } } }
                                if (bytes != null && table == null) {
                                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                                    if (o.outWidth > 0) {
                                        val w = minOf(400f, o.outWidth * 0.75f); val h = w * o.outHeight / o.outWidth
                                        blocks += Block.Image(bytes, o.outMimeType ?: "image/png", w, h)
                                    }
                                }
                            }
                        }
                        XmlPullParser.TEXT -> addText(p.text)
                        XmlPullParser.END_TAG -> when (p.name) {
                            "p", "h" -> if (table == null && inPara) {
                                inPara = false
                                val ps = ParaStyle(align = paraStyle?.align ?: Align.LEFT, heading = heading, list = if (listDepth > 0) ListType.BULLET else ListType.NONE,
                                    listLevel = (listDepth - 1).coerceAtLeast(0), baseSizePt = 11f)
                                blocks += Block.Paragraph(runs.ifEmpty { listOf(TextRun("")) }, ps)
                            } else if (cellText != null && p.name == "p") cellText!!.append('\n')
                            "span" -> spanStack.removeLastOrNull()
                            "list" -> listDepth--
                            "table-cell" -> if (table != null && cellText != null) { table!!.lastOrNull()?.add(cellText.toString().trimEnd('\n')); cellText = null }
                            "table" -> if (p.namespace == TABLE_NS && table != null) { blocks += Block.Table(table!!.map { it.toList() }); table = null }
                        }
                    }
                }
            }
            return WordDocument(blocks.ifEmpty { listOf(Block.Paragraph(listOf(TextRun("")))) }, notes = listOf(tr("ODT 文件已导入，保存时将另存为 DOCX")))
        }
    }

    private const val TEXT_NS = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"
    private const val TABLE_NS = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"
    private const val STYLE_NS = "urn:oasis:names:tc:opendocument:xmlns:style:1.0"
    private const val FO_NS = "urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"

    private fun parseStyles(input: java.io.InputStream, out: MutableMap<String, TS>) {
        input.use {
            val p = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true); setInput(it, "UTF-8") }
            var name: String? = null
            var ts = TS()
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.eventType == XmlPullParser.START_TAG) {
                    when (p.name) {
                        "style" -> { name = p.getAttributeValue(STYLE_NS, "name"); ts = TS() }
                        "text-properties" -> if (name != null) {
                            ts = ts.copy(
                                bold = p.getAttributeValue(FO_NS, "font-weight")?.let { it == "bold" || (it.toIntOrNull() ?: 400) >= 600 },
                                italic = p.getAttributeValue(FO_NS, "font-style")?.let { it == "italic" || it == "oblique" },
                                underline = p.getAttributeValue(STYLE_NS, "text-underline-style")?.let { it != "none" },
                                strike = p.getAttributeValue(STYLE_NS, "text-line-through-style")?.let { it != "none" },
                                size = p.getAttributeValue(FO_NS, "font-size")?.removeSuffix("pt")?.toFloatOrNull(),
                                color = p.getAttributeValue(FO_NS, "color")?.let { DocxCodec.parseHex(it) },
                                font = p.getAttributeValue(STYLE_NS, "font-name"),
                            )
                        }
                        "paragraph-properties" -> if (name != null) ts = ts.copy(align = when (p.getAttributeValue(FO_NS, "text-align")) {
                            "center" -> Align.CENTER; "end", "right" -> Align.RIGHT; "justify" -> Align.JUSTIFY; else -> null
                        })
                    }
                } else if (p.eventType == XmlPullParser.END_TAG && p.name == "style") { name?.let { out[it] = ts }; name = null }
            }
        }
    }
}

/** Word 97-2003 (.doc) import via POI HWPF: paragraphs, character formatting, tables. */
object DocCodec {
    fun read(file: File): WordDocument {
        FileInputStream(file).use { input ->
            val doc = HWPFDocument(input)
            val range = doc.range
            val blocks = ArrayList<Block>()
            var i = 0
            val n = range.numParagraphs()
            while (i < n) {
                val p = range.getParagraph(i)
                if (p.isInTable) {
                    val t = runCatching { range.getTable(p) }.getOrNull()
                    if (t != null) {
                        val rows = (0 until t.numRows()).map { r -> val row = t.getRow(r); (0 until row.numCells()).map { c -> row.getCell(c).text().trim('\u0007', '\r', ' ') } }
                        blocks += Block.Table(rows)
                        var count = 0
                        for (r in 0 until t.numRows()) for (c in 0 until t.getRow(r).numCells()) count += t.getRow(r).getCell(c).numParagraphs()
                        i += maxOf(1, count + t.numRows())
                        continue
                    }
                }
                val runs = ArrayList<TextRun>()
                for (j in 0 until p.numCharacterRuns()) {
                    val cr = p.getCharacterRun(j)
                    val t = cr.text().replace("\r", "").replace("\u0007", "").replace('\u000B', '\u2028').replace("\u0001", "").replace("\u0008", "")
                    if (t.isEmpty()) continue
                    val color = runCatching { cr.ico24.takeIf { it != -1 }?.let { bgr -> 0xFF000000.toInt() or ((bgr and 0xFF) shl 16) or (bgr and 0xFF00) or ((bgr shr 16) and 0xFF) } }.getOrNull()
                    runs += TextRun(t, RunStyle(cr.isBold, cr.isItalic, cr.underlineCode != 0, cr.isStrikeThrough, cr.fontName, cr.fontSize / 2f, color))
                }
                val align = when (p.justification.toInt()) { 1 -> Align.CENTER; 2 -> Align.RIGHT; 3 -> Align.JUSTIFY; else -> Align.LEFT }
                blocks += Block.Paragraph(runs.ifEmpty { listOf(TextRun("")) }, ParaStyle(align = align, baseSizePt = 10.5f))
                i++
            }
            return WordDocument(blocks, notes = listOf(tr("Word 97-2003 (.doc) 文件已导入（图片与复杂对象无法从旧格式读取），保存时将另存为 DOCX")))
        }
    }
}
