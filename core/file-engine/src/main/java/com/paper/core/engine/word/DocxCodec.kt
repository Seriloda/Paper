package com.paper.core.engine.word

import com.paper.core.common.tr
import com.paper.core.engine.textOf

import org.apache.poi.util.Units
import org.apache.poi.xwpf.usermodel.Document
import org.apache.poi.xwpf.usermodel.LineSpacingRule
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.UnderlinePatterns
import org.apache.poi.xwpf.usermodel.XWPFAbstractNum
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.poi.xwpf.usermodel.XWPFStyle
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.poi.xwpf.usermodel.XWPFTableCell
import org.apache.xmlbeans.XmlCursor
import org.apache.xmlbeans.XmlObject
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBody
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyles
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBrType
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.math.BigInteger

/**
 * DOCX read/write on top of Apache POI's XWPF object model.
 *
 * Fidelity strategy: the original body XML is the source of truth. Blocks the user did not touch
 * are copied back verbatim (images, fields, styles, numbering, section settings, headers and
 * footers are never regenerated). Edited paragraphs keep their original paragraph properties and
 * only their text runs are rebuilt.
 */
object DocxCodec {
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    // ======================= READ =======================

    fun read(file: File): WordDocument = FileInputStream(file).use { XWPFDocument(it) }.use { read(it) }

    fun read(doc: XWPFDocument): WordDocument {
        val ctx = StyleResolver(doc)
        val blocks = ArrayList<Block>()
        val notes = LinkedHashSet<String>()
        forEachBodyChild(doc.document.body) { idx, obj, name ->
            when {
                obj is CTP -> blocks += readParagraph(doc, XWPFParagraph(obj, doc), idx, ctx, notes)
                obj is CTTbl -> blocks += readTable(doc, XWPFTable(obj, doc), idx)
                name in MARKERS -> blocks += Block.Locked("", "marker", sourceIndex = idx)
                else -> {
                    val c = obj.newCursor(); val text = c.textValue; c.dispose()
                    notes += tr("文档包含内容控件或其他特殊元素，已原样保留")
                    blocks += Block.Locked(text.trim(), name, sourceIndex = idx)
                }
            }
        }
        if (blocks.none { it is Block.Paragraph }) blocks += Block.Paragraph(listOf(TextRun("")), ParaStyle(baseSizePt = ctx.defaultSize))
        // Parts the editor does not display: say so (they are written back unchanged).
        val hidden = listOfNotNull(
            tr("页眉").takeIf { runCatching { doc.headerList.any { h -> h.text.isNotBlank() || h.allPictures.isNotEmpty() } }.getOrDefault(false) },
            tr("页脚").takeIf { runCatching { doc.footerList.any { f -> f.text.isNotBlank() || f.allPictures.isNotEmpty() } }.getOrDefault(false) },
            tr("脚注").takeIf { runCatching { doc.footnotes.any { n -> n.paragraphs.any { p -> p.text.isNotBlank() } } }.getOrDefault(false) },
            tr("批注").takeIf { runCatching { doc.comments.isNotEmpty() }.getOrDefault(false) },
        )
        if (hidden.isNotEmpty()) notes += tr("文档中的%s不在编辑区显示，保存时原样保留", hidden.joinToString(tr("、")))
        return WordDocument(blocks, readPage(doc), ctx.defaultSize, ctx.defaultFont, notes.toList())
    }

    private val MARKERS = setOf("bookmarkStart", "bookmarkEnd", "proofErr", "permStart", "permEnd", "commentRangeStart", "commentRangeEnd", "moveFromRangeStart", "moveFromRangeEnd", "moveToRangeStart", "moveToRangeEnd")

    /** Iterates raw body children (excluding sectPr) with a stable index shared by reader and writer. */
    private fun forEachBodyChild(body: CTBody, fn: (Int, XmlObject, String) -> Unit) {
        val c = body.newCursor()
        var idx = 0
        if (c.toFirstChild()) {
            do {
                val name = c.name.localPart
                if (name == "sectPr") continue
                fn(idx, c.getObject(), name)
                idx++
            } while (c.toNextSibling())
        }
        c.dispose()
    }

    private enum class PKind { TEXT, IMAGE, PAGE_BREAK, COMPLEX }

    private data class PAnalysis(val kind: PKind, val why: String = "")

    private fun analyze(ctp: CTP): PAnalysis {
        var drawings = 0
        var hasPageBreak = false
        var textChars = 0
        var complex: String? = null
        fun inspectRun(r: Node) {
            for (k in r.childElements()) when (k.localName) {
                "rPr", "tab", "lastRenderedPageBreak", "softHyphen", "noBreakHyphen", "cr", "delText" -> {}
                "t" -> textChars += k.textOf().length
                "br" -> if (k.attrW("type") == "page") hasPageBreak = true
                "drawing" -> {
                    val xml = "" // not used
                    if (containsLocal(k, "pic")) drawings++ else complex = tr("文本框/图形")
                }
                "AlternateContent" -> { if (containsLocal(k, "pic") && !containsLocal(k, "txbx")) drawings++ else complex = tr("文本框/图形") }
                "fldChar", "instrText" -> complex = tr("域（页码、目录等）")
                "pict", "object" -> complex = tr("嵌入对象")
                "footnoteReference", "endnoteReference" -> complex = tr("脚注/尾注")
                "commentReference", "annotationRef" -> {}
                "sym" -> complex = tr("符号")
                else -> complex = k.localName
            }
        }
        for (child in ctp.domNode.childElements()) {
            when (child.localName) {
                "pPr" -> {}
                in MARKERS -> {}
                "r" -> inspectRun(child)
                "hyperlink" -> child.childElements().forEach { if (it.localName == "r") inspectRun(it) else if (it.localName !in MARKERS) complex = tr("超链接内容") }
                "oMath", "oMathPara" -> complex = tr("公式")
                "fldSimple" -> complex = tr("域（页码、目录等）")
                "ins", "del", "moveFrom", "moveTo" -> complex = tr("修订记录")
                "sdt" -> complex = tr("内容控件")
                else -> complex = child.localName
            }
        }
        return when {
            complex != null -> PAnalysis(PKind.COMPLEX, complex!!)
            drawings == 1 && textChars == 0 -> PAnalysis(PKind.IMAGE)
            drawings > 0 -> PAnalysis(PKind.COMPLEX, tr("图文混排"))
            hasPageBreak && textChars == 0 -> PAnalysis(PKind.PAGE_BREAK)
            else -> PAnalysis(PKind.TEXT)
        }
    }

    private fun readParagraph(doc: XWPFDocument, p: XWPFParagraph, idx: Int, ctx: StyleResolver, notes: MutableSet<String>): Block {
        val a = analyze(p.ctp)
        return when (a.kind) {
            PKind.PAGE_BREAK -> Block.PageBreak(idx, 0)
            PKind.IMAGE -> {
                val pic = p.runs.flatMap { it.embeddedPictures }.firstOrNull()
                val data = pic?.pictureData
                if (pic == null || data == null) Block.Locked(p.text, tr("图片"), sourceIndex = idx)
                else {
                    val w = runCatching { pic.width.toFloat() }.getOrDefault(0f).takeIf { it > 0 } ?: 200f
                    val h = runCatching { pic.depth.toFloat() }.getOrDefault(0f).takeIf { it > 0 } ?: 150f
                    val img = Block.Image(data.data, data.packagePart.contentType, w, h, alignOf(p.alignment), idx)
                    img.copy(sourceSig = img.signature())
                }
            }
            PKind.COMPLEX -> {
                notes += tr("部分段落含%s，以只读方式原样保留", a.why)
                val imgs = runCatching { p.runs.flatMap { it.embeddedPictures }.mapNotNull { it.pictureData?.data } }.getOrDefault(emptyList())
                Block.Locked(p.text, a.why, imgs, idx)
            }
            PKind.TEXT -> {
                val style = readParaStyle(p, ctx)
                val runs = readRuns(doc, p, style)
                val para = Block.Paragraph(runs.ifEmpty { listOf(TextRun("")) }, style, idx)
                para.copy(sourceSig = para.signature())
            }
        }
    }

    private fun readRuns(doc: XWPFDocument, p: XWPFParagraph, ps: ParaStyle): List<TextRun> {
        val out = ArrayList<TextRun>()
        for (r in p.runs) {
            val text = runText(r)
            if (text.isEmpty()) continue
            val link = (r as? XWPFHyperlinkRun)?.let { hr -> runCatching { hr.getHyperlink(doc)?.url }.getOrNull() ?: hr.anchor?.let { "#$it" } }
            val st = RunStyle(
                bold = runCatching { r.isBold }.getOrDefault(false) || (ps.baseBold && !explicitlyFalse(r, "b")),
                italic = runCatching { r.isItalic }.getOrDefault(false),
                underline = runCatching { r.underline != UnderlinePatterns.NONE }.getOrDefault(false),
                strike = runCatching { r.isStrikeThrough || r.isDoubleStrikeThrough }.getOrDefault(false),
                font = runCatching { r.getFontFamily(XWPFRun.FontCharRange.eastAsia) ?: r.fontFamily }.getOrNull() ?: ps.baseFont,
                sizePt = runCatching { r.fontSizeAsDouble?.toFloat() }.getOrNull() ?: ps.baseSizePt,
                color = runCatching { r.color?.takeIf { it != "auto" }?.let { parseHex(it) } }.getOrNull() ?: ps.baseColor,
                highlight = runCatching { if (r.isHighlighted) highlightToArgb(r.textHightlightColor.toString()) else null }.getOrNull(),
                link = link,
            )
            val last = out.lastOrNull()
            if (last != null && last.style == st) out[out.lastIndex] = last.copy(text = last.text + text) else out += TextRun(text, st)
        }
        return out
    }

    private fun explicitlyFalse(r: XWPFRun, prop: String): Boolean {
        val rpr = r.ctr.domNode.childElements().firstOrNull { it.localName == "rPr" } ?: return false
        val e = rpr.childElements().firstOrNull { it.localName == prop } ?: return false
        val v = e.attrW("val")
        return v == "0" || v == "false" || v == "off"
    }

    /** Run text with tabs as \t and soft line breaks as U+2028 (kept inside the paragraph). */
    private fun runText(r: XWPFRun): String {
        val sb = StringBuilder()
        for (k in r.ctr.domNode.childElements()) when (k.localName) {
            "t" -> sb.append(k.textOf())
            "tab" -> sb.append('\t')
            "br", "cr" -> if (k.attrW("type") != "page") sb.append(' ')
            "noBreakHyphen" -> sb.append('‑')
        }
        return sb.toString()
    }

    private fun readParaStyle(p: XWPFParagraph, ctx: StyleResolver): ParaStyle {
        val base = ctx.resolve(p.style)
        val numFmt = runCatching { if (p.numID != null) p.numFmt else null }.getOrNull()
        val list = when {
            numFmt == null -> ListType.NONE
            numFmt == "bullet" || numFmt == "none" -> ListType.BULLET
            else -> ListType.NUMBER
        }
        val outline = runCatching {
            p.ctp.domNode.childElements().firstOrNull { it.localName == "pPr" }?.childElements()?.firstOrNull { it.localName == "outlineLvl" }?.attrW("val")?.toIntOrNull()?.plus(1)
        }.getOrNull()
        val between = runCatching { p.spacingBetween }.getOrDefault(-1.0)
        return ParaStyle(
            align = alignOf(p.alignment),
            list = list,
            listLevel = runCatching { p.numIlvl?.toInt() ?: 0 }.getOrDefault(0),
            lineSpacing = if (between > 0 && runCatching { p.spacingLineRule == LineSpacingRule.AUTO }.getOrDefault(true)) between.toFloat() else 1.0f,
            spaceBeforePt = runCatching { p.spacingBefore }.getOrDefault(-1).let { if (it > 0) it / 20f else 0f },
            spaceAfterPt = runCatching { p.spacingAfter }.getOrDefault(-1).let { if (it > 0) it / 20f else 0f },
            indentLeftPt = runCatching { p.indentationLeft }.getOrDefault(-1).let { if (it > 0) it / 20f else 0f },
            firstLineIndentPt = runCatching { p.indentationFirstLine }.getOrDefault(-1).let { if (it > 0) it / 20f else 0f },
            heading = (base.heading.takeIf { it > 0 } ?: outline ?: 0).coerceIn(0, 9),
            baseSizePt = base.size, baseBold = base.bold, baseColor = base.color, baseFont = base.font,
        )
    }

    private fun readTable(doc: XWPFDocument, t: XWPFTable, idx: Int): Block {
        val tbl = t.ctTbl.domNode
        val trs = collect(tbl, "tr")
        val tcs = trs.map { collect(it, "tc") }
        val rows = tcs.map { r -> r.map { blockText(it) } }
        // Rows or cells inside content controls, nested tables, pictures, fields: shown, kept as they are.
        val wrapped = trs.size != t.rows.size || t.rows.withIndex().any { (i, row) -> row.tableCells.size != tcs[i].size }
        val complexCells = wrapped || t.rows.any { row ->
            row.tableCells.any { c ->
                c.tables.isNotEmpty() || c.paragraphs.any { analyze(it.ctp).kind != PKind.TEXT } ||
                    c.ctTc.domNode.childElements().any { it.localName !in CELL_PLAIN }
            }
        }
        val layout = runCatching { readTableLayout(doc, tbl, trs, tcs) }.getOrNull()
        val header = trs.firstOrNull()?.child("trPr")?.child("tblHeader") != null
        val tb = Block.Table(rows, editable = !complexCells, headerRow = header, sourceIndex = idx, layout = layout)
        return tb.copy(sourceSig = tb.signature())
    }

    private val CELL_PLAIN = setOf("p", "tcPr", "bookmarkStart", "bookmarkEnd", "proofErr", "permStart", "permEnd", "commentRangeStart", "commentRangeEnd")
    private val WRAPPERS = setOf("sdt", "sdtContent", "customXml", "smartTag")

    /** Children named [local], looking through content controls and custom XML wrappers. */
    private fun collect(n: Node, local: String): List<Element> {
        val out = ArrayList<Element>()
        for (e in n.childElements()) when (e.localName) {
            local -> out += e
            in WRAPPERS -> out += collect(e, local)
        }
        return out
    }

    private fun Node.child(local: String): Element? = childElements().firstOrNull { it.localName == local }

    private fun hex(v: String?): Int? =
        v?.takeIf { it.length == 6 && !it.equals("auto", true) }?.toIntOrNull(16)?.let { 0xFF000000.toInt() or it }

    /** Whether a w:tblBorders / w:tcBorders element draws any line; null when there is none. */
    private fun drawsLines(borders: Element?): Boolean? =
        borders?.childElements()?.any { (it.attrW("val") ?: "none") !in setOf("none", "nil") }

    private fun readTableLayout(doc: XWPFDocument, tbl: Node, trs: List<Element>, tcs: List<List<Element>>): Block.TableLayout {
        val tblPr = tbl.child("tblPr")
        var grid = tbl.child("tblGrid")?.childElements()?.filter { it.localName == "gridCol" }
            ?.map { (it.attrW("w")?.toFloatOrNull() ?: 0f) / 20f } ?: emptyList()
        // Borders: the table's own, else its style's (basedOn chain); a table with neither has none.
        var borders = drawsLines(tblPr?.child("tblBorders"))
        var styleId = tblPr?.child("tblStyle")?.attrW("val")
        var guard = 0
        while (borders == null && styleId != null && guard++ < 6) {
            val st = runCatching { doc.styles?.getStyle(styleId)?.ctStyle?.domNode }.getOrNull() ?: break
            borders = drawsLines(st.child("tblPr")?.child("tblBorders"))
            styleId = st.child("basedOn")?.attrW("val")
        }
        val indent = (tblPr?.child("tblInd")?.takeIf { (it.attrW("type") ?: "dxa") == "dxa" }?.attrW("w")?.toFloatOrNull() ?: 0f) / 20f
        val cells = trs.mapIndexed { ri, tr ->
            val before = tr.child("trPr")?.child("gridBefore")?.attrW("val")?.toIntOrNull() ?: 0
            tcs[ri].mapIndexed { ci, tc ->
                val tcPr = tc.child("tcPr")
                val span = (tcPr?.child("gridSpan")?.attrW("val")?.toIntOrNull() ?: 1).coerceAtLeast(1) + if (ci == 0) before else 0
                val vm = tcPr?.child("vMerge")?.let { if (it.attrW("val") == "restart") Block.VMerge.RESTART else Block.VMerge.CONTINUE } ?: Block.VMerge.NONE
                if (borders != true && drawsLines(tcPr?.child("tcBorders")) == true) borders = true
                val p = collect(tc, "p").firstOrNull()
                val jc = p?.child("pPr")?.child("jc")?.attrW("val")
                val rPr = collect(p ?: tc, "r").firstOrNull()?.child("rPr") ?: p?.child("pPr")?.child("rPr")
                val bold = rPr?.child("b")?.let { (it.attrW("val") ?: "true") !in setOf("false", "0", "off") } ?: false
                Block.CellLook(
                    span = span,
                    vMerge = vm,
                    fill = hex(tcPr?.child("shd")?.attrW("fill")),
                    bold = bold,
                    align = when (jc) { "center" -> 1; "right", "end" -> 2; else -> 0 },
                    vAlign = when (tcPr?.child("vAlign")?.attrW("val")) { "center" -> 1; "bottom" -> 2; else -> 0 },
                    color = hex(rPr?.child("color")?.attrW("val")),
                    sizePt = rPr?.child("sz")?.attrW("val")?.toFloatOrNull()?.div(2f),
                )
            }
        }
        val columns = cells.maxOfOrNull { r -> r.sumOf { it.span } } ?: 0
        if (grid.size < columns || grid.sum() <= 0f) {
            // No usable grid: widths from the first row's cells (w:tcW in twips), else left to the view.
            val first = tcs.firstOrNull().orEmpty().map { tc ->
                tc.child("tcPr")?.child("tcW")?.takeIf { (it.attrW("type") ?: "dxa") == "dxa" }?.attrW("w")?.toFloatOrNull()?.div(20f)
            }
            grid = if (first.size == columns && first.all { it != null && it > 0f }) first.map { it!! } else List(columns) { 0f }
        }
        return Block.TableLayout(grid, cells, borders == true, indent)
    }

    /** The text of a cell (or any block container): paragraphs on lines, nested table rows tab-separated. */
    private fun blockText(n: Node): String {
        val parts = ArrayList<String>()
        for (e in n.childElements()) when (e.localName) {
            "p" -> parts += inlineText(e)
            "tbl" -> collect(e, "tr").forEach { tr -> parts += collect(tr, "tc").joinToString("\t") { blockText(it).replace('\n', ' ') } }
            "sdt", "customXml" -> collect(e, "p").let { if (it.isNotEmpty() || e.localName == "sdt") { val t = blockText(e.child("sdtContent") ?: e); if (t.isNotEmpty() || it.isNotEmpty()) parts += t } }
        }
        return parts.joinToString("\n")
    }

    private fun inlineText(p: Node): String {
        val sb = StringBuilder()
        fun walk(n: Node) {
            for (e in n.childElements()) when (e.localName) {
                "t" -> { var k = e.firstChild; while (k != null) { k.nodeValue?.let(sb::append); k = k.nextSibling } }
                "tab", "ptab" -> sb.append('\t')
                "br", "cr" -> sb.append('\n')
                "noBreakHyphen" -> sb.append('\u2011')
                "pPr", "rPr", "del", "moveFrom", "instrText", "delText", "sdtPr", "fldData", "drawing", "pict", "object", "footnoteReference", "endnoteReference" -> {}
                else -> walk(e)
            }
        }
        walk(p)
        return sb.toString()
    }

    private fun cellText(c: XWPFTableCell): String = blockText(c.ctTc.domNode)
    private fun readPage(doc: XWPFDocument): PageSetup {
        val sect = doc.document.body.sectPr?.domNode ?: return PageSetup()
        val pg = sect.childElements().firstOrNull { it.localName == "pgSz" }
        val mar = sect.childElements().firstOrNull { it.localName == "pgMar" }
        fun twip(n: Node?, a: String, def: Float) = n?.attrW(a)?.toFloatOrNull()?.div(20f) ?: def
        val d = PageSetup()
        return PageSetup(
            widthPt = twip(pg, "w", d.widthPt), heightPt = twip(pg, "h", d.heightPt),
            marginTopPt = twip(mar, "top", d.marginTopPt), marginBottomPt = twip(mar, "bottom", d.marginBottomPt),
            marginLeftPt = twip(mar, "left", d.marginLeftPt), marginRightPt = twip(mar, "right", d.marginRightPt),
        )
    }

    // ======================= WRITE =======================

    /**
     * Saves [model] to [out]. If [source] is an existing DOCX, it is re-opened and patched so
     * everything Paper does not model survives; otherwise a fresh document is built.
     */
    fun write(model: WordDocument, source: File?, out: OutputStream) {
        val doc = if (source != null && source.exists() && source.length() > 0) FileInputStream(source).use { XWPFDocument(it) } else newDocument()
        doc.use {
            patch(doc, model)
            doc.write(out)
        }
    }

    private fun newDocument(): XWPFDocument {
        val doc = XWPFDocument()
        val styles = CTStyles.Factory.parse(DEFAULT_STYLES, org.apache.xmlbeans.XmlOptions().setLoadReplaceDocumentElement(null))
        doc.createStyles().setStyles(styles)
        doc.document.body.addNewSectPr()
        return doc
    }

    private fun patch(doc: XWPFDocument, model: WordDocument) {
        val body = doc.document.body
        val ctx = StyleResolver(doc)

        // 1) Snapshot originals into a holder, then clear the body (keeping sectPr).
        val holder = CTBody.Factory.newInstance()
        val hc = holder.newCursor(); hc.toEndToken()
        forEachBodyChild(body) { _, obj, _ -> obj.newCursor().apply { copyXml(hc); dispose() } }
        hc.dispose()
        val originals = ArrayList<XmlObject>()
        forEachBodyChildOf(holder) { originals += it }
        removeChildren(body) { it != "sectPr" }

        // 2) Destination cursor positioned before sectPr (or at the end).
        val dest = body.newCursor()
        val hasSect = body.isSetSectPr
        if (hasSect) { dest.toFirstChild(); while (dest.name.localPart != "sectPr") dest.toNextSibling() } else dest.toEndToken()

        val scratch = CTBody.Factory.newInstance()
        val numbering = NumberingHelper(doc)
        var prevNewList: ListType = ListType.NONE

        for (b in model.blocks) {
            val orig = b.sourceIndex?.let { originals.getOrNull(it) }
            when (b) {
                is Block.Paragraph -> {
                    val unchanged = orig != null && b.sourceSig != null && b.signature() == b.sourceSig
                    if (unchanged) { copyBefore(orig!!, dest); prevNewList = ListType.NONE; continue }
                    val ctp = scratch.addNewP()
                    var origStyle: ParaStyle? = null
                    if (orig is CTP) {
                        ctp.set(orig)
                        origStyle = readParaStyle(XWPFParagraph(orig, doc), ctx)
                        stripRuns(ctp)
                    }
                    val p = XWPFParagraph(ctp, doc)
                    applyParaStyle(doc, p, b.style, origStyle, numbering, prevNewList)
                    prevNewList = if (origStyle?.list == b.style.list) ListType.NONE else b.style.list
                    val effBase = if (b.style.heading != (origStyle?.heading ?: 0) && b.style.heading > 0) ctx.resolve(p.style) else
                        ctx.resolve(p.style)
                    writeRuns(p, b.runs, effBase)
                    copyBefore(ctp, dest)
                }
                is Block.Table -> {
                    val unchanged = orig is CTTbl && b.sourceSig != null && b.signature() == b.sourceSig
                    if (unchanged || (orig is CTTbl && !b.editable)) { copyBefore(orig!!, dest); continue }
                    val tbl = scratch.addNewTbl()
                    if (orig is CTTbl) {
                        tbl.set(orig)
                        updateTable(XWPFTable(tbl, doc), b)
                    } else buildTable(doc, tbl, b)
                    copyBefore(tbl, dest)
                    prevNewList = ListType.NONE
                }
                is Block.Image -> {
                    if (orig != null && b.sourceSig != null && b.signature() == b.sourceSig) { copyBefore(orig, dest); continue }
                    val ctp = scratch.addNewP()
                    if (orig is CTP && b.sourceIndex != null) {
                        ctp.set(orig)
                        resizeDrawing(ctp, b.widthPt, b.heightPt)
                        XWPFParagraph(ctp, doc).alignment = toPoiAlign(b.align)
                    } else {
                        val p = XWPFParagraph(ctp, doc)
                        p.alignment = toPoiAlign(b.align)
                        val type = when {
                            b.mime.contains("png") -> Document.PICTURE_TYPE_PNG
                            b.mime.contains("gif") -> Document.PICTURE_TYPE_GIF
                            b.mime.contains("bmp") -> Document.PICTURE_TYPE_BMP
                            else -> Document.PICTURE_TYPE_JPEG
                        }
                        p.createRun().addPicture(ByteArrayInputStream(b.bytes), type, "image", Units.toEMU(b.widthPt.toDouble()), Units.toEMU(b.heightPt.toDouble()))
                    }
                    copyBefore(ctp, dest)
                    prevNewList = ListType.NONE
                }
                is Block.PageBreak -> {
                    if (orig != null) { copyBefore(orig, dest); continue }
                    val ctp = scratch.addNewP()
                    XWPFParagraph(ctp, doc).createRun().addBreak(org.apache.poi.xwpf.usermodel.BreakType.PAGE)
                    copyBefore(ctp, dest)
                }
                is Block.Locked -> if (orig != null) copyBefore(orig, dest)
            }
        }
        dest.dispose()
        // Page setup is only written when the user changed it: an untouched file keeps its sectPr
        // (or its absence) byte-for-byte.
        if (model.page != readPage(doc)) writePage(doc, model.page)
    }

    private fun forEachBodyChildOf(body: CTBody, fn: (XmlObject) -> Unit) {
        val c = body.newCursor()
        if (c.toFirstChild()) do { fn(c.getObject()) } while (c.toNextSibling())
        c.dispose()
    }

    private fun copyBefore(src: XmlObject, dest: XmlCursor) {
        val c = src.newCursor()
        c.copyXml(dest)
        c.dispose()
    }

    /** Remove text runs and hyperlinks but keep pPr and bookmarks. */
    private fun stripRuns(ctp: CTP) = removeChildren(ctp) { it == "r" || it == "hyperlink" || it == "proofErr" }

    private fun removeChildren(parent: XmlObject, match: (String) -> Boolean) {
        val doomed = ArrayList<XmlObject>()
        val c = parent.newCursor()
        if (c.toFirstChild()) do { if (match(c.name.localPart)) doomed += c.getObject() } while (c.toNextSibling())
        c.dispose()
        doomed.forEach { o -> val x = o.newCursor(); x.removeXml(); x.dispose() }
    }

    private fun applyParaStyle(doc: XWPFDocument, p: XWPFParagraph, s: ParaStyle, orig: ParaStyle?, numbering: NumberingHelper, prevNewList: ListType) {
        val o = orig ?: ParaStyle()
        if (orig == null || s.heading != o.heading) {
            if (s.heading > 0) {
                p.style = numbering.ensureHeadingStyle(s.heading)
            } else if (orig != null && o.heading > 0) {
                p.style = null
                p.ctp.pPr?.let { ppr -> if (ppr.isSetOutlineLvl) ppr.unsetOutlineLvl() }
            }
        }
        if (orig == null || s.align != o.align) p.alignment = toPoiAlign(s.align)
        if (orig == null && s.lineSpacing != 1.0f || orig != null && s.lineSpacing != o.lineSpacing) p.setSpacingBetween(s.lineSpacing.toDouble(), LineSpacingRule.AUTO)
        if (orig == null && s.spaceBeforePt > 0 || orig != null && s.spaceBeforePt != o.spaceBeforePt) p.spacingBefore = (s.spaceBeforePt * 20).toInt()
        if (orig == null && s.spaceAfterPt > 0 || orig != null && s.spaceAfterPt != o.spaceAfterPt) p.spacingAfter = (s.spaceAfterPt * 20).toInt()
        if (orig == null && s.indentLeftPt > 0 || orig != null && s.indentLeftPt != o.indentLeftPt) p.indentationLeft = (s.indentLeftPt * 20).toInt()
        if (orig == null && s.firstLineIndentPt > 0 || orig != null && s.firstLineIndentPt != o.firstLineIndentPt) p.indentationFirstLine = (s.firstLineIndentPt * 20).toInt()
        if (orig == null || s.list != o.list || s.listLevel != o.listLevel) {
            when (s.list) {
                ListType.NONE -> p.ctp.pPr?.let { if (it.isSetNumPr) it.unsetNumPr() }
                else -> {
                    val numId = if (prevNewList == s.list) numbering.current(s.list) else numbering.newList(s.list)
                    p.numID = numId
                    p.setNumILvl(BigInteger.valueOf(s.listLevel.toLong()))
                }
            }
        }
    }

    private fun writeRuns(p: XWPFParagraph, runs: List<TextRun>, base: StyleResolver.Base) {
        for (tr in runs) {
            if (tr.text.isEmpty()) continue
            val s = tr.style
            val r: XWPFRun = if (s.link != null && !s.link.startsWith("#")) p.createHyperlinkRun(s.link) else p.createRun()
            if (s.bold != base.bold) r.isBold = s.bold
            if (s.italic) r.isItalic = true
            if (s.underline) r.underline = UnderlinePatterns.SINGLE
            if (s.strike) r.isStrikeThrough = true
            if (s.font != null && s.font != base.font) {
                r.setFontFamily(s.font, XWPFRun.FontCharRange.ascii)
                r.setFontFamily(s.font, XWPFRun.FontCharRange.hAnsi)
                r.setFontFamily(s.font, XWPFRun.FontCharRange.eastAsia)
            }
            if (s.sizePt != null && kotlin.math.abs(s.sizePt - base.size) > 0.01f) r.setFontSize(s.sizePt.toDouble())
            if (s.color != null && s.color != base.color) r.color = toHex(s.color)
            if (s.highlight != null) runCatching { r.setTextHighlightColor(nearestHighlight(s.highlight)) }
            // Text with tabs / soft breaks
            val parts = tr.text.split(' ')
            parts.forEachIndexed { i, line ->
                val tabs = line.split('\t')
                tabs.forEachIndexed { j, seg ->
                    if (seg.isNotEmpty()) r.setText(seg, r.ctr.sizeOfTArray())
                    if (j < tabs.lastIndex) r.addTab()
                }
                if (i < parts.lastIndex) r.addBreak()
            }
        }
    }

    private fun updateTable(t: XWPFTable, b: Block.Table) {
        val targetRows = b.rows.size
        while (t.numberOfRows > targetRows && t.numberOfRows > 1) t.removeRow(t.numberOfRows - 1)
        while (t.numberOfRows < targetRows) t.createRow()
        val cols = b.cols
        for ((ri, row) in t.rows.withIndex()) {
            // Merged cells give rows different numbers of cells: keep the file's structure.
            if (!b.merged) {
                while (row.tableCells.size > cols && row.tableCells.size > 1) row.removeCell(row.tableCells.size - 1)
                while (row.tableCells.size < cols) row.addNewTableCell()
            }
            for ((ci, cell) in row.tableCells.withIndex()) {
                val want = b.rows.getOrNull(ri)?.getOrNull(ci) ?: ""
                if (cellText(cell) != want) setCellText(cell, want)
            }
        }
    }

    private fun setCellText(cell: XWPFTableCell, text: String) {
        val first = cell.paragraphs.firstOrNull() ?: cell.addParagraph()
        val rpr = first.runs.firstOrNull()?.ctr?.rPr?.copy()
        for (i in cell.paragraphs.size - 1 downTo 1) cell.removeParagraph(i)
        for (i in first.runs.size - 1 downTo 0) first.removeRun(i)
        val lines = text.split('\n')
        val r = first.createRun()
        if (rpr != null) r.ctr.setRPr(rpr as org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr)
        lines.forEachIndexed { k, line ->
            if (line.isNotEmpty()) r.setText(line, r.ctr.sizeOfTArray())
            if (k < lines.lastIndex) r.addBreak()
        }
    }

    private fun buildTable(doc: XWPFDocument, tbl: CTTbl, b: Block.Table) {
        val rows = maxOf(1, b.rows.size); val cols = maxOf(1, b.cols)
        val t = XWPFTable(tbl, doc, rows, cols)
        t.setWidth("100%")
        val color = "BFBFBF"
        t.setTopBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color)
        t.setBottomBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color)
        t.setLeftBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color)
        t.setRightBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color)
        t.setInsideHBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color)
        t.setInsideVBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, color)
        for ((ri, row) in t.rows.withIndex()) for ((ci, cell) in row.tableCells.withIndex()) {
            val text = b.rows.getOrNull(ri)?.getOrNull(ci) ?: ""
            if (text.isNotEmpty()) setCellText(cell, text)
        }
    }

    private fun resizeDrawing(ctp: CTP, wPt: Float, hPt: Float) {
        val cx = Units.toEMU(wPt.toDouble()).toString(); val cy = Units.toEMU(hPt.toDouble()).toString()
        fun walk(n: Node) {
            if (n is Element && (n.localName == "extent" || (n.localName == "ext" && n.hasAttribute("cx")))) {
                n.setAttribute("cx", cx); n.setAttribute("cy", cy)
            }
            var k = n.firstChild
            while (k != null) { walk(k); k = k.nextSibling }
        }
        walk(ctp.domNode)
    }

    private fun writePage(doc: XWPFDocument, page: PageSetup) {
        val body = doc.document.body
        val sect = body.sectPr ?: body.addNewSectPr()
        val pg = sect.pgSz ?: sect.addNewPgSz()
        pg.w = BigInteger.valueOf((page.widthPt * 20).toLong())
        pg.h = BigInteger.valueOf((page.heightPt * 20).toLong())
        if (page.landscape) pg.orient = STPageOrientation.LANDSCAPE else if (pg.isSetOrient) pg.unsetOrient()
        val m = sect.pgMar ?: sect.addNewPgMar()
        m.top = BigInteger.valueOf((page.marginTopPt * 20).toLong())
        m.bottom = BigInteger.valueOf((page.marginBottomPt * 20).toLong())
        m.left = BigInteger.valueOf((page.marginLeftPt * 20).toLong())
        m.right = BigInteger.valueOf((page.marginRightPt * 20).toLong())
        if (m.header == null) m.header = BigInteger.valueOf(851)
        if (m.footer == null) m.footer = BigInteger.valueOf(992)
    }

    // ======================= helpers =======================

    private fun alignOf(a: ParagraphAlignment?): Align = when (a) {
        ParagraphAlignment.CENTER -> Align.CENTER
        ParagraphAlignment.RIGHT, ParagraphAlignment.END -> Align.RIGHT
        ParagraphAlignment.BOTH, ParagraphAlignment.DISTRIBUTE -> Align.JUSTIFY
        else -> Align.LEFT
    }

    private fun toPoiAlign(a: Align) = when (a) {
        Align.LEFT -> ParagraphAlignment.LEFT
        Align.CENTER -> ParagraphAlignment.CENTER
        Align.RIGHT -> ParagraphAlignment.RIGHT
        Align.JUSTIFY -> ParagraphAlignment.BOTH
    }

    fun parseHex(s: String): Int? = runCatching { (0xFF000000.toInt()) or s.trim().removePrefix("#").toInt(16) }.getOrNull()
    fun toHex(argb: Int) = String.format("%06X", argb and 0xFFFFFF)

    private val HIGHLIGHTS = mapOf(
        "yellow" to 0xFFFFFF00.toInt(), "green" to 0xFF00FF00.toInt(), "cyan" to 0xFF00FFFF.toInt(), "magenta" to 0xFFFF00FF.toInt(),
        "blue" to 0xFF0000FF.toInt(), "red" to 0xFFFF0000.toInt(), "lightGray" to 0xFFC0C0C0.toInt(), "darkYellow" to 0xFF808000.toInt(),
    )
    private fun highlightToArgb(name: String): Int? = HIGHLIGHTS[name]
    private fun nearestHighlight(argb: Int): String = HIGHLIGHTS.minByOrNull { (_, c) ->
        val dr = ((c shr 16) and 0xFF) - ((argb shr 16) and 0xFF); val dg = ((c shr 8) and 0xFF) - ((argb shr 8) and 0xFF); val db = (c and 0xFF) - (argb and 0xFF)
        dr * dr + dg * dg + db * db
    }!!.key

    internal fun Node.childElements(): List<Element> {
        val out = ArrayList<Element>()
        var k = firstChild
        while (k != null) { if (k is Element) out += k; k = k.nextSibling }
        return out
    }

    internal fun Node.attrW(name: String): String? = (this as? Element)?.let { e ->
        e.getAttributeNS(W, name).takeIf { it.isNotEmpty() } ?: e.getAttribute("w:$name").takeIf { it.isNotEmpty() }
    }

    private fun containsLocal(n: Node, local: String): Boolean {
        if (n is Element && n.localName == local) return true
        var k = n.firstChild
        while (k != null) { if (containsLocal(k, local)) return true; k = k.nextSibling }
        return false
    }

    /** Resolves effective character defaults of paragraph styles (basedOn chain + docDefaults). */
    internal class StyleResolver(private val doc: XWPFDocument) {
        data class Base(val size: Float, val bold: Boolean, val color: Int?, val font: String?, val heading: Int)

        val defaultSize: Float
        val defaultFont: String?
        private val cache = HashMap<String?, Base>()

        init {
            var size = 10f; var font: String? = null
            runCatching {
                val st = doc.style
                val dd = st.domNode.childElements().firstOrNull { it.localName == "docDefaults" }
                val rpr = dd?.childElements()?.firstOrNull { it.localName == "rPrDefault" }?.childElements()?.firstOrNull { it.localName == "rPr" }
                rpr?.childElements()?.firstOrNull { it.localName == "sz" }?.attrW("val")?.toFloatOrNull()?.let { size = it / 2f }
                rpr?.childElements()?.firstOrNull { it.localName == "rFonts" }?.let { f -> font = f.attrW("eastAsia") ?: f.attrW("ascii") }
            }
            defaultSize = size; defaultFont = font
        }

        fun resolve(styleId: String?): Base = cache.getOrPut(styleId) {
            var size: Float? = null; var bold: Boolean? = null; var color: Int? = null; var font: String? = null; var heading = 0
            var id = styleId
            val styles = doc.styles
            var guard = 0
            if (id == null) id = runCatching { styles?.getStyle("Normal")?.styleId ?: findDefaultParaStyle() }.getOrNull()
            while (id != null && guard++ < 12) {
                val s: XWPFStyle = styles?.getStyle(id) ?: break
                val name = (s.name ?: "").lowercase()
                if (heading == 0) Regex("(heading|标题)\\s*(\\d)").find(name)?.let { heading = it.groupValues[2].toInt() }
                if (heading == 0 && name == "title") heading = 1
                val node = s.ctStyle.domNode
                node.childElements().firstOrNull { it.localName == "pPr" }?.childElements()?.firstOrNull { it.localName == "outlineLvl" }?.attrW("val")?.toIntOrNull()?.let { if (heading == 0 && it < 9) heading = it + 1 }
                val rpr = node.childElements().firstOrNull { it.localName == "rPr" }
                if (rpr != null) {
                    if (size == null) rpr.childElements().firstOrNull { it.localName == "sz" }?.attrW("val")?.toFloatOrNull()?.let { size = it / 2f }
                    if (bold == null) rpr.childElements().firstOrNull { it.localName == "b" }?.let { e -> val v = e.attrW("val"); bold = v == null || v == "1" || v == "true" || v == "on" }
                    if (color == null) rpr.childElements().firstOrNull { it.localName == "color" }?.attrW("val")?.takeIf { it != "auto" }?.let { color = parseHex(it) }
                    if (font == null) rpr.childElements().firstOrNull { it.localName == "rFonts" }?.let { f -> font = f.attrW("eastAsia") ?: f.attrW("ascii") }
                }
                id = node.childElements().firstOrNull { it.localName == "basedOn" }?.attrW("val")
            }
            Base(size ?: defaultSize, bold ?: false, color, font ?: defaultFont, heading)
        }

        private fun findDefaultParaStyle(): String? = runCatching {
            doc.style.domNode.childElements().firstOrNull { it.localName == "style" && it.attrW("type") == "paragraph" && (it.attrW("default") == "1" || it.attrW("default") == "true") }?.attrW("styleId")
        }.getOrNull()
    }

    /** Creates bullet / decimal numbering definitions and heading styles on demand. */
    private class NumberingHelper(private val doc: XWPFDocument) {
        private var bulletAbs: BigInteger? = null
        private var decimalAbs: BigInteger? = null
        private var currentBullet: BigInteger? = null
        private var currentNumber: BigInteger? = null

        fun current(t: ListType): BigInteger = (if (t == ListType.BULLET) currentBullet else currentNumber) ?: newList(t)

        fun newList(t: ListType): BigInteger {
            val numbering = doc.numbering ?: doc.createNumbering()
            val abs = if (t == ListType.BULLET) bulletAbs ?: createAbstract(true).also { bulletAbs = it } else decimalAbs ?: createAbstract(false).also { decimalAbs = it }
            val id = numbering.addNum(abs)
            if (t == ListType.BULLET) currentBullet = id else currentNumber = id
            return id
        }

        private fun createAbstract(bullet: Boolean): BigInteger {
            val numbering = doc.numbering ?: doc.createNumbering()
            val absId = BigInteger.valueOf((System.nanoTime() and 0x3FFFFFFF) + (if (bullet) 1 else 2))
            val xml = buildString {
                append("<w:abstractNum xmlns:w=\"$W\" w:abstractNumId=\"$absId\"><w:multiLevelType w:val=\"hybridMultilevel\"/>")
                for (i in 0..8) {
                    val fmt = if (bullet) "bullet" else listOf("decimal", "lowerLetter", "lowerRoman")[i % 3]
                    val text = if (bullet) listOf("•", "◦", "▪")[i % 3] else "%${i + 1}."
                    append("<w:lvl w:ilvl=\"$i\"><w:start w:val=\"1\"/><w:numFmt w:val=\"$fmt\"/><w:lvlText w:val=\"$text\"/><w:lvlJc w:val=\"left\"/>")
                    append("<w:pPr><w:ind w:left=\"${420 * (i + 1)}\" w:hanging=\"420\"/></w:pPr></w:lvl>")
                }
                append("</w:abstractNum>")
            }
            // Load the element's content (not a document wrapping it), so abstractNumId is set on the object itself.
            val ct = CTAbstractNum.Factory.parse(xml, org.apache.xmlbeans.XmlOptions().setLoadReplaceDocumentElement(null))
            return numbering.addAbstractNum(XWPFAbstractNum(ct, numbering))
        }

        fun ensureHeadingStyle(level: Int): String {
            val styles = doc.styles ?: doc.createStyles()
            // Prefer the document's own heading style (keeps its look and its TOC behaviour).
            val existing = runCatching {
                doc.style.domNode.childElements().filter { it.localName == "style" }.firstOrNull { e ->
                    val name = e.childElements().firstOrNull { it.localName == "name" }?.attrW("val")?.lowercase() ?: ""
                    name == "heading $level" || name == "标题 $level" // i18n:keep
                }?.attrW("styleId")
            }.getOrNull()
            if (existing != null) return existing
            val id = "PaperHeading$level"
            if (styles.getStyle(id) == null) {
                val size = when (level) { 1 -> 40; 2 -> 32; else -> 28 }
                val xml = "<w:style xmlns:w=\"$W\" w:type=\"paragraph\" w:styleId=\"$id\"><w:name w:val=\"heading $level\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
                    "<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/><w:outlineLvl w:val=\"${level - 1}\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"$size\"/></w:rPr></w:style>"
                styles.addStyle(XWPFStyle(CTStyle.Factory.parse(xml, org.apache.xmlbeans.XmlOptions().setLoadReplaceDocumentElement(null)), styles))
            }
            return id
        }
    }

    private val DEFAULT_STYLES = """
        <w:styles xmlns:w="$W">
          <w:docDefaults>
            <w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="等线" w:cs="Times New Roman"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="en-US" w:eastAsia="zh-CN"/></w:rPr></w:rPrDefault>
            <w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="300" w:lineRule="auto"/></w:pPr></w:pPrDefault>
          </w:docDefaults>
          <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style>
          <w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="360" w:after="160"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:sz w:val="40"/></w:rPr></w:style>
          <w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="240" w:after="120"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:sz w:val="32"/></w:rPr></w:style>
          <w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="200" w:after="100"/><w:outlineLvl w:val="2"/></w:pPr><w:rPr><w:b/><w:sz w:val="28"/></w:rPr></w:style>
          <w:style w:type="character" w:styleId="Hyperlink"><w:name w:val="Hyperlink"/><w:rPr><w:color w:val="0563C1"/><w:u w:val="single"/></w:rPr></w:style>
        </w:styles>
    """.trimIndent()

    @Suppress("unused") private val keep = STBrType.PAGE
}
