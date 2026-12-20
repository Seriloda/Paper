package com.paper.core.design

import com.paper.core.design.component.GlassModel
import com.paper.core.design.component.GlassModel.Material
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The Kotlin port of the Liquid Glass optical model reproduces the specification's golden data
 * (liquid-glass-vectors.json, generated from spec/reference.mjs) within 1e-4, as the port guide
 * requires of every platform.
 */
class GlassModelTest {

    private val v: Map<String, Any?> by lazy {
        @Suppress("UNCHECKED_CAST")
        Json(javaClass.classLoader!!.getResource("liquid-glass-vectors.json")!!.readText()).parse() as Map<String, Any?>
    }

    @Suppress("UNCHECKED_CAST") private fun Any?.obj() = this as Map<String, Any?>
    @Suppress("UNCHECKED_CAST") private fun Any?.list() = this as List<Any?>
    private fun Any?.f() = (this as Number).toFloat()
    private fun Any?.floats() = list().map { it.f() }.toFloatArray()
    private fun Any?.b() = this as Boolean
    private fun radius(r: Any?) = if (r is String) -1f else r.f()
    private fun material(m: Any?) = if (m == "regular") Material.Regular else Material.Clear

    private fun close(expected: Float, actual: Float, what: String, tol: Float = 1e-4f) =
        assertTrue("$what: expected $expected, got $actual", abs(expected - actual) <= tol * maxOf(1f, abs(expected)))

    private fun close(expected: FloatArray, actual: FloatArray, what: String, tol: Float = 1e-4f) {
        assertEquals("$what size", expected.size, actual.size)
        for (i in expected.indices) close(expected[i], actual[i], "$what[$i]", tol)
    }

    @Test fun shape() {
        for (c in v["shapeParams"].list().map { it.obj() }) {
            val p = GlassModel.shapeParams(c["width"].f(), c["height"].f(), radius(c["radius"]))
            close(c["extent"].f(), p.extent, "extent $c"); close(c["exponent"].f(), p.exponent, "exponent $c")
        }
        var n = 0
        for (c in v["shapeField"].list().map { it.obj() }) {
            val w = c["width"].f(); val h = c["height"].f()
            val p = GlassModel.shapeParams(w, h, radius(c["radius"]))
            val f = GlassModel.shapeField(c["x"].f(), c["y"].f(), w, h, p.extent, p.exponent)
            close(c["distance"].f(), f.distance, "distance $c"); close(c["nx"].f(), f.nx, "nx $c"); close(c["ny"].f(), f.ny, "ny $c")
            n++
        }
        assertEquals(640, n)
        val o = v["outline"].obj()
        val pts = GlassModel.shapeOutline(o["width"].f(), o["height"].f(), radius(o["radius"]), (o["segments"] as Number).toInt())
        val want = o["points"].list().map { it.floats() }
        assertEquals(want.size, pts.size)
        want.forEachIndexed { i, p -> close(p[0], pts[i].first, "outline x$i"); close(p[1], pts[i].second, "outline y$i") }
    }

    @Test fun refraction() {
        for (c in v["edgeProfile"].list().map { it.obj() }) close(c["value"].f(), GlassModel.edgeProfile(c["distance"].f()), "edge $c")
        for (c in v["defaultRefraction"].list().map { it.obj() }) close(c["value"].f(), GlassModel.defaultRefraction(c["width"].f(), c["height"].f()), "default $c")
        for (c in v["refractionOffset"].list().map { it.obj() }) {
            val (dx, dy) = GlassModel.refractionOffset(c["distance"].f(), c["nx"].f(), c["ny"].f(), c["refraction"].f())
            close(c["dx"].f(), dx, "dx $c"); close(c["dy"].f(), dy, "dy $c")
        }
    }

    @Test fun materials() {
        for (c in v["tone"].list().map { it.obj() }) {
            val x = c["v"].f()
            close(c["clearLight"].f(), GlassModel.clearTone(x, false), "clearLight")
            close(c["clearDark"].f(), GlassModel.clearTone(x, true), "clearDark")
            close(c["clearDarkNested"].f(), GlassModel.clearTone(x, true, true), "clearDarkNested")
            close(c["regularLight"].f(), GlassModel.regularTone(x, false), "regularLight")
            close(c["regularDark"].f(), GlassModel.regularTone(x, true), "regularDark")
        }
        for (c in v["materialColor"].list().map { it.obj() })
            close(c["value"].floats(), GlassModel.materialColor(c["color"].floats(), material(c["material"]), c["dark"].b()), "material $c")
        for (c in v["tintColor"].list().map { it.obj() })
            close(c["value"].floats(), GlassModel.tintColor(c["color"].floats(), c["tint"].floats(), material(c["material"])), "tint $c")
        for (c in v["frostColor"].list().map { it.obj() })
            close(c["value"].floats(), GlassModel.frostColor(c["frost"].floats(), c["fill"].floats(), c["dark"].b()), "frost $c")
    }

    @Test fun legibility() {
        val l = v["legibility"].obj()
        close(l["menuAmount"].f(), GlassModel.MENU_LEGIBILITY, "amount")
        close(l["backing"].obj()["light"].floats(), GlassModel.legibilityBacking(false), "backing light")
        close(l["backing"].obj()["dark"].floats(), GlassModel.legibilityBacking(true), "backing dark")
        close(l["destructive"].obj()["light"].floats(), GlassModel.menuDestructive(false), "destructive light")
        close(l["destructive"].obj()["dark"].floats(), GlassModel.menuDestructive(true), "destructive dark")
        for (c in l["cases"].list().map { it.obj() })
            close(c["value"].floats(), GlassModel.legibilityColor(c["color"].floats(), c["dark"].b(), c["amount"].f()), "legibility $c")
        for (c in l["menuForeground"].list().map { it.obj() })
            close(c["value"].floats(), GlassModel.menuForeground(c["tint"]?.floats(), material(c["material"]), c["dark"].b()), "menuForeground $c")
    }

    @Test fun rimLight() {
        var n = 0
        for (c in v["rimOverlay"].list().map { it.obj() }) {
            val got = GlassModel.rimOverlay(c["distance"].f(), c["nx"].f(), c["ny"].f(), c["dark"].b(), c["pixel"].f(), c["tint"]?.floats())
            close(c["value"].floats(), got, "rim $c"); n++
        }
        assertEquals(328, n)
    }

    @Test fun glassPixels() {
        // Backdrop: rgb = (sat(0.5 + px/400), sat(0.5 + py/400), 0.6), alpha 1, px/py from the centre.
        fun backdrop(x: Float, y: Float) = floatArrayOf(GlassModel.sat(0.5f + x / 400f), GlassModel.sat(0.5f + y / 400f), 0.6f, 1f)
        val cases = v["glassPixel"].obj()["cases"].list().map { it.obj() }
        for (c in cases) {
            val x = c["x"].f(); val y = c["y"].f()
            val got = GlassModel.glassPixel(
                x, y, c["width"].f(), c["height"].f(), radius(c["radius"]),
                material = material(c["material"]), dark = c["dark"].b(), refraction = c["refraction"].f(),
                tint = c["tint"]?.floats(), pixel = c["pixel"].f(), legibility = (c["legibility"] ?: 0).f(),
                sample = { dx, dy -> backdrop(x + dx, y + dy) }, base = backdrop(x, y),
            )
            close(c["value"].floats(), got, "glassPixel $c")
        }
        assertEquals(63, cases.size)
    }

    @Test fun motion() {
        val springs = mapOf("press" to GlassModel.PRESS, "release" to GlassModel.RELEASE, "glow" to GlassModel.GLOW,
            "morph" to GlassModel.MORPH, "layout" to GlassModel.LAYOUT, "track" to GlassModel.TRACK)
        for ((name, spring) in springs) {
            val c = v["springs"].obj()[name].obj()
            val dt = c["dt"].f(); val every = (c["sampleEvery"] as Number).toInt()
            var s = GlassModel.SpringState(c["from"].f(), 0f, c["to"].f())
            for ((i, want) in c["values"].list().withIndex()) {
                repeat(every) { s = GlassModel.springStep(s, spring, dt) }
                close(want.f(), s.value, "$name step $i", 2e-4f)
            }
        }
        for (c in v["rubberBand"].list().map { it.obj() }) close(c["value"].f(), GlassModel.rubberBand(c["offset"].f(), c["limit"].f()), "rubber $c")
        for (c in v["stretchLimit"].list().map { it.obj() }) close(c["value"].f(), GlassModel.stretchLimit(c["width"].f(), c["height"].f()), "limit $c")
        for (c in v["pressScale"].list().map { it.obj() }) {
            val (sx, sy) = GlassModel.pressScale(c["width"].f(), c["height"].f(), c["press"].f(), c["tx"].f(), c["ty"].f(), c["vx"].f(), c["vy"].f(), c["reduced"].b())
            close(c["sx"].f(), sx, "sx $c"); close(c["sy"].f(), sy, "sy $c")
        }
        for (c in v["glow"].list().map { it.obj() }) {
            close(c["radius"].f(), GlassModel.glowRadius(c["width"].f(), c["height"].f()), "glow radius")
            close(c["alpha"].f(), GlassModel.glowAlpha(c["dark"].b()), "glow alpha")
        }
        val p = v["progressive"].obj()
        p["blurForLevelsAt20"].floats().forEachIndexed { i, b -> close(b, GlassModel.progressiveLevelBlur(i, 20f), "level $i") }
        for (w in p["weights"].list().map { it.obj() })
            w["weights"].floats().forEachIndexed { i, x -> close(x, GlassModel.progressiveWeight(i, w["u"].f()), "weight u=${w["u"]} $i") }
    }

    /** A small JSON reader (Android's org.json is a stub in JVM tests). */
    private class Json(private val s: String) {
        private var i = 0
        fun parse(): Any? { val r = value(); return r }
        private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun value(): Any? {
            ws()
            return when (val ch = s[i]) {
                '{' -> { i++; val m = LinkedHashMap<String, Any?>(); ws(); if (s[i] == '}') { i++; return m }
                    while (true) { ws(); val k = str(); ws(); i++ /* : */; m[k] = value(); ws(); if (s[i++] == '}') break }; m }
                '[' -> { i++; val l = ArrayList<Any?>(); ws(); if (s[i] == ']') { i++; return l }
                    while (true) { l += value(); ws(); if (s[i++] == ']') break }; l }
                '"' -> str()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> { val st = i; while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++; require(i > st) { "bad json at $st: $ch" }; s.substring(st, i).toDouble() }
            }
        }
        private fun str(): String {
            i++ // opening quote
            val b = StringBuilder()
            while (s[i] != '"') {
                if (s[i] == '\\') { i++; b.append(when (s[i]) { 'n' -> '\n'; 't' -> '\t'; 'u' -> { val c = s.substring(i + 1, i + 5).toInt(16).toChar(); i += 4; c }; else -> s[i] }) }
                else b.append(s[i])
                i++
            }
            i++
            return b.toString()
        }
    }
}
