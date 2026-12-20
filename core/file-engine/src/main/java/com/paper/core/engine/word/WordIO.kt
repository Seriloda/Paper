package com.paper.core.engine.word

import com.paper.core.common.tr
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.paper.core.common.DocFormat
import java.io.File
import java.io.OutputStream

/** Format-dispatching load/save for word-processing documents. */
object WordIO {
    /** Formats Paper can write back in place. Others are saved as DOCX. */
    val writable = setOf(DocFormat.DOCX, DocFormat.TXT, DocFormat.RTF)

    fun load(file: File, format: DocFormat): WordDocument = when (format) {
        DocFormat.DOCX -> DocxCodec.read(file)
        DocFormat.DOC -> DocCodec.read(file)
        DocFormat.RTF -> RtfCodec.read(file)
        DocFormat.ODT -> OdtCodec.read(file)
        else -> TxtCodec.read(file)
    }

    /**
     * @param source the original file when saving in the same format (enables verbatim
     * preservation for DOCX); null when converting.
     */
    fun save(model: WordDocument, format: DocFormat, source: File?, out: OutputStream) {
        when (format) {
            DocFormat.DOCX -> DocxCodec.write(model, source, out)
            DocFormat.RTF -> RtfCodec.write(model, out)
            DocFormat.TXT -> TxtCodec.write(model, out)
            else -> error(tr("不支持写入 %s", format.label))
        }
    }
}

/**
 * Local Word → PDF conversion using Android's PdfDocument (Skia PDF backend, fonts embedded).
 * Layout is Paper's own flow layout: page size and margins come from the document; line
 * breaking may differ from Microsoft Word.
 */
object WordPdfExporter {
    fun export(doc: WordDocument, out: OutputStream, onProgress: (Float) -> Unit = {}) {
        val pdf = PdfDocument()
        val page = doc.page
        val pw = page.widthPt.toInt(); val ph = page.heightPt.toInt()
        val left = page.marginLeftPt; val top = page.marginTopPt
        val contentW = (page.widthPt - page.marginLeftPt - page.marginRightPt).toInt().coerceAtLeast(50)
        val bottomLimit = page.heightPt - page.marginBottomPt
        var pageNo = 0
        var cur: PdfDocument.Page? = null
        var y = top

        fun newPage() {
            cur?.let { pdf.finishPage(it) }
            pageNo++
            cur = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo).create())
            y = top
        }
        fun canvas(): Canvas { if (cur == null) newPage(); return cur!!.canvas }

        fun drawLayout(layout: StaticLayout) {
            var line = 0
            while (line < layout.lineCount) {
                canvas()
                val remaining = bottomLimit - y
                var last = line
                while (last < layout.lineCount && layout.getLineBottom(last) - layout.getLineTop(line) <= remaining) last++
                if (last == line) {
                    if (y > top + 1) { newPage(); continue }
                    last = line + 1   // a single line taller than a page: draw clipped
                }
                val c = canvas()
                val offY = layout.getLineTop(line).toFloat()
                val h = layout.getLineBottom(last - 1) - layout.getLineTop(line)
                c.save()
                c.translate(left, y - offY)
                c.clipRect(0f, offY, contentW.toFloat(), offY + h)
                layout.draw(c)
                c.restore()
                y += h
                line = last
                if (line < layout.lineCount) newPage()
            }
        }

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = doc.defaultSizePt }
        val blocks = doc.blocks
        var i = 0
        while (i < blocks.size) {
            onProgress(i.toFloat() / blocks.size)
            when (val b = blocks[i]) {
                is Block.Paragraph -> {
                    val group = ArrayList<Block.Paragraph>()
                    while (i < blocks.size && blocks[i] is Block.Paragraph) { group += blocks[i] as Block.Paragraph; i++ }
                    val text = SpanCodec.toSpannable(group, 1f, Color.BLACK, doc.defaultSizePt)
                    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, contentW).setIncludePad(false)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
                    drawLayout(layout)
                    continue
                }
                is Block.Table -> drawTable(b, contentW, left, bottomLimit, top, { canvas() }, { y }, { y = it }, { newPage() }, doc.defaultSizePt)
                is Block.Image -> {
                    val bmp = BitmapFactory.decodeByteArray(b.bytes, 0, b.bytes.size)
                    if (bmp != null) {
                        var w = b.widthPt; var h = b.heightPt
                        if (w > contentW) { h = h * contentW / w; w = contentW.toFloat() }
                        val maxH = bottomLimit - top
                        if (h > maxH) { w = w * maxH / h; h = maxH }
                        if (y + h > bottomLimit) newPage()
                        val x = left + when (b.align) { Align.CENTER -> (contentW - w) / 2; Align.RIGHT -> contentW - w; else -> 0f }
                        canvas().drawBitmap(bmp, null, RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
                        y += h + 6
                        bmp.recycle()
                    }
                }
                is Block.PageBreak -> newPage()
                is Block.Locked -> if (b.preview.isNotBlank() || b.images.isNotEmpty()) {
                    if (b.preview.isNotBlank()) {
                        val tp = TextPaint(paint)
                        val layout = StaticLayout.Builder.obtain(b.preview, 0, b.preview.length, tp, contentW).build()
                        drawLayout(layout)
                    }
                    for (img in b.images) {
                        val bmp = BitmapFactory.decodeByteArray(img, 0, img.size) ?: continue
                        val w = minOf(contentW.toFloat(), bmp.width * 0.75f); val h = w * bmp.height / bmp.width
                        if (y + h > bottomLimit) newPage()
                        canvas().drawBitmap(bmp, null, RectF(left, y, left + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
                        y += h + 6
                    }
                }
            }
            i++
        }
        if (cur == null) newPage()
        pdf.finishPage(cur)
        pdf.writeTo(out)
        pdf.close()
        onProgress(1f)
    }

    private fun drawTable(
        t: Block.Table, contentW: Int, left: Float, bottomLimit: Float, top: Float,
        canvas: () -> Canvas, getY: () -> Float, setY: (Float) -> Unit, newPage: () -> Unit, sizePt: Float,
    ) {
        val cols = t.cols.coerceAtLeast(1)
        val colW = contentW / cols.toFloat()
        val pad = 4f
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = sizePt * 0.95f }
        val border = Paint().apply { color = Color.rgb(160, 160, 160); style = Paint.Style.STROKE; strokeWidth = 0.6f }
        for (row in t.rows) {
            val layouts = (0 until cols).map { c ->
                val s = row.getOrElse(c) { "" }
                StaticLayout.Builder.obtain(s, 0, s.length, tp, (colW - 2 * pad).toInt().coerceAtLeast(10)).build()
            }
            val h = (layouts.maxOf { it.height } + 2 * pad)
            if (getY() + h > bottomLimit && getY() > top + 1) newPage()
            val c = canvas()
            val y = getY()
            for ((ci, l) in layouts.withIndex()) {
                val x = left + ci * colW
                c.drawRect(x, y, x + colW, y + h, border)
                c.save(); c.translate(x + pad, y + pad); l.draw(c); c.restore()
            }
            setY(y + h)
        }
        setY(getY() + 6)
    }
}
