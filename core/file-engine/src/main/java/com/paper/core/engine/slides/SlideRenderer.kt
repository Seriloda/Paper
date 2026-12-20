package com.paper.core.engine.slides

import com.paper.core.common.tr
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.LruCache
import com.paper.core.engine.word.PFont
import java.io.OutputStream

/**
 * Paper's own slide renderer (POI's renderer needs java.awt, which Android lacks).
 * Draws at any scale onto an android.graphics.Canvas — used for thumbnails, the editor canvas,
 * presentation mode and PDF export, so every view shows the same result.
 */
class SlideRenderer(private val doc: PptxDoc) {

    private val bitmaps = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    var showPlaceholderHints = false

    /** How animated elements look at one moment of the slideshow; null for an element left as it is. */
    fun interface LookSource { fun look(target: AnimTarget): ElementLook? }

    /**
     * Draw slide [data] into a canvas region of width [widthPx] (height follows the slide ratio).
     * [looks] places, hides, fades and reveals elements (and single paragraphs) mid-animation.
     */
    fun draw(canvas: Canvas, data: SlideData, widthPx: Float, maxBitmapPx: Int = 2048, looks: LookSource? = null) {
        val scale = widthPx / doc.slideWidth
        val hPx = doc.slideHeight * scale
        // Background
        val bgPaint = Paint().apply { color = data.background.color ?: Color.WHITE }
        canvas.drawRect(0f, 0f, widthPx, hPx, bgPaint)
        data.background.imageEmbedId?.let { id ->
            val sheet = if (data.background.fromSlide) doc.slide(data.index) else doc.slide(data.index).slideLayout ?: doc.slide(data.index)
            bitmap("bg:${data.index}:$id", maxBitmapPx) { doc.pictureBytes(sheet, id) ?: doc.pictureBytes(doc.slide(data.index).slideMaster, id) }
                ?.let { canvas.drawBitmap(it, null, RectF(0f, 0f, widthPx, hPx), Paint(Paint.FILTER_BITMAP_FLAG)) }
        }
        // Layout/master decorative (non-placeholder) shapes, like PowerPoint shows them.
        drawInheritedArt(canvas, data, scale, maxBitmapPx)
        for (e in data.elements) drawElement(canvas, e, data.index, scale, maxBitmapPx, looks)
    }

    private fun drawInheritedArt(canvas: Canvas, data: SlideData, scale: Float, maxPx: Int) {
        val slide = doc.slide(data.index)
        if (slide.root().attr("showMasterSp") == "0") return
        for (sheet in listOfNotNull(slide.slideMaster, slide.slideLayout)) {
            val tree = sheet.root().path("cSld", "spTree") ?: continue
            for (k in tree.kids()) {
                val isPh = k.kids().firstOrNull { it.localName.startsWith("nv") }?.kid("nvPr")?.kid("ph") != null
                if (isPh) continue
                if (k.localName == "pic") {
                    val embed = k.kid("blipFill")?.kid("blip")?.rAttr("embed") ?: continue
                    val off = k.kid("spPr")?.kid("xfrm")?.kid("off") ?: continue; val ext = k.kid("spPr")?.kid("xfrm")?.kid("ext") ?: continue
                    val r = RectF(off.attr("x")!!.toFloat() * scale, off.attr("y")!!.toFloat() * scale, (off.attr("x")!!.toFloat() + ext.attr("cx")!!.toFloat()) * scale, (off.attr("y")!!.toFloat() + ext.attr("cy")!!.toFloat()) * scale)
                    bitmap("art:${sheet.packagePart.partName.name}:$embed", maxPx) { doc.pictureBytes(sheet, embed) }?.let { canvas.drawBitmap(it, null, r, Paint(Paint.FILTER_BITMAP_FLAG)) }
                } else if (k.localName == "sp") {
                    val spPr = k.kid("spPr") ?: continue
                    val fillEl = spPr.kid("solidFill") ?: continue
                    val color = doc.theme.color(fillEl, sheet) ?: continue
                    val off = spPr.kid("xfrm")?.kid("off") ?: continue; val ext = spPr.kid("xfrm")?.kid("ext") ?: continue
                    val r = RectF(off.attr("x")!!.toFloat() * scale, off.attr("y")!!.toFloat() * scale, (off.attr("x")!!.toFloat() + ext.attr("cx")!!.toFloat()) * scale, (off.attr("y")!!.toFloat() + ext.attr("cy")!!.toFloat()) * scale)
                    canvas.drawPath(geometryPath(spPr.kid("prstGeom")?.attr("prst") ?: "rect", r), Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
                }
            }
        }
    }

    fun rectOf(b: Box, scale: Float) = RectF(b.x * scale, b.y * scale, (b.x + b.w) * scale, (b.y + b.h) * scale)

    private fun drawElement(canvas: Canvas, e: SlideElement, slideIndex: Int, scale: Float, maxPx: Int, looks: LookSource? = null) {
        val r = rectOf(e.box, scale)
        val look = looks?.look(AnimTarget(e.id))
        if (look != null && !look.visible) return
        val saved = canvas.save()
        if (look != null && !look.untouched) applyLook(canvas, look, r, scale)
        if (e.rotation != 0f) canvas.rotate(e.rotation, r.centerX(), r.centerY())
        when (e) {
            is SlideElement.Shape -> drawShape(canvas, e, r, scale, looks)
            is SlideElement.Picture -> {
                val bmp = bitmap("pic:$slideIndex:${e.embedId}", maxPx) { doc.pictureBytes(slideIndex, e.embedId) }
                if (bmp != null) {
                    val src = e.crop?.let { c -> Rect((c[0] * bmp.width).toInt(), (c[1] * bmp.height).toInt(), (bmp.width - c[2] * bmp.width).toInt(), (bmp.height - c[3] * bmp.height).toInt()) }
                    canvas.drawBitmap(bmp, src, r, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                } else drawFrame(canvas, r, tr("图片"))
            }
            is SlideElement.Table -> drawTable(canvas, e, r, scale)
            is SlideElement.Line -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = e.color; strokeWidth = (e.widthPt * EMU_PER_PT * scale).coerceAtLeast(1f); style = Paint.Style.STROKE }
                val x1 = if (e.flipH) r.right else r.left; val x2 = if (e.flipH) r.left else r.right
                val y1 = if (e.flipV) r.bottom else r.top; val y2 = if (e.flipV) r.top else r.bottom
                canvas.drawLine(x1, y1, x2, y2, p)
            }
            is SlideElement.Group -> {
                val ch = e.childOffset
                val sx = if (ch.w > 0) e.box.w.toFloat() / ch.w else 1f
                val sy = if (ch.h > 0) e.box.h.toFloat() / ch.h else 1f
                canvas.translate(r.left, r.top)
                canvas.scale(sx, sy)
                canvas.translate(-ch.x * scale, -ch.y * scale)
                for (k in e.children) drawElement(canvas, k, slideIndex, scale, maxPx, looks)
            }
            is SlideElement.Unsupported -> drawFrame(canvas, r, e.label)
        }
        canvas.restoreToCount(saved)
    }

    /**
     * Moves, scales, turns, reveals and fades what is drawn next as [look] says, about [r] (the
     * element or paragraph it belongs to). Call between save and restore.
     */
    private fun applyLook(canvas: Canvas, look: ElementLook, r: RectF, scale: Float) {
        canvas.translate(look.dx * doc.slideWidth * scale, look.dy * doc.slideHeight * scale)
        if (look.rotation != 0f) canvas.rotate(look.rotation, r.centerX(), r.centerY())
        if (look.sx != 1f || look.sy != 1f) canvas.scale(look.sx, look.sy, r.centerX(), r.centerY())
        look.reveal?.let { reveal(canvas, it.filter, it.shown, r) }
        if (look.alpha < 1f) {
            val pad = maxOf(r.width(), r.height()) * 0.1f + 4f
            canvas.saveLayerAlpha(r.left - pad, r.top - pad, r.right + pad, r.bottom + pad, (look.alpha.coerceIn(0f, 1f) * 255).toInt())
        }
    }

    private fun drawFrame(canvas: Canvas, r: RectF, label: String) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14000000; style = Paint.Style.FILL }
        canvas.drawRoundRect(r, 8f, 8f, p)
        p.apply { color = 0x40000000; style = Paint.Style.STROKE; strokeWidth = 1.5f; pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f) }
        canvas.drawRoundRect(r, 8f, 8f, p)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt(); textSize = (r.height() / 8).coerceIn(10f, 28f); textAlign = Paint.Align.CENTER }
        canvas.drawText(tr("%s（已保留，暂不支持显示）", label), r.centerX(), r.centerY(), tp)
    }

    private fun drawShape(canvas: Canvas, s: SlideElement.Shape, r: RectF, scale: Float, looks: LookSource? = null) {
        val path = geometryPath(s.geometry, r)
        if (s.flipH || s.flipV) {
            val m = Matrix(); m.setScale(if (s.flipH) -1f else 1f, if (s.flipV) -1f else 1f, r.centerX(), r.centerY()); path.transform(m)
        }
        s.fill?.let { canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = it }) }
        s.line?.let { canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = it; style = Paint.Style.STROKE; strokeWidth = (s.lineWidthPt * EMU_PER_PT * scale).coerceAtLeast(1f) }) }
        val hasText = s.paragraphs.any { p -> p.runs.any { it.text.isNotEmpty() } }
        if (!hasText) {
            if (showPlaceholderHints && s.placeholder != null) {
                val hint = when (s.placeholder) { "title", "ctrTitle" -> tr("单击添加标题"); "subTitle" -> tr("单击添加副标题"); else -> tr("单击添加文本") }
                drawFrame2(canvas, r)
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000; textSize = s.defaults[0].sizePt * EMU_PER_PT * scale * 0.8f; textAlign = Paint.Align.CENTER }
                canvas.drawText(hint, r.centerX(), r.centerY() + tp.textSize / 3, tp)
            }
            return
        }
        drawText(canvas, s, r, scale, looks)
    }

    private fun drawFrame2(canvas: Canvas, r: RectF) {
        canvas.drawRect(r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000; style = Paint.Style.STROKE; strokeWidth = 1.5f; pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f) })
    }

    /** Builds rich text for a shape and lays it out inside its insets with vertical anchoring. */
    fun buildText(s: SlideElement.Shape, scale: Float, widthPx: Int, paragraphRanges: MutableList<IntRange>? = null): StaticLayout? {
        val sb = SpannableStringBuilder()
        var number = 0
        s.paragraphs.forEachIndexed { pi, p ->
            val d = s.defaults[p.level.coerceIn(0, 8)]
            val start = sb.length
            val bullet = p.bullet?.takeIf { p.text.isNotEmpty() }
            if (bullet != null) {
                number = if (bullet == "#") number + 1 else 0
                sb.append(if (bullet == "#") "$number. " else "$bullet ")
                if (p.level > 0) sb.insert(start, "    ".repeat(p.level))
                sb.setSpan(ForegroundColorSpan(p.runs.firstOrNull()?.color ?: d.color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(AbsoluteSizeSpan(((p.runs.firstOrNull()?.sizePt ?: d.sizePt) * EMU_PER_PT * scale * s.fontScale).toInt().coerceAtLeast(1)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else number = 0
            for (run in p.runs) {
                val rs = sb.length
                sb.append(run.text)
                val re = sb.length
                if (re == rs) continue
                val size = (run.sizePt ?: d.sizePt) * s.fontScale
                sb.setSpan(AbsoluteSizeSpan((size * EMU_PER_PT * scale).toInt().coerceAtLeast(1)), rs, re, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(run.color ?: d.color), rs, re, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (run.bold ?: d.bold) sb.setSpan(StyleSpan(Typeface.BOLD), rs, re, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (run.italic == true) sb.setSpan(StyleSpan(Typeface.ITALIC), rs, re, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (run.underline == true) sb.setSpan(UnderlineSpan(), rs, re, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (run.strike == true) sb.setSpan(StrikethroughSpan(), rs, re, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                (run.font ?: d.font)?.let { sb.setSpan(PFont(it), rs, re, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
            if (sb.length == start) {
                // Empty paragraph keeps its line height.
                sb.append('​')
                sb.setSpan(AbsoluteSizeSpan(((p.runs.firstOrNull()?.sizePt ?: d.sizePt) * EMU_PER_PT * scale * s.fontScale).toInt().coerceAtLeast(1)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val align = p.align ?: d.align
            val la = when (align) { SAlign.CENTER -> Layout.Alignment.ALIGN_CENTER; SAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL }
            paragraphRanges?.add(start until maxOf(start + 1, sb.length))
            if (pi < s.paragraphs.lastIndex) sb.append('\n')
            sb.setSpan(android.text.style.AlignmentSpan.Standard(la), start, sb.length, Spanned.SPAN_PARAGRAPH)
        }
        if (sb.isEmpty()) return null
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f * EMU_PER_PT * scale; color = Color.BLACK }
        val spacing = s.paragraphs.firstOrNull()?.lineSpacing ?: 1f
        return StaticLayout.Builder.obtain(sb, 0, sb.length, tp, widthPx.coerceAtLeast(1)).setIncludePad(false).setLineSpacing(0f, (spacing * 0.98f).coerceIn(0.6f, 3f)).build()
    }

    private fun drawText(canvas: Canvas, s: SlideElement.Shape, r: RectF, scale: Float, looks: LookSource? = null) {
        val l = s.insets[0] * scale; val t = s.insets[1] * scale; val rr = s.insets[2] * scale; val b = s.insets[3] * scale
        val w = (r.width() - l - rr).toInt()
        val ranges = ArrayList<IntRange>()
        val layout = buildText(s, scale, w, ranges) ?: return
        val availH = r.height() - t - b
        val y = when (s.anchor) {
            VAnchor.TOP -> r.top + t
            VAnchor.MIDDLE -> r.top + t + (availH - layout.height) / 2
            VAnchor.BOTTOM -> r.bottom - b - layout.height
        }
        val paraLooks = if (looks == null) emptyList() else s.paragraphs.indices.map { looks.look(AnimTarget(s.id, it)) }
        if (paraLooks.all { it == null }) {
            canvas.save()
            canvas.translate(r.left + l, y)
            layout.draw(canvas)
            canvas.restore()
            return
        }
        // Paragraphs animated on their own (bullets built one by one): each band of lines is drawn
        // with its own look, clipped to its lines.
        for ((i, range) in ranges.withIndex()) {
            val pl = paraLooks.getOrNull(i)
            if (pl != null && !pl.visible) continue
            val first = layout.getLineForOffset(range.first)
            val last = layout.getLineForOffset(maxOf(range.first, range.last))
            val band = RectF(0f, layout.getLineTop(first).toFloat(), w.toFloat(), layout.getLineBottom(last).toFloat())
            val saved = canvas.save()
            canvas.translate(r.left + l, y)
            if (pl != null && !pl.untouched) applyLook(canvas, pl, band, scale)
            canvas.clipRect(band.left - w * 0.1f, band.top, band.right + w * 0.1f, band.bottom)
            layout.draw(canvas)
            canvas.restoreToCount(saved)
        }
    }

    /**
     * Clips to the part of [r] that [filter] shows when [shown] (0–1) of it is revealed: PowerPoint's
     * animation filters (wipe, split, box, circle, diamond, plus, blinds, checkerboard, random bars,
     * strips, wheel, wedge, dissolve, peek). "fade" is not a clip; callers turn it into opacity.
     */
    fun reveal(canvas: Canvas, filter: String, shown: Float, r: RectF) {
        val p = shown.coerceIn(0f, 1f)
        if (p >= 1f) return
        val name = filter.substringBefore('(').trim()
        val opt = filter.substringAfter('(', "").substringBefore(')').trim()
        val w = r.width(); val h = r.height()
        val path = Path()
        fun rect(l: Float, t: Float, rr: Float, b: Float) = path.addRect(l, t, rr, b, Path.Direction.CW)
        fun inverted(inner: Path): Path = Path().apply { addRect(r, Path.Direction.CW); op(inner, Path.Op.DIFFERENCE) }
        when (name) {
            "wipe" -> when (opt) {
                "up" -> rect(r.left, r.bottom - h * p, r.right, r.bottom)
                "left" -> rect(r.right - w * p, r.top, r.right, r.bottom)
                "right" -> rect(r.left, r.top, r.left + w * p, r.bottom)
                else -> rect(r.left, r.top, r.right, r.top + h * p)
            }
            "barn" -> when (opt) {
                "inVertical" -> { rect(r.left, r.top, r.left + w * p / 2, r.bottom); rect(r.right - w * p / 2, r.top, r.right, r.bottom) }
                "inHorizontal" -> { rect(r.left, r.top, r.right, r.top + h * p / 2); rect(r.left, r.bottom - h * p / 2, r.right, r.bottom) }
                "outHorizontal" -> rect(r.left, r.centerY() - h * p / 2, r.right, r.centerY() + h * p / 2)
                else -> rect(r.centerX() - w * p / 2, r.top, r.centerX() + w * p / 2, r.bottom)
            }
            "box", "circle", "diamond", "plus" -> {
                val grow = opt != "in"
                val k = if (grow) p else 1f - p
                val shape = Path()
                val cx = r.centerX(); val cy = r.centerY()
                when (name) {
                    "box" -> shape.addRect(cx - w * k / 2, cy - h * k / 2, cx + w * k / 2, cy + h * k / 2, Path.Direction.CW)
                    "circle" -> shape.addCircle(cx, cy, kotlin.math.hypot(w, h) / 2 * k, Path.Direction.CW)
                    "diamond" -> { shape.moveTo(cx, cy - h * k); shape.lineTo(cx + w * k, cy); shape.lineTo(cx, cy + h * k); shape.lineTo(cx - w * k, cy); shape.close() }
                    else -> {
                        shape.addRect(cx - w * k / 2, cy - h * k * 0.2f, cx + w * k / 2, cy + h * k * 0.2f, Path.Direction.CW)
                        shape.addRect(cx - w * k * 0.2f, cy - h * k / 2, cx + w * k * 0.2f, cy + h * k / 2, Path.Direction.CW)
                        shape.addRect(cx - w * k / 2 * k, cy - h * k / 2 * k, cx + w * k / 2 * k, cy + h * k / 2 * k, Path.Direction.CW)
                    }
                }
                path.set(if (grow) shape else inverted(shape))
            }
            "blinds", "comb" -> {
                val n = 6
                val vertical = opt == "vertical"
                for (i in 0 until n) {
                    if (vertical) { val bw = w / n; rect(r.left + i * bw, r.top, r.left + i * bw + bw * p, r.bottom) }
                    else { val bh = h / n; rect(r.left, r.top + i * bh, r.right, r.top + i * bh + bh * p) }
                }
            }
            "checkerboard" -> {
                val vertical = opt == "down"
                run {
                    // Squares filling in, every other row half a square behind, as PowerPoint staggers them.
                    val cols = 8; val rows = 6; val cw = w / cols; val ch = h / rows
                    for (row in 0 until rows) for (col in 0 until cols) {
                        val stagger = if (row % 2 == 0) 0f else 0.5f
                        val prog = (p * 1.5f - stagger * 0.5f).coerceIn(0f, 1f)
                        if (vertical) rect(r.left + col * cw, r.top + row * ch, r.left + col * cw + cw * prog, r.top + (row + 1) * ch)
                        else rect(r.left + col * cw, r.top + row * ch, r.left + (col + 1) * cw, r.top + row * ch + ch * prog)
                    }
                }
            }
            "randombar", "dissolve" -> {
                val rnd = java.util.Random(7L)
                if (name == "randombar") {
                    val n = 40
                    val vertical = opt == "vertical"
                    for (i in 0 until n) if (rnd.nextFloat() < p) {
                        if (vertical) rect(r.left + i * w / n, r.top, r.left + (i + 1) * w / n + 0.5f, r.bottom)
                        else rect(r.left, r.top + i * h / n, r.right, r.top + (i + 1) * h / n + 0.5f)
                    }
                } else {
                    val cols = 24; val rows = (24 * h / w.coerceAtLeast(1f)).toInt().coerceIn(4, 48)
                    for (row in 0 until rows) for (col in 0 until cols) if (rnd.nextFloat() < p)
                        rect(r.left + col * w / cols, r.top + row * h / rows, r.left + (col + 1) * w / cols + 0.5f, r.top + (row + 1) * h / rows + 0.5f)
                }
            }
            "strips" -> {
                // A diagonal edge sweeping from one corner to the opposite one.
                val d = (w + h) * p
                val fromLeft = opt.contains("Right"); val fromTop = opt.startsWith("down")
                val x0 = if (fromLeft) r.left else r.right; val y0 = if (fromTop) r.top else r.bottom
                val sx = if (fromLeft) 1f else -1f; val sy = if (fromTop) 1f else -1f
                path.moveTo(x0, y0); path.lineTo(x0 + sx * d, y0); path.lineTo(x0, y0 + sy * d); path.close()
            }
            "wheel", "wedge" -> {
                val spokes = if (name == "wedge") 1 else opt.toIntOrNull()?.coerceIn(1, 8) ?: 1
                val rad = kotlin.math.hypot(w, h)
                val oval = RectF(r.centerX() - rad, r.centerY() - rad, r.centerX() + rad, r.centerY() + rad)
                if (name == "wedge") {
                    path.moveTo(r.centerX(), r.centerY()); path.arcTo(oval, -90f - 180f * p, 360f * p); path.close()
                } else for (i in 0 until spokes) {
                    path.moveTo(r.centerX(), r.centerY()); path.arcTo(oval, -90f + 360f * i / spokes, 360f * p / spokes); path.close()
                }
            }
            "slide" -> {
                // Peek in: the element slides into its own frame from one side.
                canvas.clipRect(r)
                when (opt) {
                    "fromTop" -> canvas.translate(0f, -h * (1 - p))
                    "fromLeft" -> canvas.translate(-w * (1 - p), 0f)
                    "fromRight" -> canvas.translate(w * (1 - p), 0f)
                    else -> canvas.translate(0f, h * (1 - p))
                }
                return
            }
            else -> return // fade and filters without a shape: shown whole (fade is opacity)
        }
        canvas.clipPath(path)
    }

    /**
     * One frame of a slide transition, [p] of the way from [from] (the slide leaving, or null for
     * black) to [to], both drawn at [w] × [h]. Covers the transitions of p:transition and maps the
     * PowerPoint 2010+ ones onto the nearest of them.
     */
    fun drawTransition(canvas: Canvas, from: Bitmap?, to: Bitmap, t: SlideTransition, p: Float, w: Float, h: Float) {
        val k = p.coerceIn(0f, 1f)
        val dst = RectF(0f, 0f, w, h)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        fun drawFrom(alpha: Float = 1f) { if (from != null) { paint.alpha = (alpha * 255).toInt(); canvas.drawBitmap(from, null, dst, paint); paint.alpha = 255 } }
        fun drawTo(alpha: Float = 1f) { paint.alpha = (alpha * 255).toInt(); canvas.drawBitmap(to, null, dst, paint); paint.alpha = 255 }
        fun dirVec(d: String?): Pair<Float, Float> = when (d) {
            "r" -> 1f to 0f; "u" -> 0f to -1f; "d" -> 0f to 1f
            "lu" -> -1f to -1f; "ru" -> 1f to -1f; "ld" -> -1f to 1f; "rd" -> 1f to 1f
            else -> -1f to 0f
        }
        fun revealTo(filter: String) {
            drawFrom()
            val saved = canvas.save(); reveal(canvas, filter, k, dst); drawTo(); canvas.restoreToCount(saved)
        }
        when (t.kind) {
            "cut" -> if (t.option == "1" || t.option == "true") { if (k < 0.5f) drawFrom() else canvas.drawColor(Color.BLACK); if (k >= 1f) drawTo() } else drawTo()
            "fade" -> if (t.option == "1" || t.option == "true") {
                canvas.drawColor(Color.BLACK)
                if (k < 0.5f) drawFrom(1f - k * 2f) else drawTo((k - 0.5f) * 2f)
            } else { drawFrom(); drawTo(k) }
            "reveal" -> { canvas.drawColor(Color.BLACK); if (k < 0.5f) drawFrom(1f - k * 2f) else drawTo((k - 0.5f) * 2f) }
            "flash" -> { canvas.drawColor(Color.WHITE); if (k < 0.5f) drawFrom(1f - k * 2f) else drawTo((k - 0.5f) * 2f) }
            "push", "pan", "conveyor", "gallery", "ferris", "switch", "flip", "prism", "cube", "box", "rotate", "orbit" -> {
                val (dx, dy) = dirVec(t.option)
                val saved = canvas.save(); canvas.translate(dx * w * k, dy * h * k); drawFrom(); canvas.restoreToCount(saved)
                val s2 = canvas.save(); canvas.translate(-dx * w * (1 - k), -dy * h * (1 - k)); drawTo(); canvas.restoreToCount(s2)
            }
            "cover" -> {
                val (dx, dy) = dirVec(t.option)
                drawFrom()
                val s2 = canvas.save(); canvas.translate(-dx * w * (1 - k), -dy * h * (1 - k)); drawTo(); canvas.restoreToCount(s2)
            }
            "pull" -> {
                val (dx, dy) = dirVec(t.option)
                drawTo()
                val saved = canvas.save(); canvas.translate(dx * w * k, dy * h * k); drawFrom(); canvas.restoreToCount(saved)
            }
            "wipe" -> revealTo(when (t.option) { "u" -> "wipe(up)"; "r" -> "wipe(right)"; "d" -> "wipe(down)"; else -> "wipe(left)" })
            "split" -> revealTo(
                when {
                    t.option == "vert" || t.option == null -> "barn(outVertical)"
                    else -> "barn(outHorizontal)"
                },
            )
            "doors", "window" -> revealTo("barn(outVertical)")
            "circle" -> revealTo("circle(out)")
            "diamond" -> revealTo("diamond(out)")
            "plus" -> revealTo("plus(out)")
            "wedge" -> revealTo("wedge")
            "wheel", "wheelReverse" -> revealTo("wheel(${t.option ?: "4"})")
            "blinds", "comb" -> revealTo(if (t.option == "vert") "blinds(vertical)" else "blinds(horizontal)")
            "checker" -> revealTo(if (t.option == "vert") "checkerboard(down)" else "checkerboard(across)")
            "randomBar" -> revealTo(if (t.option == "vert") "randombar(vertical)" else "randombar(horizontal)")
            "dissolve", "glitter", "honeycomb", "shred", "vortex", "ripple" -> if (t.kind == "dissolve" || t.kind == "glitter" || t.kind == "shred") revealTo("dissolve") else {
                drawFrom(1f - k)
                val s = 0.6f + 0.4f * k
                val saved = canvas.save(); canvas.scale(s, s, w / 2, h / 2); if (t.kind == "vortex") canvas.rotate(90f * (1 - k), w / 2, h / 2); drawTo(k); canvas.restoreToCount(saved)
            }
            "strips" -> revealTo("strips(${when (t.option) { "lu" -> "upLeft"; "ru" -> "upRight"; "ld" -> "downLeft"; else -> "downRight" }})")
            "zoom", "flythrough", "warp", "newsflash" -> {
                val zoomIn = t.option != "out"
                drawFrom(1f - k)
                val s = if (zoomIn) 0.3f + 0.7f * k else 1.6f - 0.6f * k
                val saved = canvas.save(); canvas.scale(s, s, w / 2, h / 2); if (t.kind == "newsflash") canvas.rotate(720f * (1 - k), w / 2, h / 2); drawTo(k); canvas.restoreToCount(saved)
            }
            else -> { drawFrom(); drawTo(k) }
        }
    }

    private fun drawTable(canvas: Canvas, t: SlideElement.Table, r: RectF, scale: Float) {
        val totalW = t.colWidths.sum().takeIf { it > 0 } ?: t.box.w
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9A9AA0.toInt(); style = Paint.Style.STROKE; strokeWidth = 1f }
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 14f * EMU_PER_PT * scale }
        var y = r.top
        t.rows.forEachIndexed { ri, row ->
            val h = (t.rowHeights.getOrNull(ri) ?: (t.box.h / maxOf(1, t.rows.size))) * scale
            var x = r.left
            row.forEachIndexed { ci, text ->
                val w = (t.colWidths.getOrNull(ci) ?: (totalW / maxOf(1, row.size))) * scale * (t.box.w.toFloat() / totalW)
                if (ri == 0) canvas.drawRect(x, y, x + w, y + h, Paint().apply { color = 0x14000000 })
                canvas.drawRect(x, y, x + w, y + h, border)
                val pad = 6f * scale * EMU_PER_PT
                val sl = StaticLayout.Builder.obtain(text, 0, text.length, tp, (w - 2 * pad).toInt().coerceAtLeast(1)).build()
                canvas.save(); canvas.clipRect(x, y, x + w, y + h); canvas.translate(x + pad, y + pad); sl.draw(canvas); canvas.restore()
                x += w
            }
            y += h
        }
    }

    private fun bitmap(rawKey: String, maxPx: Int, bytes: () -> ByteArray?): Bitmap? {
        // Size bucket in the key so thumbnails never feed low-res bitmaps to the main canvas.
        val key = "$rawKey@" + (if (maxPx <= 400) 400 else if (maxPx <= 1024) 1024 else maxPx)
        bitmaps.get(key)?.let { return it }
        val data = bytes() ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        var sample = 1
        while (o.outWidth / sample > maxPx || o.outHeight / sample > maxPx) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        bitmaps.put(key, bmp)
        return bmp
    }

    fun clearCache() = bitmaps.evictAll()

    fun renderBitmap(data: SlideData, widthPx: Int, looks: LookSource? = null): Bitmap {
        val h = (widthPx.toFloat() * doc.slideHeight / doc.slideWidth).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp), data, widthPx.toFloat(), maxBitmapPx = widthPx, looks = looks)
        return bmp
    }

    /** Exports all slides to PDF: one page per slide at the slide's aspect ratio (960pt wide). */
    fun exportPdf(out: OutputStream, onProgress: (Float) -> Unit = {}) {
        val pdf = PdfDocument()
        val w = 960; val h = (960f * doc.slideHeight / doc.slideWidth).toInt()
        for (i in 0 until doc.slideCount) {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(w, h, i + 1).create())
            draw(page.canvas, doc.read(i), w.toFloat(), maxBitmapPx = 1600)
            pdf.finishPage(page)
            onProgress((i + 1f) / doc.slideCount)
        }
        pdf.writeTo(out)
        pdf.close()
    }

    companion object {
        /** Preset geometries (common subset); unknown shapes fall back to a rectangle. */
        fun geometryPath(prst: String, r: RectF): Path {
            val p = Path()
            val w = r.width(); val h = r.height()
            when (prst) {
                "ellipse", "flowChartConnector" -> p.addOval(r, Path.Direction.CW)
                "roundRect", "flowChartAlternateProcess" -> { val rad = minOf(w, h) * 0.16667f; p.addRoundRect(r, rad, rad, Path.Direction.CW) }
                "triangle", "flowChartExtract" -> { p.moveTo(r.centerX(), r.top); p.lineTo(r.right, r.bottom); p.lineTo(r.left, r.bottom); p.close() }
                "rtTriangle" -> { p.moveTo(r.left, r.top); p.lineTo(r.right, r.bottom); p.lineTo(r.left, r.bottom); p.close() }
                "diamond", "flowChartDecision" -> { p.moveTo(r.centerX(), r.top); p.lineTo(r.right, r.centerY()); p.lineTo(r.centerX(), r.bottom); p.lineTo(r.left, r.centerY()); p.close() }
                "parallelogram", "flowChartInputOutput" -> { val o = w * 0.25f; p.moveTo(r.left + o, r.top); p.lineTo(r.right, r.top); p.lineTo(r.right - o, r.bottom); p.lineTo(r.left, r.bottom); p.close() }
                "trapezoid" -> { val o = w * 0.25f; p.moveTo(r.left + o, r.top); p.lineTo(r.right - o, r.top); p.lineTo(r.right, r.bottom); p.lineTo(r.left, r.bottom); p.close() }
                "hexagon" -> { val o = w * 0.25f; p.moveTo(r.left + o, r.top); p.lineTo(r.right - o, r.top); p.lineTo(r.right, r.centerY()); p.lineTo(r.right - o, r.bottom); p.lineTo(r.left + o, r.bottom); p.lineTo(r.left, r.centerY()); p.close() }
                "rightArrow" -> { val sh = h * 0.25f; val head = minOf(w * 0.4f, h); p.moveTo(r.left, r.top + sh); p.lineTo(r.right - head, r.top + sh); p.lineTo(r.right - head, r.top); p.lineTo(r.right, r.centerY()); p.lineTo(r.right - head, r.bottom); p.lineTo(r.right - head, r.bottom - sh); p.lineTo(r.left, r.bottom - sh); p.close() }
                "leftArrow" -> { val sh = h * 0.25f; val head = minOf(w * 0.4f, h); p.moveTo(r.right, r.top + sh); p.lineTo(r.left + head, r.top + sh); p.lineTo(r.left + head, r.top); p.lineTo(r.left, r.centerY()); p.lineTo(r.left + head, r.bottom); p.lineTo(r.left + head, r.bottom - sh); p.lineTo(r.right, r.bottom - sh); p.close() }
                "star5" -> {
                    val cx = r.centerX(); val cy = r.centerY(); val ro = minOf(w, h) / 2; val ri = ro * 0.382f
                    for (k in 0 until 10) {
                        val ang = Math.toRadians((-90 + k * 36).toDouble()); val rad = if (k % 2 == 0) ro else ri
                        val x = cx + (rad * Math.cos(ang)).toFloat() * (w / (2 * ro)); val y = cy + (rad * Math.sin(ang)).toFloat() * (h / (2 * ro))
                        if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
                    }
                    p.close()
                }
                "chevron", "homePlate" -> { val o = minOf(w * 0.3f, h * 0.5f); p.moveTo(r.left, r.top); p.lineTo(r.right - o, r.top); p.lineTo(r.right, r.centerY()); p.lineTo(r.right - o, r.bottom); p.lineTo(r.left, r.bottom); if (prst == "chevron") p.lineTo(r.left + o, r.centerY()); p.close() }
                "line", "straightConnector1" -> { p.moveTo(r.left, r.top); p.lineTo(r.right, r.bottom) }
                "snip1Rect", "round1Rect", "round2SameRect" -> { val rad = minOf(w, h) * 0.16667f; p.addRoundRect(r, floatArrayOf(rad, rad, rad, rad, 0f, 0f, 0f, 0f), Path.Direction.CW) }
                else -> p.addRect(r, Path.Direction.CW)
            }
            return p
        }
    }
}
