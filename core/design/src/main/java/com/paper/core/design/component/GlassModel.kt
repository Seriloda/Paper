package com.paper.core.design.component

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The Liquid Glass optical model on the CPU: a line-by-line port of Liquid Glass Engineering's
 * spec/reference.mjs (MIT, itself a port of Glass HQ liquid-glass; see assets/licenses/
 * liquid-glass-NOTICE.md). The AGSL shader in LiquidGlass.kt evaluates the same functions per
 * pixel; GlassModelTest checks this file against the specification's golden vectors.json.
 *
 * Units are dp. Colours are sRGB gamma-encoded channels in 0–1, unpremultiplied unless a name says
 * otherwise. Coordinates inside a surface are measured from its centre, y down.
 */
object GlassModel {
    /** Depth of the refracting bevel inside the outline. */
    const val BEVEL = 20f
    /** Default optical travel at the outline. */
    const val DEFAULT_REFRACTION = 60f
    /** Continuous corners reach this far along each edge, relative to the radius. */
    const val CONTINUOUS_EXTENT = 1.528f
    /** Superellipse exponent of a continuous corner (2 is a circular arc). */
    const val CONTINUOUS_EXPONENT = 3.26f
    /** Menu panels mix their glass toward a solid backing by this much. */
    const val MENU_LEGIBILITY = 0.6f
    const val MENU_HIGHLIGHT = 0.08f
    /** Regular glass: the frost blur and the wide fill blur (σ, dp). */
    const val FROST_SIGMA = 7.33f
    fun fillSigma(dark: Boolean) = if (dark) 21.8f else 23f

    fun sat(x: Float) = x.coerceIn(0f, 1f)
    fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun smoothstep(e0: Float, e1: Float, x: Float): Float { val t = sat((x - e0) / (e1 - e0)); return t * t * (3 - 2 * t) }

    enum class Material { Clear, Regular }

    // ---------------- shape ----------------

    /** Corner extent along each edge and superellipse exponent. [radius] < 0 means capsule/circle. */
    data class ShapeParams(val extent: Float, val exponent: Float)

    fun shapeParams(width: Float, height: Float, radius: Float): ShapeParams {
        val half = max(0f, min(width, height) / 2f)
        if (radius < 0f) return ShapeParams(half, 2f)
        val raw = CONTINUOUS_EXTENT * radius
        val extent = min(raw, half)
        val t = if (half > 0f) smoothstep(0.75f, 1f, raw / half) else 1f
        return ShapeParams(extent, mix(CONTINUOUS_EXPONENT, 2f, t))
    }

    /** Signed distance (negative inside) and outward unit normal. */
    data class Field(val distance: Float, val nx: Float, val ny: Float)

    fun shapeField(x: Float, y: Float, width: Float, height: Float, extent: Float, exponent: Float): Field {
        val sx = if (x < 0f) -1f else 1f
        val sy = if (y < 0f) -1f else 1f
        val qx = abs(x) - (width / 2f - extent)
        val qy = abs(y) - (height / 2f - extent)
        if (qx > 0f && qy > 0f) {
            val n = exponent.toDouble()
            // Normalised by the larger component, as the shader does, so pow never overflows.
            val k = max(qx, qy).toDouble()
            val m = (k * ((qx / k).pow(n) + (qy / k).pow(n)).pow(1.0 / n)).toFloat()
            if (m < 1e-6f) return Field(-extent, sx * 0.70710678f, sy * 0.70710678f)
            val gx = (qx / m).toDouble().pow(n - 1).toFloat()
            val gy = (qy / m).toDouble().pow(n - 1).toFloat()
            val g = hypot(gx, gy)
            return Field((m - extent) / g, sx * gx / g, sy * gy / g)
        }
        if (qx > qy) return Field(qx - extent, sx, 0f)
        return Field(qy - extent, 0f, sy)
    }

    /** Outline polygon clockwise from the top edge's start; [segments] points per corner. */
    fun shapeOutline(width: Float, height: Float, radius: Float, segments: Int = 24): List<Pair<Float, Float>> {
        val (e, n) = shapeParams(width, height, radius)
        val out = ArrayList<Pair<Float, Float>>(4 * (segments + 1))
        val corners = arrayOf(
            floatArrayOf(width - e, e, (-PI / 2).toFloat(), 0f),
            floatArrayOf(width - e, height - e, 0f, (PI / 2).toFloat()),
            floatArrayOf(e, height - e, (PI / 2).toFloat(), PI.toFloat()),
            floatArrayOf(e, e, PI.toFloat(), (3 * PI / 2).toFloat()),
        )
        for ((cx, cy, a0, a1) in corners.map { listOf(it[0], it[1], it[2], it[3]) }) {
            for (i in 0..segments) {
                val a = a0 + (a1 - a0) * i / segments
                val c = cos(a.toDouble()); val s = sin(a.toDouble())
                val px = e * sign(c).toFloat() * abs(c).pow(2.0 / n).toFloat()
                val py = e * sign(s).toFloat() * abs(s).pow(2.0 / n).toFloat()
                out += (cx + px) to (cy + py)
            }
        }
        return out
    }

    // ---------------- refraction ----------------

    /** Displacement weight: 1 on the outline, falling to 0 [bevel] inside. */
    fun edgeProfile(distance: Float, bevel: Float = BEVEL): Float {
        val depth = sat(-distance / bevel)
        return 1f - sat(sqrt((2f - depth) * depth))
    }

    /** The refraction a surface uses when it sets none, measured on its resting size. */
    fun defaultRefraction(width: Float, height: Float): Float = min(DEFAULT_REFRACTION, 0.75f * max(0f, min(width, height)))

    fun refractionOffset(distance: Float, nx: Float, ny: Float, refraction: Float = DEFAULT_REFRACTION): Pair<Float, Float> {
        val e = edgeProfile(distance)
        return (-nx * e * refraction) to (-ny * e * refraction)
    }

    fun coverage(distance: Float, pixel: Float) = sat(0.5f - distance / pixel)

    // ---------------- colour ----------------

    fun luma(r: Float, g: Float, b: Float) = 0.213f * r + 0.715f * g + 0.072f * b

    fun saturate(c: FloatArray, s: Float): FloatArray {
        val (r, g, b) = Triple(c[0], c[1], c[2])
        return floatArrayOf(
            sat((0.213f + 0.787f * s) * r + (0.715f - 0.715f * s) * g + (0.072f - 0.072f * s) * b),
            sat((0.213f - 0.213f * s) * r + (0.715f + 0.285f * s) * g + (0.072f - 0.072f * s) * b),
            sat((0.213f - 0.213f * s) * r + (0.715f - 0.715f * s) * g + (0.072f + 0.928f * s) * b),
        )
    }

    fun clearTone(v: Float, dark: Boolean, nested: Boolean = false): Float {
        val lift = if (dark) 0.15f else 0.18f
        val rolloff = if (dark) 0.2f else 0f
        val inv = 1f - v
        val tone = v + lift * inv * inv * inv - rolloff * v * v * v
        val veil = if (dark) 0.38f * v + 0.2f else 0.78f * v + 0.26f
        val weight = if (dark) 0.14f else 0.06f
        val layer = if (dark && nested) 0.08f * inv else 0f
        return sat((1f - weight) * tone + weight * veil + layer)
    }

    fun regularTone(v: Float, dark: Boolean): Float {
        val a = if (dark) 0.105f else 0.36f
        val b = if (dark) 0.83f else 0.67f
        val q = if (dark) -0.2091f else -0.1113f
        val w = if (dark) 0.9f else 0.8f
        return sat(w * (a + b * v + q * v * v) + (1f - w) * v)
    }

    fun materialColor(c: FloatArray, material: Material, dark: Boolean, nested: Boolean = false): FloatArray =
        if (material == Material.Regular) saturate(FloatArray(3) { regularTone(c[it], dark) }, if (dark) 1.0648f else 1.1031f)
        else FloatArray(3) { clearTone(c[it], dark, nested) }

    fun tintBody(material: Material) = if (material == Material.Regular) 0.78f else 0.68f

    fun tintColor(c: FloatArray, tint: FloatArray, material: Material): FloatArray {
        val body = tintBody(material)
        val l = luma(c[0], c[1], c[2])
        return FloatArray(3) { sat(tint[it] * (body + (1f - body) * l)) }
    }

    fun relativeLuminance(c: FloatArray): Float {
        fun lin(x: Float) = if (x <= 0.04045f) x / 12.92f else ((x + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        return 0.2126f * lin(c[0]) + 0.7152f * lin(c[1]) + 0.0722f * lin(c[2])
    }

    private val INK = floatArrayOf(17 / 255f, 17 / 255f, 19 / 255f)
    private val WHITE = floatArrayOf(1f, 1f, 1f)

    /** Foreground on tinted glass: white or #111113, whichever contrasts more. */
    fun tintForeground(tint: FloatArray, material: Material): FloatArray {
        val pass = tintBody(material) + (1f - tintBody(material)) * 0.5f
        val glass = relativeLuminance(FloatArray(3) { tint[it] * pass })
        return if ((glass + 0.05f) / (relativeLuminance(INK) + 0.05f) > 1.05f / (glass + 0.05f)) INK else WHITE
    }

    fun legibilityBacking(dark: Boolean) =
        if (dark) floatArrayOf(0x1c / 255f, 0x1c / 255f, 0x1e / 255f) else floatArrayOf(0xf5 / 255f, 0xf5 / 255f, 0xf7 / 255f)

    fun legibilityColor(c: FloatArray, dark: Boolean, amount: Float): FloatArray {
        val back = legibilityBacking(dark)
        return FloatArray(3) { c[it] + (back[it] - c[it]) * amount }
    }

    fun menuDestructive(dark: Boolean) =
        if (dark) floatArrayOf(0xff / 255f, 0xee / 255f, 0xed / 255f) else floatArrayOf(0x56 / 255f, 0x0d / 255f, 0x0a / 255f)

    fun menuForeground(tint: FloatArray?, material: Material, dark: Boolean, legibility: Float = MENU_LEGIBILITY): FloatArray {
        if (tint == null) return if (dark) WHITE else INK
        val pass = tintBody(material) + (1f - tintBody(material)) * 0.5f
        val glass = relativeLuminance(legibilityColor(FloatArray(3) { tint[it] * pass }, dark, legibility))
        return if ((glass + 0.05f) / (relativeLuminance(INK) + 0.05f) > 1.05f / (glass + 0.05f)) INK else WHITE
    }

    fun frostColor(frost: FloatArray, fill: FloatArray, dark: Boolean): FloatArray {
        val opacity = if (dark) 0.65f else 0.34f
        return FloatArray(3) {
            val blended = if (dark) min(frost[it], fill[it]) else max(frost[it], fill[it])
            opacity * blended + (1f - opacity) * frost[it]
        }
    }

    // ---------------- rim light ----------------

    /** Premultiplied rim overlay: specular top and bottom, a soft inner glow, shaded sides. */
    fun rimOverlay(d: Float, nx: Float, ny: Float, dark: Boolean, pixel: Float, tint: FloatArray? = null): FloatArray {
        val aa = max(pixel, 1e-6f)
        val k = if (dark) 1f else 0f
        val cover = sat(0.5f - d / aa)
        val spread = 1.08f
        val directional = sat((abs(ny) - cos(spread)) / (1f - cos(spread))).toDouble().pow(1.25).toFloat()
        val diffuseDir = sat((abs(ny) - cos(spread * 0.65f)) / (1f - cos(spread * 0.65f))).toDouble().pow(1.25).toFloat()
        val stroke = sat((d + 0.9f) / aa + 0.5f) * sat(0.5f - d / aa)
        var specular = directional * stroke
        specular /= 1f + 0.5f * (1f - specular)
        val inner = 1f - sat(-d / 4.5f)
        val diffuse = diffuseDir * 0.18f * inner * inner * cover
        val highlight = sat(specular * mix(1f, 0.82f, k) + diffuse * mix(1f, 0.4f, k))
        val adjusted = d - 0.5f
        val falloff = 1f - sat(-adjusted / 0.5f)
        val ramp = mix(if (falloff > 0f) 1f else 0f, falloff, 0.75f)
        val outline = ramp * sat((adjusted + 0.5f) / aa + 0.5f) * sat(-adjusted / aa + 0.5f)
        val cs = cos(0.98f)
        val w1 = sat((nx - cs) / (1f - cs)) * outline
        val w2 = sat((-nx - cs) / (1f - cs)) * outline
        val shade = (w1 / (1f + 0.4f * (1f - w1)) + w2 / (1f + 0.4f * (1f - w2))) * mix(0.48f, 0.6f, k)
        val alpha = highlight + shade * (1f - highlight)
        if (tint != null) return floatArrayOf(highlight * (0.45f + 0.55f * tint[0]), highlight * (0.45f + 0.55f * tint[1]), highlight * (0.45f + 0.55f * tint[2]), alpha)
        val light = mix(1f, 0.82f, k) * highlight
        return floatArrayOf(light, light, light, alpha)
    }

    /**
     * One glass pixel, premultiplied. [sample] gives the backdrop (unpremultiplied rgba) at an
     * offset from the pixel; [base] is the unrefracted backdrop there, premultiplied.
     */
    fun glassPixel(
        x: Float, y: Float, width: Float, height: Float, radius: Float,
        material: Material = Material.Clear, dark: Boolean = false, refraction: Float = DEFAULT_REFRACTION,
        tint: FloatArray? = null, pixel: Float = 1f / 3f, nested: Boolean = false, legibility: Float = 0f,
        sample: (Float, Float) -> FloatArray, base: FloatArray,
    ): FloatArray {
        val (extent, exponent) = shapeParams(width, height, radius)
        val f = shapeField(x, y, width, height, extent, exponent)
        val cover = coverage(f.distance, pixel)
        val (dx, dy) = refractionOffset(f.distance, f.nx, f.ny, refraction)
        val src = sample(dx, dy)
        var rgb = materialColor(src, material, dark, nested)
        var a = src[3]
        if (tint != null) {
            rgb = tintColor(rgb, tint, material)
            a = tintBody(material) + (1f - tintBody(material)) * a
        }
        if (legibility > 0f) rgb = legibilityColor(rgb, dark, legibility)
        val ga = a * cover
        val glass = floatArrayOf(rgb[0] * ga, rgb[1] * ga, rgb[2] * ga, ga).mapIndexed { i, g -> g + base[i] * (1f - ga) }
        val rim = rimOverlay(f.distance, f.nx, f.ny, dark, pixel, tint)
        return FloatArray(4) { rim[it] + glass[it] * (1f - rim[3]) }
    }

    // ---------------- motion ----------------

    /** A spring as a perceptual duration (s) and bounce in (−1, 1). */
    data class Spring(val duration: Float, val bounce: Float) {
        val stiffness: Float get() = (2 * PI / duration).pow(2).toFloat()
        val damping: Float get() = if (bounce >= 0f) (4 * PI * (1 - bounce) / duration).toFloat() else (4 * PI / (duration * (1 + bounce))).toFloat()
        /** Compose's damping ratio for this spring: ζ = damping / (2√stiffness). */
        val dampingRatio: Float get() = damping / (2f * sqrt(stiffness))
    }

    val PRESS = Spring(0.24f, 0.2f)
    val RELEASE = Spring(0.5f, 0.42f)
    val GLOW = Spring(0.42f, 0f)
    val MORPH = Spring(0.42f, 0.18f)
    val LAYOUT = Spring(0.4f, 0.16f)
    val TRACK = Spring(0.18f, 0f)
    /** The switch's measured spring (COMPONENTS.md: response 0.47, damping 0.7). */
    val SWITCH = Spring(0.47f, 0.3f)

    data class SpringState(val value: Float, val velocity: Float, val target: Float)

    /** Advances a damped spring by [dt] seconds in closed form. */
    fun springStep(state: SpringState, spring: Spring, dt: Float): SpringState {
        val (value, velocity, target) = state
        if ((value == target && velocity == 0f) || dt <= 0f) return state
        val omega = sqrt(spring.stiffness.toDouble())
        val zeta = spring.damping / (2 * omega)
        val x0 = (value - target).toDouble(); val v0 = velocity.toDouble(); val t = dt.toDouble()
        val x: Double; val v: Double
        if (zeta < 1) {
            val wd = omega * sqrt(1 - zeta * zeta)
            val decay = exp(-zeta * omega * t)
            val a = x0; val b = (v0 + zeta * omega * x0) / wd
            val c = cos(wd * t); val s = sin(wd * t)
            x = decay * (a * c + b * s)
            v = decay * ((b * wd - zeta * omega * a) * c - (a * wd + zeta * omega * b) * s)
        } else if (zeta == 1.0) {
            val decay = exp(-omega * t); val b = v0 + omega * x0
            x = decay * (x0 + b * t); v = decay * (b - omega * (x0 + b * t))
        } else {
            val root = omega * sqrt(zeta * zeta - 1)
            val r1 = -zeta * omega + root; val r2 = -zeta * omega - root
            val c2 = (v0 - r1 * x0) / (r2 - r1); val c1 = x0 - c2
            val e1 = exp(r1 * t); val e2 = exp(r2 * t)
            x = c1 * e1 + c2 * e2; v = c1 * r1 * e1 + c2 * r2 * e2
        }
        val scale = max(1.0, max(abs(target.toDouble()), abs(x0)))
        if (abs(x) < 1e-4 * scale && abs(v) < 1e-3 * scale) return SpringState(target, 0f, target)
        return SpringState((target + x).toFloat(), v.toFloat(), target)
    }

    /** iOS-style rubber band: follows a short drag, then resists. */
    fun rubberBand(offset: Float, limit: Float, coefficient: Float = 0.55f): Float {
        if (limit <= 0f) return 0f
        val m = abs(offset)
        return sign(offset) * limit * (1f - 1f / (m * coefficient / limit + 1f))
    }

    /** How far a held surface may stretch toward the pointer before resisting. */
    fun stretchLimit(width: Float, height: Float): Float {
        val size = max(width, height)
        return if (size <= 72f) 4f + 0.15f * size else min(10f, 3f + 0.04f * size)
    }

    /** Press and drag response; volume is preserved (stretching one axis narrows the other). */
    fun pressScale(width: Float, height: Float, press: Float, tx: Float = 0f, ty: Float = 0f, vx: Float = 0f, vy: Float = 0f, reduced: Boolean = false): Pair<Float, Float> {
        if (reduced) return 1f to 1f
        val size = max(width, height)
        val grow = min(0.16f, 8f / size) * press
        val cap = if (size <= 72f) 0.2f else 0.12f
        val ex = min(cap, 0.5f * abs(tx) / width + 0.00007f * abs(vx))
        val ey = min(cap, 0.5f * abs(ty) / height + 0.00007f * abs(vy))
        return ((1 + grow) * (1 + ex) / sqrt(1 + ey)) to ((1 + grow) * (1 + ey) / sqrt(1 + ex))
    }

    /** Light under the finger: radius (dp) and peak alpha. */
    fun glowRadius(width: Float, height: Float) = (max(width, height) * 0.9f).coerceIn(36f, 180f)
    fun glowAlpha(dark: Boolean) = if (dark) 0.16f else 0.3f

    // ---------------- progressive blur ----------------

    const val PROGRESSIVE_LEVELS = 6
    fun progressiveLevelBlur(level: Int, blur: Float) = blur * (level.toFloat() / PROGRESSIVE_LEVELS).pow(2)
    fun progressiveWeight(level: Int, u: Float): Float {
        val s = sat(u); val e = s * s * (3 - 2 * s)
        return max(0f, 1f - abs(PROGRESSIVE_LEVELS * e - level))
    }
}
