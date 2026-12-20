package com.paper.core.engine.slides

import com.paper.core.engine.textOf
import org.w3c.dom.Element
import org.w3c.dom.Node
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * A slide's animations and transition as PowerPoint stores them (p:timing, p:transition), read
 * into a timeline the slideshow plays.
 *
 * PowerPoint keeps animation as a SMIL-like time tree: the main sequence holds one group per click;
 * each group holds sub-groups (effects started "after previous" are chained by their delays) and
 * each effect a list of behaviours: set visibility, a filter that reveals or hides (fade, wipe,
 * split, circle, wheel …), animate a property (position, size, rotation, opacity — often by a
 * formula of the shape's own position, "1+#ppt_h/2"), scale, rotate, move along a path. Paper
 * reads the behaviours rather than a list of preset names, so any effect built from them plays,
 * including ones PowerPoint users customise. Effects on single paragraphs of a text box (bullets
 * appearing one by one) are kept apart from effects on the whole shape.
 *
 * Not played: sound, video, triggers on clicking a shape (interactive sequences), colour changes
 * and text effects on single letters or words (those play on the whole paragraph or shape).
 */

/** How one element (or one paragraph of it) looks at a moment of the show. */
data class ElementLook(
    val visible: Boolean = true,
    val alpha: Float = 1f,
    /** Offset from its place, as fractions of the slide's width and height. */
    val dx: Float = 0f,
    val dy: Float = 0f,
    val sx: Float = 1f,
    val sy: Float = 1f,
    /** Degrees, clockwise. */
    val rotation: Float = 0f,
    /** A filter part-way through revealing or hiding it. */
    val reveal: Reveal? = null,
) {
    val untouched get() = visible && alpha == 1f && dx == 0f && dy == 0f && sx == 1f && sy == 1f && rotation == 0f && reveal == null
}

/** [filter] as PowerPoint names it ("wipe(down)", "circle(in)" …); [shown] is the share revealed, 0–1. */
data class Reveal(val filter: String, val shown: Float)

/** The way a slide replaces the one before it. */
data class SlideTransition(
    /** p:transition's effect element ("fade", "push", "wipe", "vortex" …); "cut" when none. */
    val kind: String,
    /** Direction or variant ("l", "u", "horz", "in" …), when the effect has one. */
    val option: String?,
    val durationMs: Long,
    /** Move on by itself after this long, as well as (or instead of) on a click. */
    val advanceAfterMs: Long?,
    val advanceOnClick: Boolean,
)

/** Element id, and the paragraph of it an effect plays on (-1: the whole element). */
data class AnimTarget(val shapeId: Int, val paragraph: Int = -1)

class AnimTiming(
    val startMs: Long,
    val durMs: Long,
    val accel: Float = 0f,
    val decel: Float = 0f,
    val autoReverse: Boolean = false,
    /** How many times it plays; [Float.POSITIVE_INFINITY] until the next click. */
    val repeat: Float = 1f,
) {
    private val cycle get() = durMs * (if (autoReverse) 2 else 1)
    /** Length of all its repeats; a run that never ends counts one. */
    val activeMs: Long get() = if (repeat.isInfinite()) cycle else (cycle * repeat).toLong()
    val endMs get() = startMs + activeMs

    /** Progress 0–1 at [t] ms into the step, eased; null before it starts. */
    fun progress(t: Long): Float? {
        val local = t - startMs
        if (local < 0) return null
        if (durMs <= 0) return 1f
        val total = if (repeat.isInfinite()) Long.MAX_VALUE else (cycle * repeat).toLong()
        if (local >= total) return if (autoReverse) 0f else 1f
        val inCycle = (local % cycle).toFloat()
        val simple = if (autoReverse) { if (inCycle < durMs) inCycle / durMs else 2f - inCycle / durMs } else inCycle / durMs
        return ease(simple.coerceIn(0f, 1f), accel, decel)
    }

    /** SMIL accelerate / decelerate: speeds up over the first [a] and slows over the last [d]. */
    private fun ease(t: Float, a: Float, d: Float): Float {
        if (a + d <= 0f || a + d > 1f) return t
        val r = 1f / (1f - a / 2f - d / 2f)
        return when {
            t < a -> r * t * t / (2f * a)
            t <= 1f - d -> r * (t - a / 2f)
            else -> { val td = 1f - t; 1f - r * td * td / (2f * d) }
        }
    }
}

sealed class AnimBehavior {
    abstract val timing: AnimTiming

    class Visibility(override val timing: AnimTiming, val visible: Boolean) : AnimBehavior()
    class Filter(override val timing: AnimTiming, val filter: String, val entering: Boolean) : AnimBehavior()
    /** ppt_x / ppt_y (centre, slide fractions), ppt_w / ppt_h (size), style.rotation, style.opacity. */
    class Property(override val timing: AnimTiming, val name: String, val keys: List<Pair<Float, Formula>>) : AnimBehavior()
    class Scale(override val timing: AnimTiming, val fromX: Float, val fromY: Float, val toX: Float, val toY: Float) : AnimBehavior()
    class Rotate(override val timing: AnimTiming, val byDegrees: Float) : AnimBehavior()
    /** Points of the path, slide fractions from the element's place, evenly spaced along it. */
    class Motion(override val timing: AnimTiming, val points: List<Pair<Float, Float>>) : AnimBehavior()
}

enum class EffectClass { Entrance, Exit, Emphasis, Path, Other }

class AnimEffect(
    val target: AnimTarget,
    /** 0: plays as the slide appears; n: on the n-th click. */
    val step: Int,
    val kind: EffectClass,
    val presetId: Int,
    val behaviors: List<AnimBehavior>,
) {
    val startMs get() = behaviors.minOfOrNull { it.timing.startMs } ?: 0L
    val endMs get() = behaviors.maxOfOrNull { it.timing.endMs } ?: 0L
    /** Does it bring its target in (so the target is hidden until it starts)? */
    val brings: Boolean get() = kind == EffectClass.Entrance ||
        (kind == EffectClass.Other && behaviors.filterIsInstance<AnimBehavior.Visibility>().firstOrNull()?.visible == true)
}

/** Where an element sits, as fractions of the slide: centre x, centre y, width, height. */
class Placement(val x: Float, val y: Float, val w: Float, val h: Float)

class SlideTimeline(val transition: SlideTransition?, val effects: List<AnimEffect>) {
    /** Clicks the slide waits for before the next slide. */
    val steps: Int = effects.maxOfOrNull { it.step } ?: 0
    val targets: Set<AnimTarget> = effects.mapTo(LinkedHashSet()) { it.target }
    val isEmpty get() = effects.isEmpty()

    /** How long step [step]'s effects take, one run of anything that repeats until the next click. */
    fun stepLengthMs(step: Int): Long = effects.filter { it.step == step }.maxOfOrNull { it.endMs } ?: 0L

    /** Does something in step [step] keep going until the next click? */
    fun loops(step: Int): Boolean = effects.any { e -> e.step == step && e.behaviors.any { it.timing.repeat.isInfinite() } }

    /**
     * How [target] looks [t] ms into step [step]: effects of earlier steps have finished,
     * this step's are under way, later ones have not begun (an element that a later effect brings
     * in is still hidden).
     */
    fun look(target: AnimTarget, step: Int, t: Long, place: Placement): ElementLook {
        val mine = effects.filter { it.target == target }
        if (mine.isEmpty()) return ElementLook()
        var look = ElementLook(visible = !mine.first().brings)
        for (e in mine) {
            if (e.step > step) break
            val time = if (e.step < step) Long.MAX_VALUE / 4 else t
            for (b in e.behaviors.sortedBy { it.timing.startMs }) look = apply(look, b, time, place)
        }
        return look
    }

    private fun apply(l: ElementLook, b: AnimBehavior, t: Long, place: Placement): ElementLook {
        val p = b.timing.progress(t) ?: return l
        val running = t < b.timing.endMs || b.timing.repeat.isInfinite()
        return when (b) {
            is AnimBehavior.Visibility -> l.copy(visible = b.visible)
            is AnimBehavior.Filter -> {
                if (!running) l.copy(reveal = null)
                else {
                    val shown = if (b.entering) p else 1f - p
                    if (b.filter.startsWith("fade")) l.copy(alpha = l.alpha * shown) else l.copy(reveal = Reveal(b.filter, shown))
                }
            }
            is AnimBehavior.Property -> {
                val v = valueAt(b.keys, p, place) ?: return l
                when (b.name) {
                    "ppt_x" -> l.copy(dx = l.dx + (v - place.x))
                    "ppt_y" -> l.copy(dy = l.dy + (v - place.y))
                    "ppt_w" -> l.copy(sx = l.sx * if (place.w > 0f) v / place.w else 1f)
                    "ppt_h" -> l.copy(sy = l.sy * if (place.h > 0f) v / place.h else 1f)
                    "style.rotation", "r" -> l.copy(rotation = l.rotation + v)
                    "style.opacity" -> l.copy(alpha = l.alpha * v.coerceIn(0f, 1f))
                    else -> l
                }
            }
            is AnimBehavior.Scale -> l.copy(sx = l.sx * (b.fromX + (b.toX - b.fromX) * p), sy = l.sy * (b.fromY + (b.toY - b.fromY) * p))
            is AnimBehavior.Rotate -> l.copy(rotation = l.rotation + b.byDegrees * p)
            is AnimBehavior.Motion -> {
                val (mx, my) = along(b.points, p)
                l.copy(dx = l.dx + mx, dy = l.dy + my)
            }
        }
    }

    private fun valueAt(keys: List<Pair<Float, Formula>>, p: Float, place: Placement): Float? {
        if (keys.isEmpty()) return null
        val vars = mapOf("ppt_x" to place.x, "ppt_y" to place.y, "ppt_w" to place.w, "ppt_h" to place.h, "$" to p)
        if (keys.size == 1 || p <= keys.first().first) return keys.first().second.eval(vars)
        for (i in 1 until keys.size) {
            val (t1, f1) = keys[i]
            if (p <= t1) {
                val (t0, f0) = keys[i - 1]
                val a = f0.eval(vars); val b = f1.eval(vars)
                val k = if (t1 > t0) (p - t0) / (t1 - t0) else 1f
                return a + (b - a) * k
            }
        }
        return keys.last().second.eval(vars)
    }

    private fun along(points: List<Pair<Float, Float>>, p: Float): Pair<Float, Float> {
        if (points.isEmpty()) return 0f to 0f
        if (points.size == 1) return points[0]
        val f = p.coerceIn(0f, 1f) * (points.size - 1)
        val i = f.toInt().coerceAtMost(points.size - 2)
        val k = f - i
        val (x0, y0) = points[i]; val (x1, y1) = points[i + 1]
        return (x0 + (x1 - x0) * k) to (y0 + (y1 - y0) * k)
    }

    companion object {
        val Empty = SlideTimeline(null, emptyList())

        private fun warn(what: String, e: Throwable) {
            runCatching { android.util.Log.w("PaperSlides", "cannot read $what", e) }
        }

        /** Reads a slide's p:transition and p:timing (its root element, p:sld). */
        fun read(root: Node?): SlideTimeline {
            if (root == null) return Empty
            val transition = runCatching { readTransition(root) }.onFailure { warn("transition", it) }.getOrNull()
            val effects = runCatching { readTiming(root) }.onFailure { warn("timing", it) }.getOrDefault(emptyList())
            return SlideTimeline(transition, effects)
        }

        // ---------------- transition ----------------

        private fun readTransition(root: Node): SlideTransition? {
            // PowerPoint 2010+ writes newer transitions in mc:AlternateContent, with a plain
            // fallback; the newer choice is taken when it is there.
            val tr = root.kid("transition")
                ?: root.kids().firstOrNull { it.localName == "AlternateContent" }?.let { ac ->
                    ac.kid("Choice")?.kid("transition") ?: ac.kid("Fallback")?.kid("transition")
                }
                ?: return null
            val effect = tr.kids().firstOrNull { it.localName != "sndAc" && it.localName != "extLst" }
            val kind = effect?.localName ?: "cut"
            val option = effect?.let { e -> listOf("dir", "orient", "pattern", "thruBlk", "spokes").firstNotNullOfOrNull { e.attr(it) } }
            val dur = attrByLocal(tr, "dur")?.toLongOrNull() ?: when (tr.attr("spd")) {
                "slow" -> 1000L
                "med" -> 750L
                else -> 500L
            }
            return SlideTransition(
                kind = kind, option = option, durationMs = if (kind == "cut") 0L else dur,
                advanceAfterMs = tr.attr("advTm")?.toLongOrNull(),
                advanceOnClick = tr.attr("advClick") != "0",
            )
        }

        private fun attrByLocal(e: Element, local: String): String? {
            val a = e.attributes ?: return null
            for (i in 0 until a.length) {
                val n = a.item(i)
                val name = n.localName ?: n.nodeName.substringAfter(':')
                if (name == local) return n.nodeValue
            }
            return null
        }

        // ---------------- timing ----------------

        private fun readTiming(root: Node): List<AnimEffect> {
            val rootTn = root.kid("timing")?.kid("tnLst")?.kid("par")?.kid("cTn") ?: return emptyList()
            val mainSeq = rootTn.kid("childTnLst")?.kids()
                ?.firstOrNull { it.localName == "seq" && it.kid("cTn")?.attr("nodeType") == "mainSeq" }
                ?: return emptyList()
            val groups = mainSeq.kid("cTn")?.kid("childTnLst")?.kids()?.filter { it.localName == "par" } ?: return emptyList()
            val out = ArrayList<AnimEffect>()
            var clicks = 0
            for (group in groups) {
                val groupTn = group.kid("cTn") ?: continue
                val subs = groupTn.kid("childTnLst")?.kids()?.filter { it.localName == "par" }.orEmpty()
                val firstNode = subs.firstNotNullOfOrNull { s -> s.kid("cTn")?.kid("childTnLst")?.kids()?.firstOrNull { it.localName == "par" }?.kid("cTn")?.attr("nodeType") }
                val step = if (firstNode == "clickEffect" || (firstNode == null && clicks > 0)) ++clicks else clicks
                for (sub in subs) {
                    val subTn = sub.kid("cTn") ?: continue
                    val subDelay = delayOf(subTn)
                    for (fx in subTn.kid("childTnLst")?.kids()?.filter { it.localName == "par" }.orEmpty()) {
                        val fxTn = fx.kid("cTn") ?: continue
                        readEffect(fxTn, step, subDelay + delayOf(fxTn))?.let { out += it }
                    }
                }
            }
            return out
        }

        private fun delayOf(cTn: Element): Long =
            cTn.kid("stCondLst")?.kids()?.firstNotNullOfOrNull { it.attr("delay")?.toLongOrNull() } ?: 0L

        private fun readEffect(fxTn: Element, step: Int, start: Long): AnimEffect? {
            val kind = when (fxTn.attr("presetClass")) {
                "entr" -> EffectClass.Entrance
                "exit" -> EffectClass.Exit
                "emph" -> EffectClass.Emphasis
                "path" -> EffectClass.Path
                else -> EffectClass.Other
            }
            val outerAccel = (fxTn.attr("accel")?.toFloatOrNull() ?: 0f) / 100000f
            val outerDecel = (fxTn.attr("decel")?.toFloatOrNull() ?: 0f) / 100000f
            var target: AnimTarget? = null
            val behaviors = ArrayList<AnimBehavior>()
            for (b in fxTn.kid("childTnLst")?.kids().orEmpty()) {
                val cBhvr = b.kid("cBhvr") ?: continue
                val tn = cBhvr.kid("cTn")
                val timing = AnimTiming(
                    startMs = start + (tn?.let { delayOf(it) } ?: 0L),
                    durMs = tn?.attr("dur")?.toLongOrNull() ?: if (b.localName == "set") 0L else 500L,
                    accel = (tn?.attr("accel")?.toFloatOrNull()?.div(100000f)) ?: outerAccel,
                    decel = (tn?.attr("decel")?.toFloatOrNull()?.div(100000f)) ?: outerDecel,
                    autoReverse = tn?.attr("autoRev") == "1" || tn?.attr("autoRev") == "true",
                    repeat = when (val r = tn?.attr("repeatCount")) { null -> 1f; "indefinite" -> Float.POSITIVE_INFINITY; else -> (r.toFloatOrNull() ?: 1000f) / 1000f },
                )
                if (target == null) target = targetOf(cBhvr)
                val attrName = cBhvr.kid("attrNameLst")?.kids()?.firstOrNull()?.textOf()?.trim()
                when (b.localName) {
                    "set" -> if (attrName == "style.visibility") {
                        val v = b.kid("to")?.kid("strVal")?.attr("val")
                        behaviors += AnimBehavior.Visibility(timing, v != "hidden")
                    }
                    "animEffect" -> {
                        val filter = b.attr("filter") ?: "fade"
                        val tr = b.attr("transition") ?: "in"
                        if (tr != "none") behaviors += AnimBehavior.Filter(timing, filter, tr == "in")
                    }
                    "anim" -> if (attrName != null) {
                        val keys = b.kid("tavLst")?.kids()?.mapNotNull { tav ->
                            val tm = (tav.attr("tm")?.toFloatOrNull() ?: 0f) / 100000f
                            val v = tav.kid("val") ?: return@mapNotNull null
                            val text = v.kid("strVal")?.attr("val") ?: v.kid("fltVal")?.attr("val") ?: v.kid("intVal")?.attr("val") ?: return@mapNotNull null
                            runCatching { tm to Formula.parse(text) }.getOrNull()
                        }.orEmpty().ifEmpty {
                            // from/to/by without key times.
                            val from = b.attr("from"); val to = b.attr("to"); val by = b.attr("by")
                            val own = "#$attrName"
                            listOfNotNull(
                                runCatching { 0f to Formula.parse(from ?: own) }.getOrNull(),
                                runCatching { 1f to Formula.parse(to ?: if (by != null) "$own+($by)" else own) }.getOrNull(),
                            )
                        }
                        if (keys.isNotEmpty()) behaviors += AnimBehavior.Property(timing, attrName, keys)
                    }
                    "animScale" -> {
                        fun pt(name: String) = b.kid(name)?.let { (it.attr("x")?.toFloatOrNull() ?: 100000f) / 100000f to (it.attr("y")?.toFloatOrNull() ?: 100000f) / 100000f }
                        val by = pt("by"); val from = pt("from"); val to = pt("to")
                        val f = from ?: (1f to 1f)
                        val t = to ?: by?.let { (f.first * it.first) to (f.second * it.second) } ?: (1f to 1f)
                        behaviors += AnimBehavior.Scale(timing, f.first, f.second, t.first, t.second)
                    }
                    "animRot" -> {
                        val by = b.attr("by")?.toFloatOrNull()
                            ?: run { val from = b.attr("from")?.toFloatOrNull() ?: 0f; val to = b.attr("to")?.toFloatOrNull() ?: from; to - from }
                        behaviors += AnimBehavior.Rotate(timing, by / 60000f)
                    }
                    "animMotion" -> b.attr("path")?.let { path -> behaviors += AnimBehavior.Motion(timing, pathPoints(path)) }
                }
            }
            val t = target ?: return null
            if (behaviors.isEmpty()) return null
            return AnimEffect(t, step, kind, fxTn.attr("presetID")?.toIntOrNull() ?: 0, behaviors)
        }

        private fun targetOf(cBhvr: Element): AnimTarget? {
            val sp = cBhvr.kid("tgtEl")?.kid("spTgt") ?: return null
            val id = sp.attr("spid")?.toIntOrNull() ?: return null
            val para = sp.kid("txEl")?.kid("pRg")?.attr("st")?.toIntOrNull() ?: -1
            return AnimTarget(id, para)
        }

        /** A motion path ("M 0 0 L 0.25 0.33 C … E") as points evenly spaced along it. */
        internal fun pathPoints(d: String): List<Pair<Float, Float>> {
            val tokens = Regex("[A-Za-z]|-?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?").findAll(d).map { it.value }.toList()
            val raw = ArrayList<Pair<Float, Float>>()
            var i = 0; var cmd = 'M'; var cx = 0f; var cy = 0f; var startX = 0f; var startY = 0f
            fun num(): Float = tokens.getOrNull(i++)?.toFloatOrNull() ?: 0f
            fun isNum(k: Int) = tokens.getOrNull(k)?.let { it[0].isDigit() || it[0] == '-' || it[0] == '.' } == true
            while (i < tokens.size) {
                if (!isNum(i)) { cmd = tokens[i++][0] }
                val rel = cmd.isLowerCase()
                when (cmd.uppercaseChar()) {
                    'M', 'L' -> {
                        if (!isNum(i)) continue
                        var x = num(); var y = num(); if (rel) { x += cx; y += cy }
                        cx = x; cy = y
                        if (cmd.uppercaseChar() == 'M') { startX = x; startY = y }
                        raw += x to y
                    }
                    'C' -> {
                        if (!isNum(i)) continue
                        var x1 = num(); var y1 = num(); var x2 = num(); var y2 = num(); var x = num(); var y = num()
                        if (rel) { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy }
                        for (k in 1..16) {
                            val t = k / 16f; val u = 1 - t
                            raw += (u * u * u * cx + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x) to
                                (u * u * u * cy + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y)
                        }
                        cx = x; cy = y
                    }
                    'Z' -> { raw += startX to startY; cx = startX; cy = startY }
                    else -> { /* E ends the path */ if (cmd.uppercaseChar() == 'E') break }
                }
            }
            if (raw.size < 2) return raw.ifEmpty { listOf(0f to 0f) }
            // Even spacing by length, so motion keeps a steady pace along curves and corners.
            val lens = FloatArray(raw.size)
            for (k in 1 until raw.size) {
                val dx = raw[k].first - raw[k - 1].first; val dy = raw[k].second - raw[k - 1].second
                lens[k] = lens[k - 1] + sqrt(dx * dx + dy * dy)
            }
            val total = lens.last()
            if (total <= 0f) return listOf(raw.first())
            val n = 48
            return (0..n).map { s ->
                val want = total * s / n
                var k = 1
                while (k < raw.size - 1 && lens[k] < want) k++
                val seg = (lens[k] - lens[k - 1]).takeIf { it > 0f } ?: 1f
                val f = ((want - lens[k - 1]) / seg).coerceIn(0f, 1f)
                (raw[k - 1].first + (raw[k].first - raw[k - 1].first) * f) to (raw[k - 1].second + (raw[k].second - raw[k - 1].second) * f)
            }
        }
    }
}

/**
 * A value as PowerPoint writes it in an animation: a number, or a formula of the element's own
 * place ("#ppt_x", "1+#ppt_h/2", "sin(pi*$)") — + − × ÷ ^, brackets, sin cos tan asin acos atan
 * sqrt abs ln exp min max rand, pi and e.
 */
class Formula private constructor(private val root: (Map<String, Float>) -> Float) {
    fun eval(vars: Map<String, Float>): Float = root(vars).let { if (it.isNaN()) 0f else it }

    companion object {
        fun parse(text: String): Formula = Parser(text.trim()).run { val f = expr(); end(); Formula(f) }
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun end() { ws(); require(i >= s.length) { "trailing input in $s" } }
        fun expr(): (Map<String, Float>) -> Float {
            var left = term()
            while (true) {
                ws()
                val c = s.getOrNull(i) ?: break
                if (c != '+' && c != '-') break
                i++
                val l = left; val r = term()
                left = if (c == '+') ({ v -> l(v) + r(v) }) else ({ v -> l(v) - r(v) })
            }
            return left
        }
        fun term(): (Map<String, Float>) -> Float {
            var left = power()
            while (true) {
                ws()
                val c = s.getOrNull(i) ?: break
                if (c != '*' && c != '/') break
                i++
                val l = left; val r = power()
                left = if (c == '*') ({ v -> l(v) * r(v) }) else ({ v -> r(v).let { d -> if (d == 0f) 0f else l(v) / d } })
            }
            return left
        }
        fun power(): (Map<String, Float>) -> Float {
            val base = unary()
            ws()
            if (s.getOrNull(i) == '^') { i++; val e = power(); return { v -> Math.pow(base(v).toDouble(), e(v).toDouble()).toFloat() } }
            return base
        }
        fun unary(): (Map<String, Float>) -> Float {
            ws()
            if (s.getOrNull(i) == '-') { i++; val u = unary(); return { v -> -u(v) } }
            if (s.getOrNull(i) == '+') { i++; return unary() }
            return atom()
        }
        fun atom(): (Map<String, Float>) -> Float {
            ws()
            val c = s.getOrNull(i) ?: error("unexpected end in $s")
            if (c == '(') { i++; val e = expr(); ws(); require(s.getOrNull(i) == ')'); i++; return e }
            if (c.isDigit() || c == '.') {
                val st = i
                while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                if (i < s.length && (s[i] == 'e' || s[i] == 'E') && i + 1 < s.length && (s[i + 1].isDigit() || s[i + 1] == '-' || s[i + 1] == '+')) {
                    i += 2; while (i < s.length && s[i].isDigit()) i++
                }
                val n = s.substring(st, i).toFloat()
                return { n }
            }
            if (c == '$') { i++; return { v -> v["$"] ?: 0f } }
            if (c == '#' || c.isLetter() || c == '_') {
                if (c == '#') i++
                val st = i
                while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '.')) i++
                val name = s.substring(st, i).lowercase()
                ws()
                if (s.getOrNull(i) == '(') {
                    i++
                    val args = ArrayList<(Map<String, Float>) -> Float>()
                    ws()
                    if (s.getOrNull(i) != ')') {
                        args += expr(); ws()
                        while (s.getOrNull(i) == ',') { i++; args += expr(); ws() }
                    }
                    require(s.getOrNull(i) == ')'); i++
                    val a = args.getOrElse(0) { { 0f } }; val b = args.getOrElse(1) { { 0f } }
                    return when (name) {
                        "sin" -> { v -> sin(a(v)) }
                        "cos" -> { v -> cos(a(v)) }
                        "tan" -> { v -> kotlin.math.tan(a(v)) }
                        "asin" -> { v -> kotlin.math.asin(a(v)) }
                        "acos" -> { v -> kotlin.math.acos(a(v)) }
                        "atan" -> { v -> kotlin.math.atan(a(v)) }
                        "sqrt" -> { v -> sqrt(a(v)) }
                        "abs" -> { v -> abs(a(v)) }
                        "ln" -> { v -> kotlin.math.ln(a(v)) }
                        "exp" -> { v -> kotlin.math.exp(a(v)) }
                        "min" -> { v -> min(a(v), b(v)) }
                        "max" -> { v -> max(a(v), b(v)) }
                        // Random effects play the same each time: a fixed fraction of the range.
                        "rand" -> { v -> a(v) * 0.5f }
                        else -> { v -> a(v) }
                    }
                }
                return when (name) {
                    "pi" -> { { PI.toFloat() } }
                    "e" -> { { kotlin.math.E.toFloat() } }
                    else -> { v -> v[name] ?: 0f }
                }
            }
            error("unexpected '$c' in $s")
        }
    }
}
