package com.paper.core.engine.slides

import com.paper.core.common.tr
import com.paper.core.common.DocFormat
import org.apache.poi.hslf.usermodel.HSLFSlideShow
import org.apache.poi.hslf.usermodel.HSLFTextParagraph
import org.apache.poi.sl.usermodel.PictureData
import org.apache.poi.xslf.usermodel.SlideLayout
import org.apache.poi.xslf.usermodel.XMLSlideShow
import org.apache.poi.xslf.usermodel.XSLFPictureData
import org.apache.poi.xslf.usermodel.XSLFRelation
import org.apache.poi.xslf.usermodel.XSLFSheet
import org.apache.poi.xslf.usermodel.XSLFSlide
import org.apache.poi.xslf.usermodel.XSLFSlideLayout
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream

internal const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
internal const val NS_P = "http://schemas.openxmlformats.org/presentationml/2006/main"
internal const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

internal fun Node.kids(): List<Element> { val o = ArrayList<Element>(); var k = firstChild; while (k != null) { if (k is Element) o += k; k = k.nextSibling }; return o }
internal fun Node.kid(local: String): Element? { var k = firstChild; while (k != null) { if (k is Element && k.localName == local) return k; k = k.nextSibling }; return null }
internal fun Node.path(vararg locals: String): Element? { var n: Node? = this; for (l in locals) n = n?.kid(l); return n as? Element }
internal fun Element.attr(name: String): String? = getAttribute(name).takeIf { it.isNotEmpty() }
internal fun Node.attr(name: String): String? = (this as? Element)?.attr(name)
internal fun Element.rAttr(name: String): String? = getAttributeNS(NS_R, name).takeIf { it.isNotEmpty() } ?: getAttribute("r:$name").takeIf { it.isNotEmpty() }

/**
 * An editable presentation. POI manages the OPC package (parts, relationships, pictures, slide
 * order); slide content is read and patched at the DrawingML XML level so nothing depends on
 * java.awt. Untouched shapes keep their original XML.
 */
class PptxDoc private constructor(val ppt: XMLSlideShow, val sourceFormat: DocFormat, val notes: List<String>) {

    val slideWidth: Long get() = ppt.ctPresentation.sldSz.cx.toLong()
    val slideHeight: Long get() = ppt.ctPresentation.sldSz.cy.toLong()
    val slideCount: Int get() = ppt.slides.size
    val theme = ThemeColors(ppt)

    fun slide(i: Int): XSLFSlide = ppt.slides[i]

    // ---------------- reading ----------------

    fun read(i: Int): SlideData {
        val s = slide(i)
        val reader = ShapeReader(this, s)
        val tree = s.root().path("cSld", "spTree")
        val elements = tree?.let { reader.readTree(it) } ?: emptyList()
        return SlideData(i, background(s), elements, s.slideLayout?.name ?: "", s.root().attr("show") == "0")
    }

    /** Slide [i]'s animations and transition, as the slideshow plays them. */
    fun timeline(i: Int): SlideTimeline = runCatching { SlideTimeline.read(slide(i).root()) }
        .onFailure { android.util.Log.w("PaperSlides", "timeline $i", it) }
        .getOrDefault(SlideTimeline.Empty)

    fun background(s: XSLFSlide): Background {
        fun bgOf(sheet: XSLFSheet?): Background? {
            val bg = sheet?.root()?.path("cSld", "bg") ?: return null
            val pr = bg.kid("bgPr")
            if (pr != null) {
                pr.kid("solidFill")?.let { f -> theme.color(f, sheet)?.let { return Background(it, null, sheet === s) } }
                pr.kid("gradFill")?.let { g -> g.path("gsLst")?.kids()?.firstOrNull()?.let { gs -> theme.color(gs, sheet)?.let { return Background(it, null, sheet === s) } } }
                pr.kid("blipFill")?.kid("blip")?.rAttr("embed")?.let { return Background(null, it, sheet === s) }
            }
            bg.kid("bgRef")?.let { ref -> theme.color(ref, sheet)?.let { return Background(it, null, sheet === s) } }
            return null
        }
        return bgOf(s) ?: bgOf(s.slideLayout) ?: bgOf(s.slideMaster) ?: Background(0xFFFFFFFF.toInt(), null, false)
    }

    /** Picture bytes for an r:embed id on [sheet] (slide/layout/master). */
    fun pictureBytes(sheet: XSLFSheet, embedId: String): ByteArray? = runCatching {
        (sheet.getRelationById(embedId) as? XSLFPictureData)?.data
    }.getOrNull()

    fun pictureBytes(slideIndex: Int, embedId: String) = pictureBytes(slide(slideIndex), embedId)

    // ---------------- editing: slides ----------------

    fun layouts(): List<XSLFSlideLayout> = ppt.slideMasters.firstOrNull()?.slideLayouts?.toList() ?: emptyList()

    fun addSlide(after: Int, layoutType: SlideLayout = SlideLayout.TITLE_AND_CONTENT): Int {
        val master = ppt.slideMasters.first()
        val layout = runCatching { master.getLayout(layoutType) }.getOrNull() ?: master.slideLayouts.firstOrNull { it.type == layoutType } ?: master.slideLayouts.first()
        val s = ppt.createSlide(layout)
        // POI copies the layout's prompt text ("Click to edit Master title style") into the new slide;
        // in PowerPoint those are hints shown only while empty, so start the placeholders empty.
        for (sh in s.shapes) {
            if (sh is org.apache.poi.xslf.usermodel.XSLFTextShape && sh.placeholder != null) runCatching { sh.clearText(); sh.addNewTextParagraph() }
        }
        val target = (after + 1).coerceIn(0, ppt.slides.size - 1)
        ppt.setSlideOrder(s, target)
        return target
    }

    fun deleteSlide(i: Int): String? {
        if (ppt.slides.size <= 1) return tr("演示文稿至少需要保留一张幻灯片")
        ppt.removeSlide(i)
        return null
    }

    fun moveSlide(from: Int, to: Int) {
        if (from == to) return
        ppt.setSlideOrder(slide(from), to.coerceIn(0, ppt.slides.size - 1))
    }

    /** Duplicates a slide: same layout, copied shape tree and background, pictures re-linked. */
    fun duplicateSlide(i: Int): Int {
        val src = slide(i)
        val dst = ppt.createSlide(src.slideLayout)
        val idMap = HashMap<String, String>()
        for (rp in src.relationParts) {
            val part = rp.getDocumentPart<org.apache.poi.ooxml.POIXMLDocumentPart>()
            if (part is XSLFPictureData) {
                val nr = dst.addRelation(null, XSLFRelation.IMAGES, part)
                idMap[rp.relationship.id] = nr.relationship.id
            }
        }
        val srcDoc = src.root()
        val dstDoc = dst.root()
        val srcCsld = srcDoc.kid("cSld")!!
        val dstCsld = dstDoc.kid("cSld")!!
        val owner = dstCsld.ownerDocument
        // Replace spTree and bg with deep copies (imported into the destination DOM).
        dstCsld.kids().filter { it.localName == "spTree" || it.localName == "bg" }.forEach { dstCsld.removeChild(it) }
        val firstChild = dstCsld.firstChild
        srcCsld.kid("bg")?.let { dstCsld.insertBefore(owner.importNode(it, true), firstChild) }
        val tree = owner.importNode(srcCsld.kid("spTree")!!, true) as Element
        remapEmbeds(tree, idMap)
        // Charts/OLE can't be duplicated safely (their parts are per-slide) — drop those frames.
        tree.kids().filter { it.localName == "graphicFrame" && (containsLocal(it, "chart") || containsLocal(it, "oleObj")) }.forEach { tree.removeChild(it) }
        dstCsld.appendChild(tree)
        val target = i + 1
        ppt.setSlideOrder(dst, target)
        return target
    }

    private fun remapEmbeds(n: Node, map: Map<String, String>) {
        if (n is Element) {
            for (a in listOf("embed", "link")) {
                val v = n.getAttributeNS(NS_R, a)
                if (v.isNotEmpty()) map[v]?.let { n.setAttributeNS(NS_R, "r:$a", it) }
            }
        }
        n.kids().forEach { remapEmbeds(it, map) }
    }

    // ---------------- editing: shapes ----------------

    private fun tree(i: Int): Element = slide(i).root().path("cSld", "spTree")!!

    private fun findShape(i: Int, id: Int): Element? {
        fun walk(n: Element): Element? {
            for (k in n.kids()) {
                val nv = k.kids().firstOrNull { it.localName.startsWith("nv") }
                val cNvPr = nv?.kid("cNvPr")
                if (cNvPr?.attr("id")?.toIntOrNull() == id) return k
                if (k.localName == "grpSp") walk(k)?.let { return it }
            }
            return null
        }
        return walk(tree(i))
    }

    private fun nextId(i: Int): Int {
        var max = 1
        fun walk(n: Node) { if (n is Element && n.localName == "cNvPr") n.attr("id")?.toIntOrNull()?.let { if (it > max) max = it }; n.kids().forEach { walk(it) } }
        walk(tree(i))
        return max + 1
    }

    fun setBox(i: Int, id: Int, box: Box) {
        val sh = findShape(i, id) ?: return
        val spPr = sh.kid("spPr") ?: sh.kid("grpSpPr") ?: sh.kid("xfrm")?.let { null } ?: run {
            if (sh.localName == "graphicFrame") null else sh.appendChild(sh.ownerDocument.createElementNS(NS_P, "p:spPr")) as Element
        }
        val xfrm = if (sh.localName == "graphicFrame") sh.kid("xfrm") ?: (sh.appendChild(sh.ownerDocument.createElementNS(NS_P, "p:xfrm")) as Element)
        else spPr!!.kid("xfrm") ?: (spPr.insertBefore(spPr.ownerDocument.createElementNS(NS_A, "a:xfrm"), spPr.firstChild) as Element)
        val ns = if (xfrm.namespaceURI == NS_P) NS_A else NS_A
        val off = xfrm.kid("off") ?: (xfrm.appendChild(xfrm.ownerDocument.createElementNS(ns, "a:off")) as Element)
        val ext = xfrm.kid("ext") ?: (xfrm.appendChild(xfrm.ownerDocument.createElementNS(ns, "a:ext")) as Element)
        if (xfrm.firstChild !== off) xfrm.insertBefore(off, xfrm.firstChild)
        val oldW = ext.attr("cx")?.toLongOrNull(); val oldH = ext.attr("cy")?.toLongOrNull()
        off.setAttribute("x", box.x.toString()); off.setAttribute("y", box.y.toString())
        ext.setAttribute("cx", box.w.coerceAtLeast(12700).toString()); ext.setAttribute("cy", box.h.coerceAtLeast(12700).toString())
        // Groups: keep child coordinates consistent when resized.
        if (sh.localName == "grpSp" && (oldW == null || oldH == null)) {
            xfrm.kid("chOff") ?: xfrm.appendChild(xfrm.ownerDocument.createElementNS(NS_A, "a:chOff")).also { (it as Element).setAttribute("x", box.x.toString()); it.setAttribute("y", box.y.toString()) }
            xfrm.kid("chExt") ?: xfrm.appendChild(xfrm.ownerDocument.createElementNS(NS_A, "a:chExt")).also { (it as Element).setAttribute("cx", box.w.toString()); it.setAttribute("cy", box.h.toString()) }
        }
    }

    fun deleteShape(i: Int, id: Int) { findShape(i, id)?.let { it.parentNode.removeChild(it) } }

    fun bringToFront(i: Int, id: Int) { findShape(i, id)?.let { val p = it.parentNode; p.removeChild(it); p.appendChild(it) } }

    /** Replaces the text of a shape: one paragraph per line, keeping each paragraph's original formatting. */
    fun setText(i: Int, id: Int, lines: List<String>) {
        val sh = findShape(i, id) ?: return
        val doc = sh.ownerDocument
        val txBody = sh.kid("txBody") ?: run {
            val t = doc.createElementNS(NS_P, "p:txBody")
            t.appendChild(doc.createElementNS(NS_A, "a:bodyPr")); t.appendChild(doc.createElementNS(NS_A, "a:lstStyle"))
            sh.appendChild(t); t
        }
        val oldParas = txBody.kids().filter { it.localName == "p" }
        oldParas.forEach { txBody.removeChild(it) }
        lines.forEachIndexed { k, line ->
            val template = oldParas.getOrNull(k) ?: oldParas.lastOrNull()
            val p = doc.createElementNS(NS_A, "a:p")
            template?.kid("pPr")?.let { p.appendChild(it.cloneNode(true)) }
            val rPr = template?.kids()?.firstOrNull { it.localName == "r" }?.kid("rPr") ?: template?.kid("endParaRPr")
            if (line.isNotEmpty()) {
                val r = doc.createElementNS(NS_A, "a:r")
                r.appendChild(if (rPr != null) cloneAs(rPr, "a:rPr") else doc.createElementNS(NS_A, "a:rPr").also { (it as Element).setAttribute("lang", "zh-CN") })
                val t = doc.createElementNS(NS_A, "a:t"); t.appendChild(doc.createTextNode(line))
                r.appendChild(t); p.appendChild(r)
            }
            p.appendChild(if (rPr != null) cloneAs(rPr, "a:endParaRPr") else doc.createElementNS(NS_A, "a:endParaRPr").also { (it as Element).setAttribute("lang", "zh-CN") })
            txBody.appendChild(p)
        }
    }

    private fun cloneAs(e: Element, qname: String): Element {
        val doc = e.ownerDocument
        val n = doc.createElementNS(NS_A, qname)
        val attrs = e.attributes
        for (k in 0 until attrs.length) { val a = attrs.item(k); n.setAttributeNS(a.namespaceURI, a.nodeName, a.nodeValue) }
        e.kids().forEach { n.appendChild(it.cloneNode(true)) }
        return n
    }

    data class TextFormat(
        val sizePt: Float? = null, val bold: Boolean? = null, val italic: Boolean? = null, val underline: Boolean? = null,
        val strike: Boolean? = null, val color: Int? = null, val font: String? = null, val align: SAlign? = null, val anchor: VAnchor? = null,
    )

    /** Applies character/paragraph formatting to every run of a shape. */
    fun formatText(i: Int, id: Int, f: TextFormat) {
        val sh = findShape(i, id) ?: return
        val txBody = sh.kid("txBody") ?: return
        val doc = sh.ownerDocument
        f.anchor?.let { a -> (txBody.kid("bodyPr") ?: txBody.insertBefore(doc.createElementNS(NS_A, "a:bodyPr"), txBody.firstChild) as Element).setAttribute("anchor", when (a) { VAnchor.TOP -> "t"; VAnchor.MIDDLE -> "ctr"; VAnchor.BOTTOM -> "b" }) }
        for (p in txBody.kids().filter { it.localName == "p" }) {
            f.align?.let { al ->
                val pPr = p.kid("pPr") ?: (p.insertBefore(doc.createElementNS(NS_A, "a:pPr"), p.firstChild) as Element)
                pPr.setAttribute("algn", when (al) { SAlign.LEFT -> "l"; SAlign.CENTER -> "ctr"; SAlign.RIGHT -> "r"; SAlign.JUSTIFY -> "just" })
            }
            val rprs = p.kids().filter { it.localName == "r" }.map { r -> r.kid("rPr") ?: (r.insertBefore(doc.createElementNS(NS_A, "a:rPr"), r.firstChild) as Element) } +
                listOfNotNull(p.kid("endParaRPr"))
            for (rPr in rprs) {
                f.sizePt?.let { rPr.setAttribute("sz", (it * 100).toInt().toString()) }
                f.bold?.let { rPr.setAttribute("b", if (it) "1" else "0") }
                f.italic?.let { rPr.setAttribute("i", if (it) "1" else "0") }
                f.underline?.let { rPr.setAttribute("u", if (it) "sng" else "none") }
                f.strike?.let { rPr.setAttribute("strike", if (it) "sngStrike" else "noStrike") }
                f.color?.let { c ->
                    rPr.kids().filter { it.localName in setOf("solidFill", "noFill", "gradFill") }.forEach { rPr.removeChild(it) }
                    val fill = doc.createElementNS(NS_A, "a:solidFill")
                    fill.appendChild(srgb(doc, c))
                    // solidFill must come after ln and before effect/latin elements.
                    val before = rPr.kids().firstOrNull { it.localName in setOf("effectLst", "highlight", "latin", "ea", "cs", "sym", "hlinkClick") }
                    rPr.insertBefore(fill, before)
                }
                f.font?.let { name ->
                    for (tag in listOf("latin", "ea")) {
                        val e = rPr.kid(tag) ?: run {
                            val n = doc.createElementNS(NS_A, "a:$tag")
                            val before = rPr.kids().firstOrNull { it.localName in (if (tag == "latin") setOf("ea", "cs", "sym", "hlinkClick") else setOf("cs", "sym", "hlinkClick")) }
                            rPr.insertBefore(n, before) as Element
                        }
                        e.setAttribute("typeface", name)
                    }
                }
            }
        }
    }

    private fun srgb(doc: Document, argb: Int): Element = doc.createElementNS(NS_A, "a:srgbClr").also { it.setAttribute("val", String.format("%06X", argb and 0xFFFFFF)) }

    fun setShapeFill(i: Int, id: Int, argb: Int?) {
        val sh = findShape(i, id) ?: return
        val spPr = sh.kid("spPr") ?: return
        val doc = sh.ownerDocument
        spPr.kids().filter { it.localName in setOf("solidFill", "noFill", "gradFill", "blipFill", "pattFill") }.forEach { spPr.removeChild(it) }
        val fill = if (argb == null) doc.createElementNS(NS_A, "a:noFill") else doc.createElementNS(NS_A, "a:solidFill").also { it.appendChild(srgb(doc, argb)) }
        val before = spPr.kids().firstOrNull { it.localName in setOf("ln", "effectLst", "scene3d", "sp3d") }
        spPr.insertBefore(fill, before)
    }

    fun addTextBox(i: Int, text: String, box: Box, sizePt: Float = 24f, color: Int? = null): Int {
        val id = nextId(i)
        val colorXml = color?.let { "<a:solidFill><a:srgbClr val=\"${String.format("%06X", it and 0xFFFFFF)}\"/></a:solidFill>" } ?: ""
        val paras = text.split('\n').joinToString("") { line ->
            "<a:p><a:r><a:rPr lang=\"zh-CN\" sz=\"${(sizePt * 100).toInt()}\">$colorXml</a:rPr><a:t>${esc(line)}</a:t></a:r></a:p>"
        }
        appendXml(i, """<p:sp xmlns:p="$NS_P" xmlns:a="$NS_A"><p:nvSpPr><p:cNvPr id="$id" name="文本框 $id"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
            <p:spPr><a:xfrm><a:off x="${box.x}" y="${box.y}"/><a:ext cx="${box.w}" cy="${box.h}"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>
            <p:txBody><a:bodyPr wrap="square" rtlCol="0"><a:spAutoFit/></a:bodyPr><a:lstStyle/>$paras</p:txBody></p:sp>""")
        return id
    }

    fun addShape(i: Int, geometry: String, box: Box, fill: Int): Int {
        val id = nextId(i)
        val hex = String.format("%06X", fill and 0xFFFFFF)
        appendXml(i, """<p:sp xmlns:p="$NS_P" xmlns:a="$NS_A"><p:nvSpPr><p:cNvPr id="$id" name="形状 $id"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
            <p:spPr><a:xfrm><a:off x="${box.x}" y="${box.y}"/><a:ext cx="${box.w}" cy="${box.h}"/></a:xfrm><a:prstGeom prst="$geometry"><a:avLst/></a:prstGeom>
            <a:solidFill><a:srgbClr val="$hex"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr>
            <p:txBody><a:bodyPr rtlCol="0" anchor="ctr"/><a:lstStyle/><a:p><a:pPr algn="ctr"/><a:endParaRPr lang="zh-CN" sz="1800"><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill></a:endParaRPr></a:p></p:txBody></p:sp>""")
        return id
    }

    fun addPicture(i: Int, bytes: ByteArray, mime: String, pxW: Int, pxH: Int): Int {
        val type = when {
            mime.contains("png") -> PictureData.PictureType.PNG
            mime.contains("gif") -> PictureData.PictureType.GIF
            mime.contains("bmp") -> PictureData.PictureType.BMP
            else -> PictureData.PictureType.JPEG
        }
        val pd = ppt.addPicture(bytes, type)
        val rel = slide(i).addRelation(null, XSLFRelation.IMAGES, pd)
        val rid = rel.relationship.id
        val id = nextId(i)
        // Fit within 60% of the slide, centred, keeping aspect ratio.
        val maxW = slideWidth * 0.6; val maxH = slideHeight * 0.6
        val ratio = if (pxH > 0) pxW.toDouble() / pxH else 1.0
        var w = maxW; var h = w / ratio
        if (h > maxH) { h = maxH; w = h * ratio }
        val x = ((slideWidth - w) / 2).toLong(); val y = ((slideHeight - h) / 2).toLong()
        appendXml(i, """<p:pic xmlns:p="$NS_P" xmlns:a="$NS_A" xmlns:r="$NS_R"><p:nvPicPr><p:cNvPr id="$id" name="图片 $id"/><p:cNvPicPr><a:picLocks noChangeAspect="1"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>
            <p:blipFill><a:blip r:embed="$rid"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>
            <p:spPr><a:xfrm><a:off x="$x" y="$y"/><a:ext cx="${w.toLong()}" cy="${h.toLong()}"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic>""")
        return id
    }

    private fun appendXml(i: Int, xml: String) {
        val t = tree(i)
        val frag = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(org.xml.sax.InputSource(java.io.StringReader(xml))).documentElement
        t.appendChild(t.ownerDocument.importNode(frag, true))
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun setBackground(i: Int, argb: Int) {
        val csld = slide(i).root().kid("cSld")!!
        val doc = csld.ownerDocument
        csld.kid("bg")?.let { csld.removeChild(it) }
        val bg = doc.createElementNS(NS_P, "p:bg")
        val pr = doc.createElementNS(NS_P, "p:bgPr")
        val fill = doc.createElementNS(NS_A, "a:solidFill"); fill.appendChild(srgb(doc, argb))
        pr.appendChild(fill); pr.appendChild(doc.createElementNS(NS_A, "a:effectLst"))
        bg.appendChild(pr)
        csld.insertBefore(bg, csld.firstChild)
    }

    /** Applies a colour theme: background on every slide, title/body text colours and font. */
    fun applyTheme(t: SlideTheme) {
        for (i in 0 until slideCount) {
            setBackground(i, t.background)
            val data = read(i)
            for (e in data.elements) if (e is SlideElement.Shape && e.isTextBox) {
                val isTitle = e.placeholder == "title" || e.placeholder == "ctrTitle"
                formatText(i, e.id, TextFormat(color = if (isTitle) t.title else t.body, font = t.font))
            }
        }
    }

    // ---------------- persistence ----------------

    fun write(out: OutputStream) = ppt.write(out)

    fun snapshot(): ByteArray = ByteArrayOutputStream().also { ppt.write(it) }.toByteArray()

    fun close() = runCatching { ppt.close() }

    companion object {
        fun load(file: File, format: DocFormat): PptxDoc = when (format) {
            DocFormat.PPTX -> PptxDoc(FileInputStream(file).use { XMLSlideShow(it) }, format, emptyList())
            DocFormat.PPT -> importPpt(file)
            else -> error(tr("不是演示文稿"))
        }

        fun fromBytes(bytes: ByteArray, format: DocFormat) = PptxDoc(XMLSlideShow(ByteArrayInputStream(bytes)), format, emptyList())

        /** New 16:9 presentation with a title slide. */
        fun blank(theme: SlideTheme? = null): PptxDoc {
            val ppt = XMLSlideShow()
            widen(ppt)
            val doc = PptxDoc(ppt, DocFormat.PPTX, emptyList())
            val master = ppt.slideMasters.first()
            ppt.createSlide(master.getLayout(SlideLayout.TITLE))
            if (theme != null) doc.applyTheme(theme)
            return doc
        }

        /** POI's built-in template is 4:3; scale master/layout geometry to 16:9. */
        private fun widen(ppt: XMLSlideShow) {
            val sz = ppt.ctPresentation.sldSz
            val oldW = sz.cx.toDouble()
            sz.cx = 12192000; sz.cy = 6858000
            val fx = 12192000.0 / oldW
            val fy = 6858000.0 / ppt.ctPresentation.sldSz.cy.toDouble().let { if (it == 6858000.0) 6858000.0 else it }
            fun scale(n: Node) {
                if (n is Element) {
                    if (n.localName == "off" && n.namespaceURI == NS_A) n.attr("x")?.toLongOrNull()?.let { n.setAttribute("x", (it * fx).toLong().toString()) }
                    if (n.localName == "ext" && n.namespaceURI == NS_A && n.hasAttribute("cx")) n.attr("cx")?.toLongOrNull()?.let { n.setAttribute("cx", (it * fx).toLong().toString()) }
                }
                n.kids().forEach { scale(it) }
            }
            for (m in ppt.slideMasters) {
                scale(m.root())
                for (l in m.slideLayouts) scale(l.root())
            }
            @Suppress("UNUSED_VARIABLE") val unused = fy
        }

        /** PowerPoint 97-2003: text is imported into a new PPTX (titles + body); layout/images are not. */
        private fun importPpt(file: File): PptxDoc {
            val doc = blank()
            val hslf = FileInputStream(file).use { HSLFSlideShow(it) }
            hslf.use { old ->
                // Remove the default title slide; build one slide per source slide.
                doc.ppt.removeSlide(0)
                for (s in old.slides) {
                    val idx = doc.addSlide(doc.slideCount - 1, SlideLayout.TITLE_AND_CONTENT)
                    val paras: List<List<HSLFTextParagraph>> = s.textParagraphs
                    val title = paras.firstOrNull { p -> p.firstOrNull()?.runType?.let { it == 0 || it == 6 } == true }
                    val bodies = paras.filter { it !== title }
                    val data = doc.read(idx)
                    val phs = data.elements.filterIsInstance<SlideElement.Shape>()
                    val titleShape = phs.firstOrNull { it.placeholder == "title" || it.placeholder == "ctrTitle" }
                    val bodyShape = phs.firstOrNull { it.placeholder == "body" || it.placeholder == null && it !== titleShape }
                    titleShape?.let { doc.setText(idx, it.id, listOf(title?.joinToString("") { p -> HSLFTextParagraph.getText(listOf(p)) }?.trim() ?: "")) }
                    bodyShape?.let { doc.setText(idx, it.id, bodies.flatMap { b -> b.map { p -> HSLFTextParagraph.getText(listOf(p)).trim() } }.filter { it.isNotEmpty() }) }
                }
                if (doc.slideCount == 0) doc.addSlide(-1, SlideLayout.TITLE)
            }
            return PptxDoc(doc.ppt, DocFormat.PPT, listOf(tr("PowerPoint 97-2003 (.ppt) 文件的文字已导入为 PPTX；原版式、图片与动画无法从旧格式转换")))
        }

        internal fun containsLocal(n: Node, local: String): Boolean {
            if (n is Element && n.localName == local) return true
            return n.kids().any { containsLocal(it, local) }
        }
    }
}
