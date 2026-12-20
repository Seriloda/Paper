package com.paper.core.engine.word

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.AlignmentSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.text.style.URLSpan

/*
 * Paper-owned span classes. Only these are read back into the model, so IME composing
 * underlines, spell-check spans etc. added by EditText never leak into the saved document.
 */
class PBold : StyleSpan(Typeface.BOLD)
class PItalic : StyleSpan(Typeface.ITALIC)
class PUnderline : UnderlineSpan()
class PStrike : StrikethroughSpan()
class PSize(val pt: Float, px: Int) : AbsoluteSizeSpan(px)
class PColor(val argb: Int) : ForegroundColorSpan(argb)
class PHighlight(val argb: Int) : BackgroundColorSpan(argb)
class PLink(url: String) : URLSpan(url)

/** Font span that remembers the document font name but renders with the closest system family. */
class PFont(val name: String) : MetricAffectingSpan() {
    private val tf: Typeface = Typeface.create(systemFamily(name), Typeface.NORMAL)
    override fun updateMeasureState(p: TextPaint) = apply(p)
    override fun updateDrawState(p: TextPaint) = apply(p)
    private fun apply(p: TextPaint) {
        val old = p.typeface?.style ?: 0
        p.typeface = Typeface.create(tf, old)
    }

    companion object {
        fun systemFamily(name: String): String {
            val n = name.lowercase()
            return when {
                n.contains("courier") || n.contains("mono") || n.contains("consol") -> "monospace"
                n.contains("宋") || n.contains("song") || n.contains("楷") || n.contains("kai") || n.contains("仿宋") || n.contains("fang") ||
                    n.contains("times") || n.contains("georgia") || n.contains("serif") && !n.contains("sans") || n.contains("cambria") || n.contains("明") -> "serif" // i18n:keep
                else -> "sans-serif"
            }
        }
    }
}

/**
 * Paragraph-level span: alignment, indentation, list marker, line spacing, space before/after.
 * Carries the source identity so the writer can tell untouched paragraphs from edited ones.
 */
class PPara(
    val style: ParaStyle,
    val sourceIndex: Int?,
    val sourceSig: Int?,
    val pxPerPt: Float,
    val markerColor: Int,
) : LeadingMarginSpan, LineHeightSpan, AlignmentSpan {

    private val listIndentPx get() = if (style.list != ListType.NONE) (18f * pxPerPt).toInt() else 0
    private val levelIndentPx get() = (style.listLevel * 18f * pxPerPt).toInt()

    override fun getLeadingMargin(first: Boolean): Int =
        (style.indentLeftPt * pxPerPt).toInt() + levelIndentPx + listIndentPx + if (first && style.list == ListType.NONE) (style.firstLineIndentPt * pxPerPt).toInt() else 0

    override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout?) {
        if (style.list == ListType.NONE || !first) return
        val sp = text as? Spanned ?: return
        if (start != sp.getSpanStart(this)) return
        val marker = if (style.list == ListType.BULLET) listOf("•", "◦", "▪")[style.listLevel % 3] else "${numberOf(sp)}."
        val oldColor = p.color
        val oldAlign = p.textAlign
        val oldSize = p.textSize
        val oldFake = p.isFakeBoldText
        // The marker takes the size and weight of the paragraph's first character, as in Word.
        val probeEnd = minOf(start + 1, sp.length)
        sp.getSpans(start, probeEnd, PSize::class.java).lastOrNull()?.let { p.textSize = it.size.toFloat() }
            ?: run { if (style.baseSizePt > 0) p.textSize = style.baseSizePt * pxPerPt }
        p.isFakeBoldText = sp.getSpans(start, probeEnd, PBold::class.java).isNotEmpty() || style.baseBold
        p.color = markerColor
        p.textAlign = Paint.Align.LEFT
        val mx = x + (style.indentLeftPt * pxPerPt).toInt() + levelIndentPx
        c.drawText(marker, mx.toFloat(), baseline.toFloat(), p)
        p.color = oldColor
        p.textAlign = oldAlign
        p.textSize = oldSize
        p.isFakeBoldText = oldFake
    }

    private fun numberOf(sp: Spanned): Int {
        val myStart = sp.getSpanStart(this)
        val all = sp.getSpans(0, myStart, PPara::class.java).sortedByDescending { sp.getSpanStart(it) }
        var n = 1
        for (s in all) {
            if (s === this) continue
            if (s.style.list == ListType.NUMBER && s.style.listLevel == style.listLevel) n++
            else if (s.style.list == ListType.NUMBER && s.style.listLevel > style.listLevel) continue
            else break
        }
        return n
    }

    override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt) {
        val sp = text as? Spanned ?: return
        val spanStart = sp.getSpanStart(this)
        val spanEnd = sp.getSpanEnd(this)
        val h = fm.descent - fm.ascent
        val extra = ((style.lineSpacing - 1f) * h).toInt()
        if (extra > 0) { fm.descent += extra; fm.bottom += extra }
        val before = (style.spaceBeforePt * pxPerPt).toInt()
        val after = (style.spaceAfterPt * pxPerPt).toInt()
        if (start == spanStart && before > 0) { fm.ascent -= before; fm.top -= before }
        if (end >= spanEnd && after > 0) { fm.descent += after; fm.bottom += after }
    }

    override fun getAlignment(): Layout.Alignment = when (style.align) {
        Align.CENTER -> Layout.Alignment.ALIGN_CENTER
        Align.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        else -> Layout.Alignment.ALIGN_NORMAL
    }

    fun with(style: ParaStyle) = PPara(style, sourceIndex, sourceSig, pxPerPt, markerColor)
}

object SpanCodec {

    private const val CHAR = Spanned.SPAN_EXCLUSIVE_INCLUSIVE

    /** Builds an editable rich text for a run of consecutive paragraphs. */
    fun toSpannable(paras: List<Block.Paragraph>, pxPerPt: Float, textColor: Int, defaultSizePt: Float): SpannableStringBuilder {
        // Text first, spans afterwards: character spans are end-inclusive (so typing at the end of a
        // bold word stays bold), which means any text appended after setting them would be absorbed.
        val sb = SpannableStringBuilder()
        val ops = ArrayList<() -> Unit>()
        paras.forEachIndexed { i, p ->
            val pStart = sb.length
            for (r in p.runs) {
                val s = sb.length
                sb.append(r.text)
                val e = sb.length
                if (e > s) ops += { applyRun(sb, s, e, r.style, p.style, pxPerPt, defaultSizePt) }
            }
            val pEnd = sb.length
            if (i < paras.lastIndex) sb.append('\n')
            val spanEnd = if (i < paras.lastIndex) pEnd + 1 else pEnd
            ops += { sb.setSpan(PPara(p.style, p.sourceIndex, p.sourceSig, pxPerPt, textColor), pStart, spanEnd, Spanned.SPAN_PARAGRAPH) }
        }
        ops.forEach { it() }
        return sb
    }

    fun applyRun(sb: Spannable, s: Int, e: Int, st: RunStyle, ps: ParaStyle, pxPerPt: Float, defaultSizePt: Float) {
        if (st.bold) sb.setSpan(PBold(), s, e, CHAR)
        if (st.italic) sb.setSpan(PItalic(), s, e, CHAR)
        if (st.underline) sb.setSpan(PUnderline(), s, e, CHAR)
        if (st.strike) sb.setSpan(PStrike(), s, e, CHAR)
        val pt = st.sizePt ?: ps.baseSizePt.takeIf { it > 0 } ?: defaultSizePt
        sb.setSpan(PSize(pt, (pt * pxPerPt).toInt().coerceAtLeast(1)), s, e, CHAR)
        st.color?.let { sb.setSpan(PColor(it), s, e, CHAR) }
        st.highlight?.let { sb.setSpan(PHighlight(it), s, e, CHAR) }
        st.font?.let { sb.setSpan(PFont(it), s, e, CHAR) }
        st.link?.let { sb.setSpan(PLink(it), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    /** Reads paragraphs back from edited rich text. */
    fun fromSpannable(text: Spanned, pxPerPt: Float, defaultSizePt: Float): List<Block.Paragraph> {
        val out = ArrayList<Block.Paragraph>()
        val str = text.toString()
        var lineStart = 0
        val usedSources = HashSet<Int>()
        while (true) {
            val nl = str.indexOf('\n', lineStart)
            val lineEnd = if (nl < 0) str.length else nl
            val para = text.getSpans(lineStart, maxOf(lineStart, lineEnd), PPara::class.java)
                .filter { text.getSpanStart(it) <= lineStart }
                .maxByOrNull { text.getSpanStart(it) }
            val style = para?.style ?: ParaStyle(baseSizePt = defaultSizePt)
            // A source paragraph split in two: only the first half keeps the identity.
            var srcIdx = para?.sourceIndex
            var srcSig = para?.sourceSig
            if (srcIdx != null && !usedSources.add(srcIdx)) { srcIdx = null; srcSig = null }
            val runs = readRuns(text, lineStart, lineEnd, style, defaultSizePt)
            out += Block.Paragraph(runs.ifEmpty { listOf(TextRun("", RunStyle(sizePt = style.baseSizePt))) }, style, srcIdx, srcSig)
            if (nl < 0) break
            lineStart = nl + 1
        }
        return out
    }

    private fun readRuns(text: Spanned, start: Int, end: Int, ps: ParaStyle, defaultSizePt: Float): List<TextRun> {
        val runs = ArrayList<TextRun>()
        var i = start
        while (i < end) {
            val next = text.nextSpanTransition(i, end, Any::class.java)
            val segEnd = if (next <= i) end else next
            val st = styleAt(text, i, segEnd, ps, defaultSizePt)
            val t = text.subSequence(i, segEnd).toString()
            val last = runs.lastOrNull()
            if (last != null && last.style == st) runs[runs.lastIndex] = last.copy(text = last.text + t) else runs += TextRun(t, st)
            i = segEnd
        }
        return runs
    }

    fun styleAt(text: Spanned, s: Int, e: Int, ps: ParaStyle, defaultSizePt: Float): RunStyle {
        fun <T> has(c: Class<T>) = text.getSpans(s, e, c).any { text.getSpanStart(it) <= s && text.getSpanEnd(it) >= e }
        fun <T> top(c: Class<T>): T? = text.getSpans(s, e, c).filter { text.getSpanStart(it) <= s && text.getSpanEnd(it) >= e }.maxByOrNull { text.getSpanStart(it) }
        return RunStyle(
            bold = has(PBold::class.java),
            italic = has(PItalic::class.java),
            underline = has(PUnderline::class.java),
            strike = has(PStrike::class.java),
            font = top(PFont::class.java)?.name,
            sizePt = top(PSize::class.java)?.pt ?: ps.baseSizePt.takeIf { it > 0 } ?: defaultSizePt,
            color = top(PColor::class.java)?.argb,
            highlight = top(PHighlight::class.java)?.argb,
            link = top(PLink::class.java)?.url,
        )
    }
}
