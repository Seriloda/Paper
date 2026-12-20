package com.paper.feature.document

import android.text.Editable
import android.text.Spannable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import com.paper.core.engine.word.Align
import com.paper.core.engine.word.ListType
import com.paper.core.engine.word.PBold
import com.paper.core.engine.word.PColor
import com.paper.core.engine.word.PFont
import com.paper.core.engine.word.PHighlight
import com.paper.core.engine.word.PItalic
import com.paper.core.engine.word.PLink
import com.paper.core.engine.word.PPara
import com.paper.core.engine.word.PSize
import com.paper.core.engine.word.PStrike
import com.paper.core.engine.word.PUnderline
import com.paper.core.engine.word.ParaStyle

/** Character formatting the user can toggle or set. */
sealed class CharFormat {
    object Bold : CharFormat()
    object Italic : CharFormat()
    object Underline : CharFormat()
    object Strike : CharFormat()
    data class Size(val pt: Float) : CharFormat()
    data class Color(val argb: Int?) : CharFormat()
    data class Highlight(val argb: Int?) : CharFormat()
    data class Font(val name: String?) : CharFormat()
    data class Link(val url: String?) : CharFormat()
}

/** Temporary search-match highlight; never written to the document (only P* spans are read). */
class FindMark(color: Int) : BackgroundColorSpan(color)

object DocEditing {
    private const val CHAR = Spanned.SPAN_EXCLUSIVE_INCLUSIVE

    private fun classOf(f: CharFormat): Class<*> = when (f) {
        CharFormat.Bold -> PBold::class.java
        CharFormat.Italic -> PItalic::class.java
        CharFormat.Underline -> PUnderline::class.java
        CharFormat.Strike -> PStrike::class.java
        is CharFormat.Size -> PSize::class.java
        is CharFormat.Color -> PColor::class.java
        is CharFormat.Highlight -> PHighlight::class.java
        is CharFormat.Font -> PFont::class.java
        is CharFormat.Link -> PLink::class.java
    }

    private fun newSpan(f: CharFormat, pxPerPt: Float): Any? = when (f) {
        CharFormat.Bold -> PBold()
        CharFormat.Italic -> PItalic()
        CharFormat.Underline -> PUnderline()
        CharFormat.Strike -> PStrike()
        is CharFormat.Size -> PSize(f.pt, (f.pt * pxPerPt).toInt().coerceAtLeast(1))
        is CharFormat.Color -> f.argb?.let { PColor(it) }
        is CharFormat.Highlight -> f.argb?.let { PHighlight(it) }
        is CharFormat.Font -> f.name?.let { PFont(it) }
        is CharFormat.Link -> f.url?.let { PLink(it) }
    }

    /** Removes spans of [cls] inside [s,e), keeping the parts outside the range. */
    fun clearRange(t: Spannable, s: Int, e: Int, cls: Class<*>, pxPerPt: Float) {
        for (span in t.getSpans(s, e, cls)) {
            val ss = t.getSpanStart(span); val se = t.getSpanEnd(span)
            if (se <= s || ss >= e) continue
            t.removeSpan(span)
            if (ss < s) t.setSpan(clone(span, pxPerPt), ss, s, CHAR)
            if (se > e) t.setSpan(clone(span, pxPerPt), e, se, CHAR)
        }
    }

    private fun clone(span: Any, pxPerPt: Float): Any = when (span) {
        is PBold -> PBold(); is PItalic -> PItalic(); is PUnderline -> PUnderline(); is PStrike -> PStrike()
        is PSize -> PSize(span.pt, (span.pt * pxPerPt).toInt().coerceAtLeast(1))
        is PColor -> PColor(span.argb); is PHighlight -> PHighlight(span.argb); is PFont -> PFont(span.name)
        is PLink -> PLink(span.url)
        else -> span
    }

    /** True when every character of [s,e) carries a span of [cls]. */
    fun covered(t: Spanned, s: Int, e: Int, cls: Class<*>): Boolean {
        if (s >= e) {
            val at = (s - 1).coerceAtLeast(0)
            return t.getSpans(at, s, cls).any { t.getSpanStart(it) <= at && t.getSpanEnd(it) >= s }
        }
        var i = s
        val spans = t.getSpans(s, e, cls).map { t.getSpanStart(it) to t.getSpanEnd(it) }.sortedBy { it.first }
        for ((ss, se) in spans) { if (ss > i) return false; if (se > i) i = se; if (i >= e) return true }
        return i >= e
    }

    /** Toggle (B/I/U/S) or set (size/colour/…) on a range. Returns the new on/off state for toggles. */
    fun apply(t: Spannable, s: Int, e: Int, f: CharFormat, pxPerPt: Float): Boolean {
        if (s >= e) return false
        val cls = classOf(f)
        val toggle = f is CharFormat.Bold || f is CharFormat.Italic || f is CharFormat.Underline || f is CharFormat.Strike
        if (toggle) {
            val on = !covered(t, s, e, cls)
            clearRange(t, s, e, cls, pxPerPt)
            if (on) t.setSpan(newSpan(f, pxPerPt), s, e, CHAR)
            return on
        }
        clearRange(t, s, e, cls, pxPerPt)
        newSpan(f, pxPerPt)?.let { t.setSpan(it, s, e, if (f is CharFormat.Link) Spanned.SPAN_EXCLUSIVE_EXCLUSIVE else CHAR) }
        if (f is CharFormat.Link && f.url != null) {
            clearRange(t, s, e, PColor::class.java, pxPerPt); t.setSpan(PColor(0xFF0563C1.toInt()), s, e, CHAR)
            if (!covered(t, s, e, PUnderline::class.java)) t.setSpan(PUnderline(), s, e, CHAR)
        }
        return true
    }

    /** Removes all character formatting in a range (keeps size so the text doesn't jump). */
    fun clearFormatting(t: Spannable, s: Int, e: Int, pxPerPt: Float) {
        listOf(PBold::class.java, PItalic::class.java, PUnderline::class.java, PStrike::class.java, PColor::class.java, PHighlight::class.java, PFont::class.java, PLink::class.java)
            .forEach { clearRange(t, s, e, it, pxPerPt) }
    }

    // ---------------- paragraphs ----------------

    /** Paragraph ranges [start..end] (end = index of the newline or text end) touching [s,e]. */
    fun paragraphsIn(text: CharSequence, s: Int, e: Int): List<IntRange> {
        val str = text.toString()
        val start = if (s <= 0) 0 else str.lastIndexOf('\n', (s - 1).coerceAtMost(str.length - 1)) + 1
        val out = ArrayList<IntRange>()
        var ps = start
        while (true) {
            val nl = str.indexOf('\n', ps)
            val pe = if (nl < 0) str.length else nl
            out += ps..pe
            if (nl < 0 || nl >= e) break
            ps = nl + 1
        }
        return out
    }

    fun paraSpanAt(t: Spanned, paraStart: Int): PPara? =
        t.getSpans(paraStart, paraStart, PPara::class.java).filter { t.getSpanStart(it) <= paraStart }.maxByOrNull { t.getSpanStart(it) }

    /** Rewrites the paragraph style of every paragraph touching [s,e]. */
    fun updateParagraphs(t: Spannable, s: Int, e: Int, change: (ParaStyle) -> ParaStyle) {
        normalize(t)
        for (r in paragraphsIn(t, s, e)) {
            val old = paraSpanAt(t, r.first) ?: continue
            val ss = t.getSpanStart(old); val se = t.getSpanEnd(old)
            t.removeSpan(old)
            t.setSpan(old.with(change(old.style)), ss, se, Spanned.SPAN_PARAGRAPH)
        }
    }

    /**
     * Keeps exactly one [PPara] per paragraph after edits: a span stretched over several
     * paragraphs (Enter pressed) is split — the first keeps the source identity, the new ones
     * become "new" paragraphs; leftovers from merged paragraphs are dropped.
     */
    fun normalize(t: Spannable) {
        val str = t.toString()
        var ps = 0
        while (true) {
            val nl = str.indexOf('\n', ps)
            val pe = if (nl < 0) str.length else nl
            val spanEnd = if (nl < 0) pe else pe + 1
            val relevant = t.getSpans(ps, maxOf(ps, pe), PPara::class.java)
                .filter { val ss = t.getSpanStart(it); val se = t.getSpanEnd(it); se > ps || ss == ps }
                .sortedBy { t.getSpanStart(it) }
            val owner = relevant.firstOrNull { t.getSpanStart(it) <= ps } ?: relevant.firstOrNull()
            for (sp in relevant) {
                val ss = t.getSpanStart(sp); val se = t.getSpanEnd(sp)
                if (sp === owner) {
                    if (ss != ps || se != spanEnd) {
                        t.removeSpan(sp)
                        t.setSpan(if (ss == ps) sp else PPara(sp.style, null, null, sp.pxPerPt, sp.markerColor), ps, spanEnd, Spanned.SPAN_PARAGRAPH)
                    }
                } else if (ss >= ps) t.removeSpan(sp)
            }
            if (owner == null && ps > 0) {
                // A paragraph without style (Enter at the very end, pasted text): inherit the previous one.
                paraSpanAt(t, ps - 1)?.let { t.setSpan(PPara(it.style, null, null, it.pxPerPt, it.markerColor), ps, spanEnd, Spanned.SPAN_PARAGRAPH) }
            }
            if (nl < 0) break
            ps = nl + 1
        }
    }

    fun headingSize(level: Int, base: Float): Float = when (level) { 1 -> 20f; 2 -> 16f; 3 -> 14f; else -> base }

    /** Applies a heading level: paragraph style + matching run size/bold over the paragraph text. */
    fun setHeading(t: Editable, s: Int, e: Int, level: Int, bodySize: Float, pxPerPt: Float) {
        for (r in paragraphsIn(t, s, e)) {
            val size = headingSize(level, bodySize)
            updateParagraphs(t, r.first, r.first) { it.copy(heading = level, baseSizePt = size, baseBold = level > 0) }
            if (r.last > r.first) {
                apply(t, r.first, r.last, CharFormat.Size(size), pxPerPt)
                val bold = covered(t, r.first, r.last, PBold::class.java)
                if ((level > 0) != bold) apply(t, r.first, r.last, CharFormat.Bold, pxPerPt)
            }
        }
    }

    /**
     * After Enter at [nl] (the newline just typed at the end of a heading): the heading's run
     * spans stop before the newline, and the new paragraph gets body style, so typing continues
     * in normal text instead of heading text.
     */
    fun startBodyParagraph(t: Spannable, nl: Int, bodySize: Float, pxPerPt: Float) {
        val end = minOf(t.length, nl + 1)
        listOf(PBold::class.java, PSize::class.java).forEach { cls ->
            for (span in t.getSpans(nl, end, cls)) {
                val ss = t.getSpanStart(span); val se = t.getSpanEnd(span)
                if (se <= nl) continue
                t.removeSpan(span)
                if (ss < nl) t.setSpan(span, ss, nl, CHAR)
            }
        }
        val next = paragraphsIn(t, end, end).firstOrNull() ?: return
        updateParagraphs(t, next.first, next.first) { it.copy(heading = 0, baseSizePt = bodySize, baseBold = false) }
    }

    fun setList(t: Spannable, s: Int, e: Int, type: ListType) {
        val first = paragraphsIn(t, s, e).firstOrNull() ?: return
        val current = paraSpanAt(t, first.first)?.style?.list
        val target = if (current == type) ListType.NONE else type
        updateParagraphs(t, s, e) { it.copy(list = target, firstLineIndentPt = if (target != ListType.NONE) 0f else it.firstLineIndentPt) }
    }

    fun indent(t: Spannable, s: Int, e: Int, delta: Int) = updateParagraphs(t, s, e) { st ->
        if (st.list != ListType.NONE) st.copy(listLevel = (st.listLevel + delta).coerceIn(0, 8))
        else st.copy(indentLeftPt = (st.indentLeftPt + delta * 21f).coerceIn(0f, 300f))
    }

    fun align(t: Spannable, s: Int, e: Int, a: Align) = updateParagraphs(t, s, e) { it.copy(align = a) }

    // ---------------- find ----------------

    fun findAll(text: CharSequence, q: String, matchCase: Boolean): List<Int> {
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<Int>()
        var i = 0
        val s = text.toString()
        while (true) { val at = s.indexOf(q, i, ignoreCase = !matchCase); if (at < 0) break; out += at; i = at + maxOf(1, q.length) }
        return out
    }

    fun clearMarks(t: Spannable) = t.getSpans(0, t.length, FindMark::class.java).forEach { t.removeSpan(it) }
}
