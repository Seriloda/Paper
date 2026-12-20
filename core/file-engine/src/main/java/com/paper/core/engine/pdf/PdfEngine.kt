package com.paper.core.engine.pdf

import com.paper.core.common.tr
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextPaint
import com.tom_roush.fontbox.ttf.TTFParser
import com.tom_roush.fontbox.ttf.TrueTypeCollection
import com.tom_roush.fontbox.ttf.TrueTypeFont
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.OutputStream

/** A point in displayed-page normalised coordinates (0..1, origin top-left, as the user sees it). */
data class NPoint(val x: Float, val y: Float)
data class NRect(val l: Float, val t: Float, val r: Float, val b: Float)

data class OutlineItem(val title: String, val page: Int, val level: Int)
data class SearchHit(val page: Int, val rects: List<NRect>, val context: String)

enum class MarkupKind(val subtype: String, val label: String) { HIGHLIGHT("Highlight", tr("高亮")), UNDERLINE("Underline", tr("下划线")), STRIKE("StrikeOut", tr("删除线")) }

/** Edits queued in the editor and written in one pass. */
sealed class PdfEdit {
    abstract val page: Int
    /** Standard text-markup annotation (removable in any PDF reader). */
    data class Markup(override val page: Int, val kind: MarkupKind, val rects: List<NRect>, val color: Int) : PdfEdit()
    /** Free-hand ink annotation (handwriting / drawing). */
    data class Ink(override val page: Int, val strokes: List<List<NPoint>>, val color: Int, val widthPt: Float) : PdfEdit()
    /** Text drawn onto the page content (overlay — does not modify existing text). */
    data class Text(override val page: Int, val at: NPoint, val text: String, val sizePt: Float, val color: Int, val boxed: Boolean) : PdfEdit()
    /** Image / signature drawn onto the page content. */
    data class Image(override val page: Int, val rect: NRect, val png: ByteArray) : PdfEdit()
}

data class FormField(val name: String, val type: String, val value: String, val options: List<String>, val readOnly: Boolean)

class PdfPasswordException(msg: String) : Exception(msg)

/** Annotation/form content to draw over the rendered page (normalised display coordinates). */
sealed class DisplayAnnot {
    data class Markup(val subtype: String, val rects: List<NRect>, val color: Int) : DisplayAnnot()
    data class Ink(val strokes: List<List<NPoint>>, val color: Int, val widthRatio: Float) : DisplayAnnot()
    data class Shape(val subtype: String, val rect: NRect, val color: Int, val text: String?) : DisplayAnnot()
    data class Note(val rect: NRect, val text: String) : DisplayAnnot()
    data class Field(val rect: NRect, val value: String, val name: String) : DisplayAnnot()
}

object PdfEngine {

    fun init(context: Context) = PDFBoxResourceLoader.init(context)

    private fun open(file: File, password: String? = null): PDDocument = try {
        PDDocument.load(file, password ?: "", MemoryUsageSetting.setupMixed(64L * 1024 * 1024))
    } catch (e: InvalidPasswordException) {
        throw PdfPasswordException(if (password == null) tr("此 PDF 已加密，请输入密码") else tr("密码不正确"))
    }

    fun isEncrypted(file: File): Boolean = try { open(file).use { it.isEncrypted } } catch (e: PdfPasswordException) { true }

    /** Writes a decrypted copy (used so the system renderer can display protected files). */
    fun decrypt(file: File, password: String, out: File) {
        open(file, password).use { d -> d.isAllSecurityToBeRemoved = true; d.save(out) }
    }

    fun pageCount(file: File): Int = open(file).use { it.numberOfPages }

    fun outline(file: File): List<OutlineItem> = runCatching {
        open(file).use { d ->
            val out = ArrayList<OutlineItem>()
            fun walk(node: PDOutlineNode, level: Int) {
                var item = node.firstChild
                var guard = 0
                while (item != null && guard++ < 2000) {
                    val page = runCatching {
                        val dest = item.destination as? PDPageDestination ?: (item.action as? com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo)?.destination as? PDPageDestination
                        dest?.retrievePageNumber() ?: (item.findDestinationPage(d)?.let { d.pages.indexOf(it) } ?: -1)
                    }.getOrDefault(-1)
                    out += OutlineItem(item.title ?: "", page, level)
                    if (level < 6) walk(item, level + 1)
                    item = item.nextSibling
                }
            }
            d.documentCatalog.documentOutline?.let { walk(it, 0) }
            out
        }
    }.getOrDefault(emptyList())

    // ---------------- text & search ----------------

    private class Collector : PDFTextStripper() {
        val chars = ArrayList<TextPosition>()
        override fun processTextPosition(text: TextPosition) { super.processTextPosition(text); chars += text }
    }

    fun pageText(file: File, page: Int): String = open(file).use { d ->
        PDFTextStripper().apply { startPage = page + 1; endPage = page + 1 }.getText(d)
    }

    /** Full-text search with match rectangles (normalised to the displayed page). */
    fun search(file: File, query: String, password: String? = null, onPage: (Int) -> Unit = {}): List<SearchHit> {
        if (query.isBlank()) return emptyList()
        val hits = ArrayList<SearchHit>()
        open(file, password).use { d ->
            for (p in 0 until d.numberOfPages) {
                onPage(p)
                val col = Collector().apply { startPage = p + 1; endPage = p + 1; sortByPosition = true }
                runCatching { col.getText(d) }
                val chars = col.chars
                if (chars.isEmpty()) continue
                val text = chars.joinToString("") { it.unicode ?: "" }
                // map string index -> char index
                val idxMap = ArrayList<Int>()
                chars.forEachIndexed { i, c -> repeat((c.unicode ?: "").length) { idxMap += i } }
                val page = d.getPage(p)
                val (w, h) = displaySize(page)
                var from = 0
                while (true) {
                    val at = text.indexOf(query, from, ignoreCase = true)
                    if (at < 0) break
                    val sel = (at until at + query.length).mapNotNull { idxMap.getOrNull(it) }.distinct().map { chars[it] }
                    val rects = mergeLines(sel.map { c ->
                        NRect(c.xDirAdj / w, (c.yDirAdj - c.heightDir * 1.1f) / h, (c.xDirAdj + c.widthDirAdj) / w, (c.yDirAdj + c.heightDir * 0.25f) / h)
                    })
                    val ctx = text.substring((at - 12).coerceAtLeast(0), (at + query.length + 18).coerceAtMost(text.length))
                    hits += SearchHit(p, rects, ctx)
                    from = at + query.length
                }
            }
        }
        return hits
    }

    /** Character rectangles on a page — used to snap highlight drags to text lines. */
    fun charRects(file: File, page: Int, password: String? = null): List<NRect> = runCatching {
        open(file, password).use { d ->
            val col = Collector().apply { startPage = page + 1; endPage = page + 1; sortByPosition = true }
            col.getText(d)
            val (w, h) = displaySize(d.getPage(page))
            col.chars.map { c -> NRect(c.xDirAdj / w, (c.yDirAdj - c.heightDir * 1.1f) / h, (c.xDirAdj + c.widthDirAdj) / w, (c.yDirAdj + c.heightDir * 0.25f) / h) }
        }
    }.getOrDefault(emptyList())

    private fun mergeLines(rs: List<NRect>): List<NRect> {
        val out = ArrayList<NRect>()
        for (r in rs) {
            val last = out.lastOrNull()
            if (last != null && kotlin.math.abs(last.t - r.t) < (r.b - r.t) * 0.5f && r.l <= last.r + 0.02f) out[out.lastIndex] = NRect(minOf(last.l, r.l), minOf(last.t, r.t), maxOf(last.r, r.r), maxOf(last.b, r.b))
            else out += r
        }
        return out
    }

    private fun displaySize(page: PDPage): Pair<Float, Float> {
        val box = page.cropBox
        return if (page.rotation % 180 != 0) box.height to box.width else box.width to box.height
    }

    /** Displayed normalised (u,v) → PDF user space, honouring /Rotate and the crop box origin. */
    private fun toUser(page: PDPage, u: Float, v: Float): FloatArray {
        val b = page.cropBox
        val w = b.width; val h = b.height
        val (x, y) = when (((page.rotation % 360) + 360) % 360) {
            90 -> v * w to u * h
            180 -> (1 - u) * w to v * h
            270 -> (1 - v) * w to (1 - u) * h
            else -> u * w to (1 - v) * h
        }
        return floatArrayOf(b.lowerLeftX + x, b.lowerLeftY + y)
    }

    // ---------------- annotate / overlay ----------------

    fun applyEdits(file: File, out: File, edits: List<PdfEdit>, password: String? = null, ctxFontDir: File = File("/system/fonts")) {
        open(file, password).use { d ->
            var font: PDFont? = null
            var fontTried = false
            for (e in edits) {
                val page = d.getPage(e.page)
                when (e) {
                    is PdfEdit.Markup -> {
                        val a = PDAnnotationTextMarkup(e.kind.subtype)
                        val quads = FloatArray(e.rects.size * 8)
                        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                        e.rects.forEachIndexed { i, r ->
                            val tl = toUser(page, r.l, r.t); val tr = toUser(page, r.r, r.t); val bl = toUser(page, r.l, r.b); val br = toUser(page, r.r, r.b)
                            // QuadPoints order: x1 y1 (upper-left) x2 y2 (upper-right) x3 y3 (lower-left) x4 y4 (lower-right)
                            val q = floatArrayOf(tl[0], tl[1], tr[0], tr[1], bl[0], bl[1], br[0], br[1])
                            System.arraycopy(q, 0, quads, i * 8, 8)
                            for (k in 0 until 4) { minX = minOf(minX, q[k * 2]); maxX = maxOf(maxX, q[k * 2]); minY = minOf(minY, q[k * 2 + 1]); maxY = maxOf(maxY, q[k * 2 + 1]) }
                        }
                        a.quadPoints = quads
                        a.rectangle = PDRectangle(minX, minY, maxX - minX, maxY - minY)
                        a.color = pdColor(e.color)
                        if (e.kind == MarkupKind.HIGHLIGHT) a.constantOpacity = 0.45f
                        a.isPrinted = true
                        a.titlePopup = "Paper"
                        runCatching { a.constructAppearances(d) }
                        page.annotations.add(a)
                    }
                    is PdfEdit.Ink -> {
                        val a = PDAnnotationMarkup()
                        a.cosObject.setName(COSName.SUBTYPE, "Ink")
                        val inkList = COSArray()
                        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                        val userStrokes = e.strokes.map { s -> s.map { p -> toUser(page, p.x, p.y) } }
                        for (s in userStrokes) {
                            val arr = COSArray()
                            for (p in s) { arr.add(COSFloat(p[0])); arr.add(COSFloat(p[1])); minX = minOf(minX, p[0]); maxX = maxOf(maxX, p[0]); minY = minOf(minY, p[1]); maxY = maxOf(maxY, p[1]) }
                            inkList.add(arr)
                        }
                        a.cosObject.setItem(COSName.getPDFName("InkList"), inkList)
                        val pad = e.widthPt
                        a.rectangle = PDRectangle(minX - pad, minY - pad, maxX - minX + 2 * pad, maxY - minY + 2 * pad)
                        a.color = pdColor(e.color)
                        a.isPrinted = true
                        a.titlePopup = "Paper"
                        val bs = com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary().apply { width = e.widthPt }
                        a.borderStyle = bs
                        buildInkAppearance(d, a, userStrokes, e.color, e.widthPt)
                        page.annotations.add(a)
                    }
                    is PdfEdit.Text -> {
                        if (!fontTried) { font = loadCjkFont(d, ctxFontDir); fontTried = true }
                        drawTextOverlay(d, page, e, font)
                    }
                    is PdfEdit.Image -> drawImageOverlay(d, page, e.rect, BitmapFactory.decodeByteArray(e.png, 0, e.png.size))
                }
            }
            d.save(out)
        }
    }

    private fun pdColor(argb: Int) = PDColor(floatArrayOf(((argb shr 16) and 0xFF) / 255f, ((argb shr 8) and 0xFF) / 255f, (argb and 0xFF) / 255f), PDDeviceRGB.INSTANCE)

    /** Appearance stream for ink so every viewer (including Android's renderer) shows the strokes. */
    private fun buildInkAppearance(d: PDDocument, a: PDAnnotation, strokes: List<List<FloatArray>>, color: Int, width: Float) {
        val rect = a.rectangle
        val form = com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream(d)
        form.bBox = PDRectangle(rect.lowerLeftX, rect.lowerLeftY, rect.width, rect.height)
        form.resources = com.tom_roush.pdfbox.pdmodel.PDResources()
        val sb = StringBuilder()
        sb.append(String.format(java.util.Locale.US, "%.3f %.3f %.3f RG %.2f w 1 J 1 j\n", ((color shr 16) and 0xFF) / 255f, ((color shr 8) and 0xFF) / 255f, (color and 0xFF) / 255f, width))
        for (s in strokes) {
            if (s.isEmpty()) continue
            sb.append(String.format(java.util.Locale.US, "%.2f %.2f m\n", s[0][0], s[0][1]))
            for (p in s.drop(1)) sb.append(String.format(java.util.Locale.US, "%.2f %.2f l\n", p[0], p[1]))
            if (s.size == 1) sb.append(String.format(java.util.Locale.US, "%.2f %.2f l\n", s[0][0] + 0.1f, s[0][1]))
            sb.append("S\n")
        }
        form.cosObject.createOutputStream().use { it.write(sb.toString().toByteArray(Charsets.US_ASCII)) }
        val ap = com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary()
        ap.setNormalAppearance(form)
        a.appearance = ap
    }

    /** Finds a TrueType (glyf) CJK font on the device; CFF-only fonts can't be embedded by PDFBox 2. */
    private fun loadCjkFont(d: PDDocument, dir: File): PDFont? {
        val candidates = listOf("DroidSansFallbackFull.ttf", "DroidSansFallback.ttf", "NotoSansSC-Regular.ttf", "MiSansVF.ttf", "MiSans-Regular.ttf",
            "HarmonyOS_Sans_SC_Regular.ttf", "HarmonyOS_Sans_SC.ttf", "OPPOSans-R.ttf", "SysSans-Hans-Regular.ttf", "VivoFont.ttf", "NotoSansHans-Regular.otf")
        val files = candidates.map { File(dir, it) }.filter { it.exists() } + (dir.listFiles()?.filter { f -> f.name.endsWith(".ttf", true) && (f.name.contains("CJK", true) || f.name.contains("SC", false) || f.name.contains("Hans", true) || f.name.contains("Chinese", true)) } ?: emptyList())
        for (f in files.distinct()) {
            val font = runCatching {
                val ttf: TrueTypeFont = TTFParser().parse(f)
                if (!ttf.tableMap.containsKey("glyf")) return@runCatching null
                PDType0Font.load(d, ttf, true)
            }.getOrNull()
            if (font != null && runCatching { font.encode("中文"); true }.getOrDefault(false)) return font // i18n:keep
        }
        runCatching {
            File(dir, "NotoSansCJK-Regular.ttc").takeIf { it.exists() }?.let { ttc ->
                TrueTypeCollection(ttc).use { col -> var found: PDFont? = null; col.processAllFonts { t -> if (found == null && t.tableMap.containsKey("glyf")) found = runCatching { PDType0Font.load(d, t, true) }.getOrNull() }; found }
            }?.let { return it }
        }
        return null
    }

    private fun drawTextOverlay(d: PDDocument, page: PDPage, e: PdfEdit.Text, cjk: PDFont?) {
        val lines = e.text.split('\n')
        val plain = e.text.replace("\n", "")
        fun ok(f: PDFont?) = f != null && runCatching { f.encode(plain); true }.getOrDefault(false)
        // Prefer the built-in Helvetica for Latin text (no embedding needed), then an embeddable CJK font.
        val font: PDFont? = com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA.takeIf { ok(it) } ?: cjk?.takeIf { ok(it) }
        val canEncode = font != null
        val (dw, dh) = displaySize(page)
        if (!canEncode) {
            // No embeddable font for these glyphs: draw the text as a transparent image (still exact on screen and print).
            val px = 4f
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = e.sizePt * px; color = e.color or 0xFF000000.toInt() }
            val w = (lines.maxOf { tp.measureText(it) } + 8 * px).toInt().coerceAtLeast(4)
            val lineH = (tp.fontMetrics.descent - tp.fontMetrics.ascent)
            val h = (lineH * lines.size + 6 * px).toInt().coerceAtLeast(4)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            if (e.boxed) c.drawRect(1f, 1f, w - 1f, h - 1f, Paint().apply { color = e.color; style = Paint.Style.STROKE; strokeWidth = px })
            lines.forEachIndexed { i, l -> c.drawText(l, 4 * px, 3 * px - tp.fontMetrics.ascent + i * lineH, tp) }
            val nw = w / px / dw; val nh = h / px / dh
            drawImageOverlay(d, page, NRect(e.at.x, e.at.y, e.at.x + nw, e.at.y + nh), bmp)
            return
        }
        PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            val leading = e.sizePt * 1.25f
            val m = basisMatrix(page, e.at.x, e.at.y + (e.sizePt / dh))
            cs.beginText()
            cs.setFont(font, e.sizePt)
            cs.setNonStrokingColor(((e.color shr 16) and 0xFF) / 255f, ((e.color shr 8) and 0xFF) / 255f, (e.color and 0xFF) / 255f)
            cs.setTextMatrix(m)
            cs.setLeading(leading)
            lines.forEachIndexed { i, l -> if (i > 0) cs.newLine(); cs.showText(l) }
            cs.endText()
            if (e.boxed) {
                val maxW = lines.maxOf { font!!.getStringWidth(it) / 1000f * e.sizePt }
                val hh = leading * lines.size
                cs.saveGraphicsState()
                cs.transform(basisMatrix(page, e.at.x, e.at.y + hh / dh + 4 / dh))
                cs.setStrokingColor(((e.color shr 16) and 0xFF) / 255f, ((e.color shr 8) and 0xFF) / 255f, (e.color and 0xFF) / 255f)
                cs.setLineWidth(0.8f)
                cs.addRect(-4f, -4f, maxW + 8f, hh + 8f)
                cs.stroke()
                cs.restoreGraphicsState()
            }
        }
    }

    /** Matrix whose x axis points display-right and y axis display-up at display point (u, v). */
    private fun basisMatrix(page: PDPage, u: Float, v: Float): Matrix {
        val (dw, dh) = displaySize(page)
        val p0 = toUser(page, u, v)
        val px = toUser(page, u + 1f / dw, v)
        val py = toUser(page, u, v - 1f / dh)
        return Matrix(px[0] - p0[0], px[1] - p0[1], py[0] - p0[0], py[1] - p0[1], p0[0], p0[1])
    }

    private fun drawImageOverlay(d: PDDocument, page: PDPage, r: NRect, bmp: Bitmap?) {
        bmp ?: return
        val img = LosslessFactory.createFromImage(d, bmp)
        val p0 = toUser(page, r.l, r.b)
        val pX = toUser(page, r.r, r.b)
        val pY = toUser(page, r.l, r.t)
        PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.saveGraphicsState()
            cs.transform(Matrix(pX[0] - p0[0], pX[1] - p0[1], pY[0] - p0[0], pY[1] - p0[1], p0[0], p0[1]))
            cs.drawImage(img, 0f, 0f, 1f, 1f)
            cs.restoreGraphicsState()
        }
    }

    /** PDF user space → displayed normalised (u,v); inverse of [toUser]. */
    private fun fromUser(page: PDPage, x0: Float, y0: Float): NPoint {
        val b = page.cropBox
        val x = (x0 - b.lowerLeftX) / b.width; val y = (y0 - b.lowerLeftY) / b.height
        return when (((page.rotation % 360) + 360) % 360) {
            90 -> NPoint(y, x)
            180 -> NPoint(1 - x, y)
            270 -> NPoint(1 - y, 1 - x)
            else -> NPoint(x, 1 - y)
        }
    }

    private fun normRect(page: PDPage, r: PDRectangle): NRect {
        val a = fromUser(page, r.lowerLeftX, r.lowerLeftY); val b = fromUser(page, r.upperRightX, r.upperRightY)
        return NRect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
    }

    /**
     * Existing annotations and form values of a page, for drawing over the system renderer's
     * output (Android's PdfRenderer does not draw annotations or form widgets).
     */
    fun displayAnnotations(file: File, page: Int, password: String? = null): List<DisplayAnnot> = runCatching {
        open(file, password).use { d ->
            val p = d.getPage(page)
            val out = ArrayList<DisplayAnnot>()
            val (dw, _) = displaySize(p)
            for (a in p.annotations) {
                if (a.isHidden || a.isNoView) continue
                val color = a.color?.let { c -> runCatching { val rgb = c.toRGB(); (0xFF shl 24) or (rgb and 0xFFFFFF) }.getOrNull() } ?: 0xFFFFD60A.toInt()
                when (a.subtype) {
                    "Highlight", "Underline", "StrikeOut", "Squiggly" -> {
                        val q = (a.cosObject.getDictionaryObject(COSName.getPDFName("QuadPoints")) as? COSArray)?.toFloatArray()
                        val rects = if (q != null && q.size >= 8) (0 until q.size / 8).map { i ->
                            val xs = floatArrayOf(q[i * 8], q[i * 8 + 2], q[i * 8 + 4], q[i * 8 + 6]); val ys = floatArrayOf(q[i * 8 + 1], q[i * 8 + 3], q[i * 8 + 5], q[i * 8 + 7])
                            normRect(p, PDRectangle(xs.min(), ys.min(), xs.max() - xs.min(), ys.max() - ys.min()))
                        } else listOf(normRect(p, a.rectangle))
                        out += DisplayAnnot.Markup(a.subtype, rects, color)
                    }
                    "Ink" -> {
                        val list = a.cosObject.getDictionaryObject(COSName.getPDFName("InkList")) as? COSArray ?: continue
                        val strokes = (0 until list.size()).mapNotNull { i ->
                            (list.getObject(i) as? COSArray)?.toFloatArray()?.let { f -> (0 until f.size / 2).map { k -> fromUser(p, f[k * 2], f[k * 2 + 1]) } }
                        }
                        val w = (a.cosObject.getDictionaryObject(COSName.getPDFName("BS")) as? com.tom_roush.pdfbox.cos.COSDictionary)?.getFloat(COSName.W, 1f) ?: 1f
                        out += DisplayAnnot.Ink(strokes, color, w / dw)
                    }
                    "Square", "Circle", "FreeText", "Line", "Polygon", "PolyLine" -> {
                        val text = if (a.subtype == "FreeText") a.contents else null
                        out += DisplayAnnot.Shape(a.subtype, normRect(p, a.rectangle), color, text)
                    }
                    "Text" -> out += DisplayAnnot.Note(normRect(p, a.rectangle), a.contents ?: "")
                }
            }
            // Form field values (widgets)
            d.documentCatalog.acroForm?.fieldTree?.forEach { f ->
                if (f !is com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField) return@forEach
                for (w in f.widgets) {
                    val wp = w.page ?: continue
                    if (wp.cosObject != p.cosObject) continue
                    val r = w.rectangle ?: continue
                    val value = when (f) {
                        is PDCheckBox -> if (f.isChecked) "✓" else ""
                        is PDRadioButton -> if (w.appearanceState?.name == f.value) "●" else ""
                        is PDChoice -> f.value.firstOrNull() ?: ""
                        else -> f.valueAsString ?: ""
                    }
                    out += DisplayAnnot.Field(normRect(p, r), value, f.fullyQualifiedName)
                }
            }
            out
        }
    }.getOrDefault(emptyList())

    /** Removes all annotations created by Paper on a page (undo of saved markup). */
    fun removePaperAnnotations(file: File, out: File, page: Int) {
        open(file).use { d -> val p = d.getPage(page); p.annotations = p.annotations.filter { (it as? PDAnnotationMarkup)?.titlePopup != "Paper" }; d.save(out) }
    }

    // ---------------- page operations ----------------

    fun rotate(file: File, out: File, pages: Collection<Int>, degrees: Int, password: String? = null) = open(file, password).use { d ->
        pages.forEach { i -> val p = d.getPage(i); p.rotation = (((p.rotation + degrees) % 360) + 360) % 360 }
        d.save(out)
    }

    fun delete(file: File, out: File, pages: Collection<Int>, password: String? = null) = open(file, password).use { d ->
        if (pages.size >= d.numberOfPages) error(tr("不能删除全部页面"))
        pages.sortedDescending().forEach { d.removePage(it) }
        d.save(out)
    }

    fun insertBlank(file: File, out: File, after: Int, password: String? = null) = open(file, password).use { d ->
        val ref = d.getPage(after.coerceIn(0, d.numberOfPages - 1))
        val np = PDPage(PDRectangle(ref.mediaBox.width, ref.mediaBox.height))
        if (after >= d.numberOfPages - 1) d.addPage(np) else d.pages.insertAfter(np, ref)
        d.save(out)
    }

    /** Inserts all pages of [other] after page [after]. */
    fun insertPdf(file: File, other: File, out: File, after: Int) = open(file).use { d ->
        open(other).use { o ->
            var anchor = d.getPage(after.coerceIn(0, d.numberOfPages - 1))
            for (p in o.pages) {
                val imported = d.importPage(p)
                d.pages.remove(imported)
                d.pages.insertAfter(imported, anchor)
                anchor = imported
            }
            d.save(out)
        }
    }

    /** Reorders pages: [order] lists old indices in the new order. */
    fun reorder(file: File, out: File, order: List<Int>, password: String? = null) = open(file, password).use { d ->
        val pages = (0 until d.numberOfPages).map { d.getPage(it) }
        require(order.sorted() == pages.indices.toList()) { tr("页面顺序无效") }
        pages.forEach { d.pages.remove(it) }
        order.forEach { d.pages.add(pages[it]) }
        d.save(out)
    }

    fun extract(file: File, out: File, pages: List<Int>, password: String? = null) = open(file, password).use { d ->
        PDDocument().use { nd ->
            for (i in pages) nd.importPage(d.getPage(i))
            nd.save(out)
        }
    }

    /** Splits into files of [chunk] pages each (or one file per range). Returns created files. */
    fun split(file: File, outDir: File, baseName: String, ranges: List<IntRange>, password: String? = null): List<File> = open(file, password).use { d ->
        ranges.mapIndexed { i, rg ->
            val f = File(outDir, "$baseName-${i + 1}.pdf").let { var x = it; var k = 2; while (x.exists()) { x = File(outDir, "$baseName-${i + 1} ($k).pdf"); k++ }; x }
            PDDocument().use { nd -> for (p in rg) if (p < d.numberOfPages) nd.importPage(d.getPage(p)); nd.save(f) }
            f
        }
    }

    fun merge(files: List<File>, out: File) {
        val m = PDFMergerUtility()
        files.forEach { m.addSource(it) }
        m.destinationFileName = out.absolutePath
        m.mergeDocuments(MemoryUsageSetting.setupMixed(64L * 1024 * 1024))
    }

    /**
     * Compression: re-encodes embedded images as JPEG at [quality] (downscaling anything wider
     * than [maxPx]) and drops unused objects. Text and vectors are untouched.
     */
    fun compress(file: File, out: File, quality: Float, maxPx: Int, password: String? = null, onProgress: (Float) -> Unit = {}) = open(file, password).use { d ->
        val seen = HashSet<COSName>()
        d.pages.forEachIndexed { pi, page ->
            onProgress(pi.toFloat() / d.numberOfPages)
            val res = page.resources ?: return@forEachIndexed
            for (name in res.xObjectNames.toList()) {
                val xo = runCatching { res.getXObject(name) }.getOrNull() as? PDImageXObject ?: continue
                if (xo.isStencil) continue
                val bmp = runCatching { xo.image }.getOrNull() ?: continue
                val scale = minOf(1f, maxPx.toFloat() / maxOf(bmp.width, bmp.height))
                val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
                val opaque = if (scaled.hasAlpha()) Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(scaled, 0f, 0f, null) } } else scaled
                val jpeg = JPEGFactory.createFromImage(d, opaque, quality)
                if (jpeg.cosObject.length < xo.cosObject.length) res.put(name, jpeg)
                seen += name
            }
        }
        d.save(out)
        onProgress(1f)
    }

    fun protect(file: File, out: File, userPassword: String, ownerPassword: String, currentPassword: String? = null) = open(file, currentPassword).use { d ->
        val perm = AccessPermission()
        val policy = StandardProtectionPolicy(ownerPassword.ifEmpty { userPassword }, userPassword, perm).apply { encryptionKeyLength = 256 }
        d.protect(policy)
        d.save(out)
    }

    fun removePassword(file: File, out: File, password: String) = decrypt(file, password, out)

    /** Diagonal semi-transparent text watermark on every page. */
    fun watermark(file: File, out: File, text: String, color: Int, opacity: Float, password: String? = null) = open(file, password).use { d ->
        val font = loadCjkFont(d, File("/system/fonts"))
        val canEncode = font != null && runCatching { font.encode(text); true }.getOrDefault(false)
        for (page in d.pages) {
            val box = page.cropBox
            if (!canEncode) {
                // Raster fallback for glyphs no embeddable font can encode.
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 160f; this.color = color; alpha = (opacity * 255).toInt() }
                val w = tp.measureText(text).toInt() + 40; val h = 240
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(bmp).drawText(text, 20f, 180f, tp)
                val img = LosslessFactory.createFromImage(d, bmp)
                PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    val targetW = minOf(box.width, box.height) * 0.9f
                    val targetH = targetW * h / w
                    cs.saveGraphicsState()
                    cs.transform(Matrix.getRotateInstance(Math.toRadians(45.0), box.lowerLeftX + box.width / 2, box.lowerLeftY + box.height / 2))
                    cs.drawImage(img, -targetW / 2, -targetH / 2, targetW, targetH)
                    cs.restoreGraphicsState()
                }
                continue
            }
            PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                val gs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = opacity }
                cs.saveGraphicsState()
                cs.setGraphicsStateParameters(gs)
                val size = minOf(box.width, box.height) / maxOf(4f, text.length * 0.9f)
                val tw = font!!.getStringWidth(text) / 1000f * size
                cs.beginText()
                cs.setFont(font, size)
                cs.setNonStrokingColor(((color shr 16) and 0xFF) / 255f, ((color shr 8) and 0xFF) / 255f, (color and 0xFF) / 255f)
                val m = Matrix.getRotateInstance(Math.toRadians(45.0), box.lowerLeftX + box.width / 2, box.lowerLeftY + box.height / 2)
                m.translate(-tw / 2, -size / 3)
                cs.setTextMatrix(m)
                cs.showText(text)
                cs.endText()
                cs.restoreGraphicsState()
            }
        }
        d.save(out)
    }

    // ---------------- forms ----------------

    fun formFields(file: File, password: String? = null): List<FormField> = runCatching {
        open(file, password).use { d ->
            val form = d.documentCatalog.acroForm ?: return@use emptyList()
            form.fieldTree.mapNotNull { f ->
                when (f) {
                    is PDTextField -> FormField(f.fullyQualifiedName, "text", f.value ?: "", emptyList(), f.isReadOnly)
                    is PDCheckBox -> FormField(f.fullyQualifiedName, "check", if (f.isChecked) "true" else "false", emptyList(), f.isReadOnly)
                    is PDRadioButton -> FormField(f.fullyQualifiedName, "radio", f.value ?: "", f.exportValues ?: emptyList(), f.isReadOnly)
                    is PDChoice -> FormField(f.fullyQualifiedName, "choice", f.value.firstOrNull() ?: "", f.options ?: emptyList(), f.isReadOnly)
                    else -> null
                }
            }
        }
    }.getOrDefault(emptyList())

    fun fillForm(file: File, out: File, values: Map<String, String>, password: String? = null) = open(file, password).use { d ->
        val form = d.documentCatalog.acroForm ?: error(tr("此 PDF 不含可填写的表单"))
        for ((name, v) in values) {
            val f = form.getField(name) ?: continue
            runCatching {
                when (f) {
                    is PDCheckBox -> if (v == "true") f.check() else f.unCheck()
                    is PDRadioButton -> f.value = v
                    is PDChoice -> f.setValue(v)
                    is PDTextField -> f.value = v
                    else -> f.setValue(v)
                }
            }
        }
        runCatching { form.refreshAppearances() }
        d.save(out)
    }

    // ---------------- creation ----------------

    fun createBlank(out: File, pages: Int = 1, size: PDRectangle = PDRectangle.A4) = PDDocument().use { d ->
        repeat(pages.coerceAtLeast(1)) { d.addPage(PDPage(size)) }
        d.save(out)
    }

    /** Images → PDF: one image per page, fitted to A4 (or page size = image size). */
    fun imagesToPdf(images: List<File>, out: File, fitA4: Boolean, onProgress: (Float) -> Unit = {}) = PDDocument().use { d ->
        images.forEachIndexed { i, f ->
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, o)
            var sample = 1
            while (o.outWidth / sample > 3000 || o.outHeight / sample > 3000) sample *= 2
            val bmp = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@forEachIndexed
            val img = if (f.name.endsWith(".png", true) && bmp.hasAlpha()) LosslessFactory.createFromImage(d, bmp) else JPEGFactory.createFromImage(d, bmp, 0.9f)
            val pageSize = if (fitA4) (if (bmp.width > bmp.height) PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width) else PDRectangle.A4) else PDRectangle(bmp.width * 0.75f, bmp.height * 0.75f)
            val page = PDPage(pageSize)
            d.addPage(page)
            val margin = if (fitA4) 24f else 0f
            val aw = pageSize.width - 2 * margin; val ah = pageSize.height - 2 * margin
            val s = minOf(aw / bmp.width, ah / bmp.height)
            val w = bmp.width * s; val h = bmp.height * s
            PDPageContentStream(d, page).use { cs -> cs.drawImage(img, (pageSize.width - w) / 2, (pageSize.height - h) / 2, w, h) }
            bmp.recycle()
            onProgress((i + 1f) / images.size)
        }
        d.save(out)
    }

    @Suppress("unused") private fun unusedLayout(s: String, tp: TextPaint) = StaticLayout.Builder.obtain(s, 0, s.length, tp, 100).build()
}
