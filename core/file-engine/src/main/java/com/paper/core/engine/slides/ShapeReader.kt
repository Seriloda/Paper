package com.paper.core.engine.slides

import com.paper.core.common.tr
import org.apache.poi.xslf.usermodel.XMLSlideShow
import org.apache.poi.xslf.usermodel.XSLFSheet
import org.apache.poi.xslf.usermodel.XSLFSlide
import org.apache.poi.xslf.usermodel.XSLFSlideLayout
import org.apache.poi.xslf.usermodel.XSLFSlideMaster
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import com.paper.core.engine.textOf

/** Root of a slide part. Parsed parts give an Element; parts created in memory give a DocumentFragment holding the children. */
internal fun XSLFSheet.root(): Node = xmlObject.domNode.let { if (it is Document) it.documentElement else it }

/** Resolves DrawingML colours: srgb/scheme/sys/preset + lumMod/lumOff/tint/shade/alpha. */
class ThemeColors(private val ppt: XMLSlideShow) {
    private val schemes = HashMap<XSLFSlideMaster, Map<String, Int>>()

    private fun masterOf(sheet: XSLFSheet?): XSLFSlideMaster? = when (sheet) {
        is XSLFSlide -> sheet.slideMaster
        is XSLFSlideLayout -> sheet.slideMaster
        is XSLFSlideMaster -> sheet
        else -> ppt.slideMasters.firstOrNull()
    }

    private fun scheme(m: XSLFSlideMaster?): Map<String, Int> {
        if (m == null) return DEFAULT
        return schemes.getOrPut(m) {
            val out = HashMap(DEFAULT)
            runCatching {
                val theme = m.theme ?: return@runCatching
                val cs = (theme.xmlObject.domNode.let { if (it is Document) it.documentElement else it }).path("themeElements", "clrScheme")
                cs?.kids()?.forEach { e ->
                    val c = e.kid("srgbClr")?.attr("val")?.let { parse(it) } ?: e.kid("sysClr")?.attr("lastClr")?.let { parse(it) }
                    if (c != null) out[e.localName] = c
                }
            }
            runCatching {
                val map = m.root().kid("clrMap")
                if (map != null) {
                    for (k in listOf("bg1", "tx1", "bg2", "tx2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink")) {
                        map.attr(k)?.let { target -> out[target]?.let { out[k] = it } }
                    }
                }
            }
            out
        }
    }

    /** Colour of a fill-like element (solidFill, gs, bgRef, fontRef …) that contains a colour child. */
    fun color(container: Element, sheet: XSLFSheet?, phClr: Int? = null): Int? {
        val c = container.kids().firstOrNull { it.localName in COLOR_TAGS } ?: return null
        return colorOf(c, sheet, phClr)
    }

    fun colorOf(c: Element, sheet: XSLFSheet?, phClr: Int? = null): Int? {
        var base = when (c.localName) {
            "srgbClr" -> c.attr("val")?.let { parse(it) }
            "sysClr" -> c.attr("lastClr")?.let { parse(it) } ?: if (c.attr("val") == "window") 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            "schemeClr" -> {
                val name = c.attr("val") ?: return null
                if (name == "phClr") phClr else scheme(masterOf(sheet))[name] ?: scheme(masterOf(sheet))[ALIAS[name] ?: name]
            }
            "prstClr" -> PRESET[c.attr("val")]
            "scrgbClr" -> {
                fun p(a: String) = ((c.attr(a)?.toIntOrNull() ?: 0) / 100000f * 255).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (p("r") shl 16) or (p("g") shl 8) or p("b")
            }
            "hslClr" -> null
            else -> null
        } ?: return null
        for (m in c.kids()) {
            val v = (m.attr("val")?.toIntOrNull() ?: continue) / 100000f
            base = when (m.localName) {
                "lumMod" -> hslMod(base) { l -> l * v }
                "lumOff" -> hslMod(base) { l -> l + v }
                "tint" -> mix(base, 0xFFFFFFFF.toInt(), 1 - v)
                "shade" -> mix(base, 0xFF000000.toInt(), 1 - v)
                "alpha" -> (base and 0xFFFFFF) or ((v * 255).toInt().coerceIn(0, 255) shl 24)
                else -> base
            }
        }
        return base
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, s: Int) = (x shr s) and 0xFF
        val r = (ch(a, 16) + (ch(b, 16) - ch(a, 16)) * t).toInt(); val g = (ch(a, 8) + (ch(b, 8) - ch(a, 8)) * t).toInt(); val bl = (ch(a, 0) + (ch(b, 0) - ch(a, 0)) * t).toInt()
        return (a and 0xFF000000.toInt()) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or bl.coerceIn(0, 255)
    }

    private fun hslMod(argb: Int, f: (Float) -> Float): Int {
        val hsl = FloatArray(3)
        android.graphics.Color.colorToHSV(argb, hsl) // fallback container reuse
        val r = ((argb shr 16) and 0xFF) / 255f; val g = ((argb shr 8) and 0xFF) / 255f; val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b); val min = minOf(r, g, b)
        var h = 0f; val l = (max + min) / 2; var s = 0f
        if (max != min) {
            val d = max - min
            s = if (l > 0.5f) d / (2 - max - min) else d / (max + min)
            h = when (max) { r -> (g - b) / d + (if (g < b) 6 else 0); g -> (b - r) / d + 2; else -> (r - g) / d + 4 } / 6
        }
        val nl = f(l).coerceIn(0f, 1f)
        fun hue2rgb(p: Float, q: Float, tt: Float): Float { var t = tt; if (t < 0) t += 1f; if (t > 1) t -= 1f; return when { t < 1f / 6 -> p + (q - p) * 6 * t; t < 0.5f -> q; t < 2f / 3 -> p + (q - p) * (2f / 3 - t) * 6; else -> p } }
        val (nr, ng, nb) = if (s == 0f) Triple(nl, nl, nl) else {
            val q = if (nl < 0.5f) nl * (1 + s) else nl + s - nl * s; val p = 2 * nl - q
            Triple(hue2rgb(p, q, h + 1f / 3), hue2rgb(p, q, h), hue2rgb(p, q, h - 1f / 3))
        }
        return (argb and 0xFF000000.toInt()) or ((nr * 255).toInt() shl 16) or ((ng * 255).toInt() shl 8) or (nb * 255).toInt()
    }

    companion object {
        val COLOR_TAGS = setOf("srgbClr", "schemeClr", "sysClr", "prstClr", "scrgbClr", "hslClr")
        private val ALIAS = mapOf("bg1" to "lt1", "tx1" to "dk1", "bg2" to "lt2", "tx2" to "dk2")
        fun parse(hex: String): Int? = runCatching { 0xFF000000.toInt() or hex.toInt(16) }.getOrNull()
        private val DEFAULT = mapOf(
            "dk1" to 0xFF000000.toInt(), "lt1" to 0xFFFFFFFF.toInt(), "dk2" to 0xFF44546A.toInt(), "lt2" to 0xFFE7E6E6.toInt(),
            "accent1" to 0xFF4472C4.toInt(), "accent2" to 0xFFED7D31.toInt(), "accent3" to 0xFFA5A5A5.toInt(), "accent4" to 0xFFFFC000.toInt(),
            "accent5" to 0xFF5B9BD5.toInt(), "accent6" to 0xFF70AD47.toInt(), "hlink" to 0xFF0563C1.toInt(), "folHlink" to 0xFF954F72.toInt(),
            "tx1" to 0xFF000000.toInt(), "bg1" to 0xFFFFFFFF.toInt(), "tx2" to 0xFF44546A.toInt(), "bg2" to 0xFFE7E6E6.toInt(),
        )
        private val PRESET = mapOf("black" to 0xFF000000.toInt(), "white" to 0xFFFFFFFF.toInt(), "red" to 0xFFFF0000.toInt(), "blue" to 0xFF0000FF.toInt(), "green" to 0xFF008000.toInt(), "yellow" to 0xFFFFFF00.toInt(), "gray" to 0xFF808080.toInt())
    }
}

/** Reads one slide's shape tree into [SlideElement]s, resolving placeholder inheritance. */
internal class ShapeReader(private val doc: PptxDoc, private val slide: XSLFSlide) {
    private val theme = doc.theme
    private val layout = slide.slideLayout
    private val master = slide.slideMaster

    fun readTree(tree: Element): List<SlideElement> = tree.kids().mapNotNull { runCatching { readShape(it) }.getOrNull() }

    private fun nvPr(e: Element): Element? = e.kids().firstOrNull { it.localName.startsWith("nv") }
    private fun cNvPr(e: Element) = nvPr(e)?.kid("cNvPr")
    private fun ph(e: Element): Element? = nvPr(e)?.kid("nvPr")?.kid("ph")

    private fun xfrmOf(e: Element): Element? = (e.kid("spPr") ?: e.kid("grpSpPr"))?.kid("xfrm") ?: e.kid("xfrm")

    private fun boxOf(x: Element?): Box? {
        x ?: return null
        val off = x.kid("off") ?: return null; val ext = x.kid("ext") ?: return null
        return Box(off.attr("x")?.toLongOrNull() ?: 0, off.attr("y")?.toLongOrNull() ?: 0, ext.attr("cx")?.toLongOrNull() ?: 0, ext.attr("cy")?.toLongOrNull() ?: 0)
    }

    /** Finds the matching placeholder shape on the layout / master (by idx, then by type). */
    private fun phMatch(sheetRoot: Node?, phEl: Element): Element? {
        val tree = sheetRoot?.path("cSld", "spTree") ?: return null
        val type = phEl.attr("type") ?: "body"; val idx = phEl.attr("idx")
        val all = tree.kids().filter { ph(it) != null }
        idx?.let { i -> all.firstOrNull { ph(it)?.attr("idx") == i }?.let { return it } }
        fun norm(t: String) = when (t) { "ctrTitle" -> "title"; "subTitle", "obj" -> "body"; else -> t }
        return all.firstOrNull { norm(ph(it)?.attr("type") ?: "body") == norm(type) }
    }

    private fun readShape(e: Element): SlideElement? {
        val c = cNvPr(e)
        val id = c?.attr("id")?.toIntOrNull() ?: 0
        val name = c?.attr("name") ?: ""
        val x = xfrmOf(e)
        val rot = (x?.attr("rot")?.toFloatOrNull() ?: 0f) / 60000f
        val flipH = x?.attr("flipH") == "1"; val flipV = x?.attr("flipV") == "1"
        val phEl = ph(e)
        val layoutPh = phEl?.let { phMatch(layout?.root(), it) }
        val masterPh = phEl?.let { phMatch(master?.root(), it) }
        val box = boxOf(x) ?: layoutPh?.let { boxOf(xfrmOf(it)) } ?: masterPh?.let { boxOf(xfrmOf(it)) } ?: Box(0, 0, 0, 0)
        return when (e.localName) {
            "sp" -> readSp(e, id, name, box, rot, flipH, flipV, phEl, layoutPh, masterPh)
            "pic" -> {
                val blip = e.kid("blipFill")?.kid("blip")
                val embed = blip?.rAttr("embed") ?: return SlideElement.Unsupported(id, name, box, rot, tr("链接图片"))
                val src = e.kid("blipFill")?.kid("srcRect")
                val crop = src?.let { s -> floatArrayOf(s.pct("l"), s.pct("t"), s.pct("r"), s.pct("b")) }
                if (PptxDoc.containsLocal(nvPr(e) ?: e, "videoFile") || PptxDoc.containsLocal(nvPr(e) ?: e, "audioFile")) SlideElement.Unsupported(id, name, box, rot, tr("媒体"))
                else SlideElement.Picture(id, name, box, rot, embed, crop)
            }
            "cxnSp" -> {
                val ln = e.kid("spPr")?.kid("ln")
                val color = ln?.kid("solidFill")?.let { theme.color(it, slide) } ?: styleColor(e, "lnRef") ?: 0xFF000000.toInt()
                SlideElement.Line(id, name, box, rot, color, (ln?.attr("w")?.toFloatOrNull() ?: 12700f) / EMU_PER_PT, flipH, flipV)
            }
            "graphicFrame" -> {
                val gd = e.path("graphic", "graphicData")
                val tbl = gd?.kid("tbl")
                when {
                    tbl != null -> {
                        val cols = tbl.kid("tblGrid")?.kids()?.map { it.attr("w")?.toLongOrNull() ?: 0L } ?: emptyList()
                        val trs = tbl.kids().filter { it.localName == "tr" }
                        SlideElement.Table(id, name, box, rot,
                            trs.map { tr -> tr.kids().filter { it.localName == "tc" }.map { tc -> tc.kid("txBody")?.kids()?.filter { it.localName == "p" }?.joinToString("\n") { p -> paraText(p) } ?: "" } },
                            cols, trs.map { it.attr("h")?.toLongOrNull() ?: 0L })
                    }
                    gd != null && PptxDoc.containsLocal(gd, "chart") -> SlideElement.Unsupported(id, name, box, rot, tr("图表"))
                    gd != null && (PptxDoc.containsLocal(gd, "relIds") || PptxDoc.containsLocal(gd, "dgm")) -> SlideElement.Unsupported(id, name, box, rot, "SmartArt")
                    else -> SlideElement.Unsupported(id, name, box, rot, tr("嵌入对象"))
                }
            }
            "grpSp" -> {
                val gx = e.kid("grpSpPr")?.kid("xfrm")
                val chOff = gx?.kid("chOff"); val chExt = gx?.kid("chExt")
                val child = Box(chOff?.attr("x")?.toLongOrNull() ?: box.x, chOff?.attr("y")?.toLongOrNull() ?: box.y, chExt?.attr("cx")?.toLongOrNull() ?: box.w, chExt?.attr("cy")?.toLongOrNull() ?: box.h)
                SlideElement.Group(id, name, box, rot, child, e.kids().filter { it.localName in setOf("sp", "pic", "grpSp", "cxnSp", "graphicFrame") }.mapNotNull { runCatching { readShape(it) }.getOrNull() })
            }
            "AlternateContent" -> e.kid("Fallback")?.kids()?.firstOrNull()?.let { readShape(it) }
            else -> null
        }
    }

    private fun Element.pct(a: String) = (attr(a)?.toFloatOrNull() ?: 0f) / 100000f

    private fun paraText(p: Element): String = p.kids().joinToString("") { k ->
        when (k.localName) { "r", "fld" -> k.kid("t")?.textOf() ?: ""; "br" -> "\n"; else -> "" }
    }

    private fun styleColor(e: Element, ref: String): Int? = e.kid("style")?.kid(ref)?.let { theme.color(it, slide) }

    private fun readSp(
        e: Element, id: Int, name: String, box: Box, rot: Float, flipH: Boolean, flipV: Boolean,
        phEl: Element?, layoutPh: Element?, masterPh: Element?,
    ): SlideElement {
        val spPr = e.kid("spPr")
        val geom = spPr?.kid("prstGeom")?.attr("prst") ?: if (spPr?.kid("custGeom") != null) "custom" else "rect"
        val fill: Int? = when {
            spPr?.kid("noFill") != null -> null
            spPr?.kid("solidFill") != null -> theme.color(spPr.kid("solidFill")!!, slide)
            spPr?.kid("gradFill") != null -> spPr.kid("gradFill")!!.path("gsLst")?.kids()?.firstOrNull()?.let { theme.color(it, slide) }
            phEl != null -> (layoutPh?.kid("spPr") ?: masterPh?.kid("spPr"))?.kid("solidFill")?.let { theme.color(it, slide) }
            else -> e.kid("style")?.kid("fillRef")?.takeIf { (it.attr("idx")?.toIntOrNull() ?: 0) > 0 }?.let { theme.color(it, slide) }
        }
        val ln = spPr?.kid("ln")
        val line: Int? = when {
            ln?.kid("noFill") != null -> null
            ln?.kid("solidFill") != null -> theme.color(ln.kid("solidFill")!!, slide)
            phEl == null && e.kid("style")?.kid("lnRef")?.let { (it.attr("idx")?.toIntOrNull() ?: 0) > 0 } == true && spPr?.kid("noFill") == null && ln == null -> styleColor(e, "lnRef")
            else -> null
        }
        val lineW = (ln?.attr("w")?.toFloatOrNull() ?: 9525f) / EMU_PER_PT
        val txBody = e.kid("txBody")
        val bodyPr = txBody?.kid("bodyPr")
        val inheritedBodyPr = layoutPh?.kid("txBody")?.kid("bodyPr") ?: masterPh?.kid("txBody")?.kid("bodyPr")
        fun bp(a: String) = bodyPr?.attr(a) ?: inheritedBodyPr?.attr(a)
        val anchor = when (bp("anchor")) { "ctr" -> VAnchor.MIDDLE; "b" -> VAnchor.BOTTOM; else -> if (phEl?.attr("type") in setOf("ctrTitle", "title") && bp("anchor") == null) VAnchor.MIDDLE else VAnchor.TOP }
        val insets = floatArrayOf(bp("lIns")?.toFloatOrNull() ?: 91440f, bp("tIns")?.toFloatOrNull() ?: 45720f, bp("rIns")?.toFloatOrNull() ?: 91440f, bp("bIns")?.toFloatOrNull() ?: 45720f)
        val fontScale = bodyPr?.kid("normAutofit")?.attr("fontScale")?.toFloatOrNull()?.div(100000f) ?: 1f
        val vertical = bp("vert")?.let { it != "horz" } ?: false
        val phType = phEl?.let { it.attr("type") ?: "body" }
        val defaults = (0..8).map { lvl -> resolveDefaults(e, lvl, phType, layoutPh, masterPh) }
        val paras = txBody?.kids()?.filter { it.localName == "p" }?.map { readPara(it, defaults) } ?: emptyList()
        return SlideElement.Shape(id, name, box, rot, geom, fill, line, lineW, paras, defaults, anchor, insets, fontScale, phType, flipH, flipV, vertical)
    }

    private fun readPara(p: Element, defaults: List<TextDefaults>): SParagraph {
        val pPr = p.kid("pPr")
        val lvl = pPr?.attr("lvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
        val d = defaults[lvl]
        val align = when (pPr?.attr("algn")) { "ctr" -> SAlign.CENTER; "r" -> SAlign.RIGHT; "just", "dist" -> SAlign.JUSTIFY; "l" -> SAlign.LEFT; else -> null }
        val bullet = when {
            pPr?.kid("buNone") != null -> null
            pPr?.kid("buChar") != null -> pPr.kid("buChar")!!.attr("char") ?: "•"
            pPr?.kid("buAutoNum") != null -> "#"
            else -> d.bullet
        }
        val lnSpc = pPr?.kid("lnSpc")?.kid("spcPct")?.attr("val")?.toFloatOrNull()?.div(100000f)
        val runs = ArrayList<SRun>()
        for (k in p.kids()) when (k.localName) {
            "r", "fld" -> {
                val rPr = k.kid("rPr")
                runs += SRun(
                    text = k.kid("t")?.textOf() ?: "",
                    sizePt = rPr?.attr("sz")?.toFloatOrNull()?.div(100f),
                    bold = rPr?.attr("b")?.let { it == "1" || it == "true" },
                    italic = rPr?.attr("i")?.let { it == "1" || it == "true" },
                    underline = rPr?.attr("u")?.let { it != "none" },
                    strike = rPr?.attr("strike")?.let { it != "noStrike" },
                    color = rPr?.kid("solidFill")?.let { theme.color(it, slide) },
                    font = rPr?.kid("ea")?.attr("typeface")?.takeIf { !it.startsWith("+") } ?: rPr?.kid("latin")?.attr("typeface")?.takeIf { !it.startsWith("+") },
                )
            }
            "br" -> runs += SRun("\n")
        }
        if (runs.isEmpty()) {
            val end = p.kid("endParaRPr")
            runs += SRun("", sizePt = end?.attr("sz")?.toFloatOrNull()?.div(100f))
        }
        return SParagraph(runs, align, lvl, bullet, lnSpc)
    }

    /** Effective defaults at outline level [lvl]: shape lstStyle → layout ph → master ph → master txStyles. */
    private fun resolveDefaults(e: Element, lvl: Int, phType: String?, layoutPh: Element?, masterPh: Element?): TextDefaults {
        val tag = "lvl${lvl + 1}pPr"
        val chain = ArrayList<Element>()
        e.kid("txBody")?.kid("lstStyle")?.kid(tag)?.let { chain += it }
        layoutPh?.kid("txBody")?.kid("lstStyle")?.kid(tag)?.let { chain += it }
        masterPh?.kid("txBody")?.kid("lstStyle")?.kid(tag)?.let { chain += it }
        val txStyles = master?.root()?.kid("txStyles")
        val styleName = when (phType) { "title", "ctrTitle" -> "titleStyle"; null -> "otherStyle"; "body", "subTitle", "obj" -> "bodyStyle"; else -> "otherStyle" }
        txStyles?.kid(styleName)?.kid(tag)?.let { chain += it }
        if (phType == null) runCatching { (slide.slideShow as XMLSlideShow).ctPresentation.domNode.kid("defaultTextStyle")?.kid(tag)?.let { chain += it } }
        var size: Float? = null; var bold: Boolean? = null; var color: Int? = null; var font: String? = null; var align: SAlign? = null; var bullet: String? = null; var bulletSet = false
        for (pPr in chain) {
            val def = pPr.kid("defRPr")
            if (size == null) size = def?.attr("sz")?.toFloatOrNull()?.div(100f)
            if (bold == null) bold = def?.attr("b")?.let { it == "1" }
            if (color == null) color = def?.kid("solidFill")?.let { theme.color(it, slide) }
            if (font == null) font = def?.kid("ea")?.attr("typeface")?.takeIf { !it.startsWith("+") } ?: def?.kid("latin")?.attr("typeface")?.takeIf { !it.startsWith("+") }
            if (align == null) align = when (pPr.attr("algn")) { "ctr" -> SAlign.CENTER; "r" -> SAlign.RIGHT; "just" -> SAlign.JUSTIFY; "l" -> SAlign.LEFT; else -> null }
            if (!bulletSet) {
                when {
                    pPr.kid("buNone") != null -> { bullet = null; bulletSet = true }
                    pPr.kid("buChar") != null -> { bullet = pPr.kid("buChar")!!.attr("char") ?: "•"; bulletSet = true }
                    pPr.kid("buAutoNum") != null -> { bullet = "#"; bulletSet = true }
                }
            }
        }
        // Placeholder text colour often comes from the shape style fontRef.
        if (color == null) color = e.kid("style")?.kid("fontRef")?.let { theme.color(it, slide) }
        return TextDefaults(
            sizePt = size ?: if (phType == "title" || phType == "ctrTitle") 44f else 18f,
            bold = bold ?: false,
            color = color ?: theme.colorOf(e.ownerDocument.createElementNS(NS_A, "a:schemeClr").also { it.setAttribute("val", "tx1") }, slide) ?: 0xFF000000.toInt(),
            font = font, align = align ?: SAlign.LEFT, bullet = if (phType == "title" || phType == "ctrTitle") null else bullet,
        )
    }
}

@Suppress("unused") private val keepNode: Class<Node> = Node::class.java
