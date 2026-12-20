package com.paper.core.design.component

import com.paper.core.common.tr
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.paper.core.design.theme.PaperColors
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/*
 * Liquid Glass that bends what is behind it — Android's own way of drawing glisse's glass.
 *
 * glisse (0kzh/glisse) bends the backdrop with an SVG displacement filter where Chromium lets a
 * filter read the live backdrop (refraction.ts refractsBackdrop), and over pictures it draws the
 * glass's whole face with one WebGL shader (optics.ts). Paper is not a web page: there is no
 * WebView, no SVG filter and no backdrop-filter to lean on. The shader is ported here to AGSL and
 * fed the backdrop that Haze already records every frame (HazeState.contentLayer), so each piece
 * of glass shows what is under it:
 *
 * - bent through the bevel: a point x of the bevel's width in from the rim shows what is
 *   bend·(1 − √((2 − x)·x)) further in, straight in from the rim and turned round the corners;
 * - split into colours: seven readings along the bend, red weighted outward, blue inward
 *   (dispersion 0.6: red bends 12 % further than blue);
 * - frosted (glisse regular 16 px, clear 0.5 px), saturated ×1.5 and tinted;
 * - lit at the rim: a fine line and a soft glow, brightest facing the light from the upper left
 *   and, less, its echo from the lower right.
 *
 * Three tiers, picked by a GPU self-test at start (GlassRefraction):
 * 1. Live: the shader runs as a RenderEffect over the live backdrop layer (phones, API 33+).
 * 2. Snapshot: the GPU runs AGSL in a paint but no RenderEffect at all (BlueStacks): the backdrop
 *    under each piece of glass is rendered to a hardware buffer each frame and drawn through the
 *    same shader, the way glisse draws glass over a video — frame by frame.
 * 3. None: no AGSL (API < 33) or the shader does not run: Haze's frost and tint, and Settings says
 *    the glass does not bend. Nothing pretends.
 */

/**
 * Optics of one piece of glass: the Liquid Glass model (GlassModel, the specification's
 * OPTICS.md) — a 20 dp bevel that refracts the backdrop inward, the Clear or frosted Regular
 * material, optional tint and legibility backing, and the rim light — plus three extensions the
 * thumbs use (dispersion, an axis weighting, a fill laid under or over what the glass shows).
 */
@Immutable
data class GlassOptics(
    val material: GlassModel.Material,
    val dark: Boolean,
    /** Shown instead when the glass cannot be drawn this frame (no backdrop recorded yet). */
    val fallback: Color,
    /** Optical travel at the rim, dp; null = the size-based default (min(60, 0.75 × shorter side)). Negative reads outward. */
    val refraction: Dp? = null,
    /** Depth of the bevel, dp (BEVEL 20). */
    val bevel: Dp = GlassModel.BEVEL.dp,
    /** If set, the bevel is at most this share of the shorter side, and [refractionShare] is relative to it. */
    val bevelShare: Float? = null,
    /** Refraction as a multiple of the bevel (used with [bevelShare]); overrides [refraction]. */
    val refractionShare: Float? = null,
    /** Coloured glass (one prominent control per view); null = untinted. */
    val tint: Color? = null,
    /** Mix toward the solid backing (#F5F5F7 / #1C1C1E): 0.6 on menus and text-heavy panels, else 0. */
    val legibility: Float = 0f,
    /** Strength of the rim light, 0–1. */
    val rim: Float = 1f,
    /** How much of the material's tone the glass applies, 0–1 (thumbs at rest show what is under them untouched). */
    val strength: Float = 1f,
    /** Colour split along the refraction (a Paper extension; 0 in the specification). */
    val dispersion: Float = 0f,
    /** Magnification of what is shown. */
    val zoom: Float = 1f,
    /** Weight of the refraction across (left and right ends) and down (top and bottom). */
    val axisX: Float = 1f,
    val axisY: Float = 1f,
    /** A fill beneath what the glass shows (a thumb's own colour, outside the backdrop). */
    val under: Color = Color.Transparent,
    /** A veil over what the glass shows, before the material (a white thumb turning clear). */
    val veil: Color = Color.Transparent,
    val nested: Boolean = false,
    /**
     * What lies around a lens beyond its recorded backdrop (a tab bar's body, its outline and the
     * page outside it), so a lens taller than its bar shows the bar's edge bent into its rim.
     */
    val scene: GlassScene? = null,
    /** Multiplies the size-based default refraction (Paper bends further than the specification). */
    val bend: Float = 1f,
) {
    val frost: Dp get() = if (material == GlassModel.Material.Regular) GlassModel.FROST_SIGMA.dp else 0.dp

    companion object {
        /**
         * A thumb you drag (switches, segmented controls, the tab bar selection). The
         * specification lifts a thumb into Clear glass while it is pressed; Paper keeps it as the
         * user asked: at rest and while only held it shows what is under it sharp, and only while
         * it is dragged ([dragging] towards 1) do its left and right ends read outward — what lies
         * just past them squeezed in and split into colours — with the top and bottom bent slightly.
         * [lifted] (0–1, pressed or dragged) brings in the Clear material and the rim light.
         */
        fun thumb(
            c: PaperColors, dragging: Float, lifted: Float = dragging, under: Color = Color.Transparent,
            veil: Color = Color.Transparent, dispersion: Float = 3.6f, bevelShare: Float = 0.45f,
            /** Outward reading (× bevel) once lifted, before any drag: 0 keeps a held thumb sharp. */
            bendLift: Float = 0f,
            /** Outward reading (× bevel) while dragged. */
            bendDrag: Float = THUMB_SHARE,
            /** Magnification once lifted, and its extra while dragged. */
            zoomLift: Float = 0f,
            axisY: Float = 0.2f,
            scene: GlassScene? = null,
        ): GlassOptics {
            val k = dragging.coerceIn(0f, 1f)
            val l = max(lifted.coerceIn(0f, 1f), k)
            return GlassOptics(
                material = GlassModel.Material.Clear,
                dark = c.isDark,
                fallback = if (under.alpha > 0f) under else veil,
                bevel = 28.dp,
                bevelShare = bevelShare,
                refractionShare = -max(bendLift * l, bendDrag * k),
                rim = l,
                strength = l,
                dispersion = dispersion,
                zoom = 1f + zoomLift * l + 0.06f * k,
                axisX = 1f,
                axisY = axisY,
                under = under,
                veil = veil,
                scene = scene,
            )
        }

        /**
         * Regular glass for bars, toolbars and the tab bar; [strong] for text-heavy floating panels
         * (toasts, find bars), which take the menu's legibility backing; [clear] for Clear glass over
         * pictures and colour.
         */
        fun of(c: PaperColors, strong: Boolean = false, clear: Boolean = false, tint: Color? = null): GlassOptics = GlassOptics(
            material = if (clear) GlassModel.Material.Clear else GlassModel.Material.Regular,
            dark = c.isDark,
            fallback = if (strong) c.glassStrong else c.glass,
            tint = tint,
            legibility = if (strong && !clear) GlassModel.MENU_LEGIBILITY else 0f,
        )

        /** How far a dragged thumb reads outward, as a multiple of its bevel. */
        const val THUMB_SHARE = 1.8f
    }
}
/**
 * The surroundings of a lens, in px from the lens's top left: a rounded [rect] filled with [fill]
 * and outlined with [edge] (its alpha is the line's strength) on a [page]. [amount] (0–1) fades it
 * in over the lens's own [GlassOptics.under] colour.
 */
@Immutable
data class GlassScene(
    val rect: androidx.compose.ui.geometry.Rect,
    val radius: Float,
    val fill: Color,
    val page: Color,
    val edge: Color,
    val hairline: Float,
    val amount: Float,
)

/**
 * Whether glass bends its backdrop on this device, and how. Set at start by a self-test that
 * renders a striped picture through the shader on the GPU and checks that its rim really moved.
 */
object GlassRefraction {
    enum class Status { Checking, Live, Snapshot, Unsupported, Failed }

    var status by mutableStateOf(if (Build.VERSION.SDK_INT >= 33) Status.Checking else Status.Unsupported)
        private set

    /** What the self-test measured, in words, for the settings page. */
    var detail by mutableStateOf(
        if (Build.VERSION.SDK_INT >= 33) tr("正在检测…") else tr("Android %s（API %s）没有 AGSL RuntimeShader，需 Android 13 及以上", Build.VERSION.RELEASE, Build.VERSION.SDK_INT),
    )
        private set

    /** Glass bends what is behind it (live or frame by frame). */
    val active: Boolean get() = status == Status.Live || status == Status.Snapshot

    private val started = AtomicBoolean(false)
    private const val TAG = "PaperGlass"

    /** Runs the self-test once per process; [force] runs it again. */
    fun ensureChecked(context: Context, force: Boolean = false) {
        if (Build.VERSION.SDK_INT < 33) {
            Log.i(TAG, "selftest skipped: api=${Build.VERSION.SDK_INT}")
            return
        }
        if (!force && !started.compareAndSet(false, true)) return
        val prefs = context.applicationContext.getSharedPreferences("paper_glass", Context.MODE_PRIVATE)
        val key = Build.FINGERPRINT
        if (!force && status == Status.Checking) {
            // Last launch's answer on this same system build, so the glass does not change material
            // a moment after the app opens; the test still runs again below.
            prefs.getString(key, null)?.let { saved -> runCatching { status = Status.valueOf(saved) } }
        }
        val main = Handler(Looper.getMainLooper())
        thread(name = "paper-glass-selftest", isDaemon = true) {
            val result = runCatching { GlassSelfTest.run() }
                .getOrElse { SelfTestResult(Status.Failed, tr("自检出错：%s %s", it.javaClass.simpleName, it.message.orEmpty())) }
            Log.i(TAG, "selftest mode=${result.mode} ${result.log} api=${Build.VERSION.SDK_INT} device=${Build.MANUFACTURER} ${Build.MODEL} hw=${Build.HARDWARE}")
            main.post {
                status = result.mode
                detail = result.words
                prefs.edit().clear().putString(key, result.mode.name).apply()
            }
        }
    }
}

/** Off for a subtree (the settings page's before/after comparison). */
val LocalGlassBends = staticCompositionLocalOf { true }

internal class SelfTestResult(val mode: GlassRefraction.Status, val words: String, val log: String = words)

/**
 * The AGSL translation of the specification's liquid-glass.glsl (lgShapeField, lgEdgeProfile,
 * lgClearTone, lgRegularTone, lgFrostColor, lgTintColor, lgLegibility, lgRimOverlay, lgCompose),
 * plus Paper's thumb extensions (dispersion, axis, under, veil, strength). Geometry arrives in
 * pixels and is measured in dp inside, as the model is.
 */
@RequiresApi(33)
internal object GlassShader {
    const val SOURCE = """
uniform shader content;
uniform float2 size;
uniform float2 offset;
uniform float2 shape;
uniform float px;
uniform float refraction;
uniform float bevel;
uniform float split;
uniform float zoom;
uniform float2 axis;
uniform float4 under;
uniform float4 veil;
uniform float soft;
uniform float regular;
uniform float dark;
uniform float fill;
uniform float4 tint;
uniform float legibility;
uniform float rim;
uniform float strength;
uniform float nested;
uniform float4 sceneRect;
uniform float4 sceneParam;
uniform float4 sceneFill;
uniform float4 scenePage;
uniform float4 sceneEdge;

float sat(float x) { return clamp(x, 0.0, 1.0); }

// Signed distance (negative inside, dp) and outward normal of the continuous-corner outline.
float3 field(float2 p, float2 sz, float e, float n) {
    float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
    float2 q = abs(p) - (sz * 0.5 - e);
    if (q.x > 0.0 && q.y > 0.0) {
        float k = max(q.x, q.y);
        float2 u = q / k;
        float m = k * pow(pow(u.x, n) + pow(u.y, n), 1.0 / n);
        if (m < 1e-6) return float3(-e, s * 0.70710678);
        float2 g = pow(q / m, float2(n - 1.0));
        float gl = length(g);
        return float3((m - e) / gl, s * g / gl);
    }
    if (q.x > q.y) return float3(q.x - e, s.x, 0.0);
    return float3(q.y - e, 0.0, s.y);
}

// What is under the glass at a point (premultiplied). Where the frost is not done beforehand
// (frame-by-frame glass), nine readings [soft] apart, weighted as a Gaussian, soften it here.
float4 seen(float2 p) {
    float2 q = p + offset;
    if (soft < 0.5) {
        return float4(content.eval(q));
    }
    float4 s = float4(content.eval(q)) * 4.0;
    s += (float4(content.eval(q + float2(soft, 0.0))) + float4(content.eval(q - float2(soft, 0.0))) +
          float4(content.eval(q + float2(0.0, soft))) + float4(content.eval(q - float2(0.0, soft)))) * 2.0;
    s += float4(content.eval(q + float2(soft, soft))) + float4(content.eval(q - float2(soft, soft))) +
         float4(content.eval(q + float2(soft, -soft))) + float4(content.eval(q + float2(-soft, soft)));
    return s / 16.0;
}

// The wide fill blur of Regular glass (sigma 23 / 21.8 dp), approximated from the frosted backdrop
// by a centre and two rings of eight, weighted as a Gaussian of the remaining spread.
float4 wide(float2 p) {
    float4 s = float4(content.eval(p + offset));
    float w = 1.0;
    for (int i = 0; i < 8; i++) {
        float a = float(i) * 0.785398;
        float2 d = float2(cos(a), sin(a));
        s += float4(content.eval(p + offset + d * fill * 0.9)) * 0.667;
        s += float4(content.eval(p + offset + d * fill * 1.9)) * 0.164;
        w += 0.667 + 0.164;
    }
    return s / w;
}

// The surroundings of a lens where nothing was recorded: the bar's body, its hairline outline, its
// shadow falling on the page, and the page (sceneParam: corner radius, amount, hairline, shadow).
float4 sceneAt(float2 p) {
    float2 c = (sceneRect.xy + sceneRect.zw) * 0.5;
    float2 hs = (sceneRect.zw - sceneRect.xy) * 0.5;
    float r = min(sceneParam.x, min(hs.x, hs.y));
    float2 q = abs(p - c) - (hs - r);
    float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
    float3 col = d < 0.0 ? sceneFill.rgb : scenePage.rgb;
    if (d > 0.0) col *= 1.0 - 0.07 * exp(-d / (sceneParam.z * 10.0)) * sat((p.y - c.y + hs.y * 0.3) / hs.y + 0.5);
    float line = sat(1.0 - abs(d + sceneParam.z * 0.5) / sceneParam.z);
    col = mix(col, sceneEdge.rgb, line * sceneEdge.a);
    return float4(col, 1.0);
}

// What the glass shows at a point: the recorded backdrop over the lens's own colour or, fading in,
// its surroundings.
float4 look(float2 p) {
    float4 s = seen(p);
    float4 u = under;
    if (sceneParam.y > 0.0) {
        u = mix(under, sceneAt(p), sceneParam.y);
    }
    return s + u * (1.0 - s.a);
}

float3 clearTone(float3 v) {
    float lift = mix(0.18, 0.15, dark);
    float rolloff = mix(0.0, 0.2, dark);
    float3 inv = 1.0 - v;
    float3 tone = v + lift * inv * inv * inv - rolloff * v * v * v;
    float3 veilc = mix(0.78 * v + 0.26, 0.38 * v + 0.2, dark);
    float weight = mix(0.06, 0.14, dark);
    return clamp((1.0 - weight) * tone + weight * veilc + dark * nested * 0.08 * inv, 0.0, 1.0);
}

float3 saturateColor(float3 c, float s) {
    return clamp(float3(
        (0.213 + 0.787 * s) * c.r + (0.715 - 0.715 * s) * c.g + (0.072 - 0.072 * s) * c.b,
        (0.213 - 0.213 * s) * c.r + (0.715 + 0.285 * s) * c.g + (0.072 - 0.072 * s) * c.b,
        (0.213 - 0.213 * s) * c.r + (0.715 - 0.715 * s) * c.g + (0.072 + 0.928 * s) * c.b), 0.0, 1.0);
}

float3 regularTone(float3 v) {
    float3 abq = mix(float3(0.36, 0.67, -0.1113), float3(0.105, 0.83, -0.2091), dark);
    float weight = mix(0.8, 0.9, dark);
    float3 toned = clamp(weight * (abq.x + abq.y * v + abq.z * v * v) + (1.0 - weight) * v, 0.0, 1.0);
    return saturateColor(toned, mix(1.1031, 1.0648, dark));
}

float4 rimOverlay(float d, float2 n, float pixel) {
    float aa = max(pixel, 1e-6);
    float cover = sat(0.5 - d / aa);
    float directional = pow(sat((abs(n.y) - cos(1.08)) / (1.0 - cos(1.08))), 1.25);
    float diffuseDir = pow(sat((abs(n.y) - cos(0.702)) / (1.0 - cos(0.702))), 1.25);
    float stroke = sat((d + 0.9) / aa + 0.5) * sat(0.5 - d / aa);
    float specular = directional * stroke;
    specular = specular / (1.0 + 0.5 * (1.0 - specular));
    float inner = 1.0 - sat(-d / 4.5);
    float diffuse = diffuseDir * 0.18 * inner * inner * cover;
    float highlight = sat(specular * mix(1.0, 0.82, dark) + diffuse * mix(1.0, 0.4, dark));
    float adjusted = d - 0.5;
    float falloff = 1.0 - sat(-adjusted / 0.5);
    float ramp = mix(falloff > 0.0 ? 1.0 : 0.0, falloff, 0.75);
    float outline = ramp * sat((adjusted + 0.5) / aa + 0.5) * sat(-adjusted / aa + 0.5);
    float2 w = clamp((float2(n.x, -n.x) - cos(0.98)) / (1.0 - cos(0.98)), 0.0, 1.0) * outline;
    float2 shaded = w / (1.0 + 0.4 * (1.0 - w));
    float shade = (shaded.x + shaded.y) * mix(0.48, 0.6, dark);
    float alpha = highlight + shade * (1.0 - highlight);
    float3 light = tint.a > 0.5 ? highlight * (0.45 + 0.55 * tint.rgb) : float3(mix(1.0, 0.82, dark) * highlight);
    return float4(light, alpha);
}

half4 main(float2 coord) {
    float2 pt = coord - offset;
    float2 p = (pt - size * 0.5) / px;
    float3 f = field(p, size / px, shape.x / px, shape.y);
    float d = f.x;
    if (d > 1.5) {
        return half4(0.0);
    }
    float pixel = 1.0 / px;
    float cover = sat(0.5 - d / pixel);

    // Refraction: the rim shows the backdrop from further in (or, negative, from just outside).
    float depth = sat(-d / bevel);
    float edge = 1.0 - sat(sqrt((2.0 - depth) * depth));
    float2 pv = -f.yz * edge * refraction * axis * px;
    float2 at = size * 0.5 + (pt - size * 0.5) / zoom + pv;
    // Colours split along the bar only: the ends of a dragged lens fringe, its top and bottom
    // (where a bar's outline shows through) stay grey.
    float2 spread = pv * split * float2(1.0, 0.12);

    float4 src;
    if (dot(spread, spread) < 0.04) {
        src = look(at);
    } else {
        float4 a = look(at + spread);
        float4 b = look(at + spread * 0.6667);
        float4 c = look(at + spread * 0.3333);
        float4 m = look(at);
        float4 e = look(at - spread * 0.3333);
        float4 g = look(at - spread * 0.6667);
        float4 h = look(at - spread);
        src = float4(
            (a.r + b.r * 0.6667 + c.r * 0.3333) * 0.5,
            (b.g * 0.3333 + c.g * 0.6667 + m.g + e.g * 0.6667 + g.g * 0.3333) / 3.0,
            (e.b * 0.3333 + g.b * 0.6667 + h.b) * 0.5,
            (a.a + b.a + c.a + m.a + e.a + g.a + h.a) / 7.0
        );
    }
    src = veil + src * (1.0 - veil.a);

    float alpha = src.a;
    float3 col = alpha > 0.0001 ? src.rgb / alpha : float3(0.0);
    float3 toned;
    if (regular > 0.5) {
        float3 frost = col;
        if (fill > 0.0) {
            float4 w4 = wide(at);
            float3 wf = w4.a > 0.0001 ? w4.rgb / w4.a : float3(0.0);
            float3 blended = dark > 0.5 ? min(frost, wf) : max(frost, wf);
            float op = mix(0.34, 0.65, dark);
            frost = op * blended + (1.0 - op) * frost;
        }
        toned = regularTone(frost);
    } else {
        toned = clearTone(col);
    }
    col = mix(col, toned, strength);
    if (tint.a > 0.5) {
        float body = regular > 0.5 ? 0.78 : 0.68;
        col = clamp(tint.rgb * (body + (1.0 - body) * dot(col, float3(0.213, 0.715, 0.072))), 0.0, 1.0);
        alpha = body + (1.0 - body) * alpha;
    }
    col = mix(col, mix(float3(0.960784, 0.960784, 0.968627), float3(0.109804, 0.109804, 0.117647), dark), legibility);

    float ga = alpha * cover;
    float4 glass = float4(col * ga, ga);
    float4 r = rimOverlay(d, f.yz, pixel) * rim;
    return half4(r + glass * (1.0 - r.a));
}
"""

    /** A blur's standard deviation as the radius RenderEffect.createBlurEffect takes (σ = 0.57735·r + 0.5). */
    fun blurRadius(sigmaPx: Float): Float = if (sigmaPx <= 0.5f) 0f else (sigmaPx - 0.5f) / 0.57735f

    /** Everything the shader needs for one piece of glass, in pixels unless named otherwise. */
    data class Setup(
        val w: Float, val h: Float, val margin: Float,
        val extent: Float, val exponent: Float, val density: Float,
        val refractionDp: Float, val bevelDp: Float, val optics: GlassOptics, val fillPx: Float,
    )

    fun configure(shader: RuntimeShader, s: Setup, soft: Float): RuntimeShader {
        val o = s.optics
        shader.setFloatUniform("size", s.w, s.h)
        shader.setFloatUniform("offset", s.margin, s.margin)
        shader.setFloatUniform("shape", s.extent, s.exponent)
        shader.setFloatUniform("px", s.density)
        shader.setFloatUniform("refraction", s.refractionDp)
        shader.setFloatUniform("bevel", max(s.bevelDp, 0.5f))
        shader.setFloatUniform("split", 0.2f * o.dispersion)
        shader.setFloatUniform("zoom", max(o.zoom, 0.25f))
        shader.setFloatUniform("axis", o.axisX, o.axisY)
        fun premul(c: Color) = floatArrayOf(c.red * c.alpha, c.green * c.alpha, c.blue * c.alpha, c.alpha)
        premul(o.under).let { shader.setFloatUniform("under", it[0], it[1], it[2], it[3]) }
        premul(o.veil).let { shader.setFloatUniform("veil", it[0], it[1], it[2], it[3]) }
        shader.setFloatUniform("soft", soft)
        shader.setFloatUniform("regular", if (o.material == GlassModel.Material.Regular) 1f else 0f)
        shader.setFloatUniform("dark", if (o.dark) 1f else 0f)
        shader.setFloatUniform("fill", s.fillPx)
        val t = o.tint
        shader.setFloatUniform("tint", t?.red ?: 0f, t?.green ?: 0f, t?.blue ?: 0f, if (t != null) 1f else 0f)
        shader.setFloatUniform("legibility", o.legibility)
        shader.setFloatUniform("rim", o.rim)
        shader.setFloatUniform("strength", o.strength)
        shader.setFloatUniform("nested", if (o.nested) 1f else 0f)
        val sc = o.scene
        if (sc != null && sc.amount > 0f) {
            shader.setFloatUniform("sceneRect", sc.rect.left, sc.rect.top, sc.rect.right, sc.rect.bottom)
            shader.setFloatUniform("sceneParam", sc.radius, sc.amount.coerceIn(0f, 1f), max(sc.hairline, 0.5f), 0f)
            shader.setFloatUniform("sceneFill", sc.fill.red, sc.fill.green, sc.fill.blue, 1f)
            shader.setFloatUniform("scenePage", sc.page.red, sc.page.green, sc.page.blue, 1f)
            shader.setFloatUniform("sceneEdge", sc.edge.red, sc.edge.green, sc.edge.blue, sc.edge.alpha)
        } else {
            shader.setFloatUniform("sceneRect", 0f, 0f, 0f, 0f)
            shader.setFloatUniform("sceneParam", 0f, 0f, 1f, 0f)
            shader.setFloatUniform("sceneFill", 0f, 0f, 0f, 0f)
            shader.setFloatUniform("scenePage", 0f, 0f, 0f, 0f)
            shader.setFloatUniform("sceneEdge", 0f, 0f, 0f, 0f)
        }
        return shader
    }

    /** The live tier's effect: frost (a blur effect, Regular only) first, then the shader over it. */
    fun effect(s: Setup, frostSigmaPx: Float): RenderEffect {
        val lens = RenderEffect.createRuntimeShaderEffect(configure(RuntimeShader(SOURCE), s, soft = 0f), "content")
        val radiusPx = blurRadius(frostSigmaPx)
        return if (radiusPx < 0.5f) lens
        else RenderEffect.createChainEffect(lens, RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP))
    }

    /** [bitmap] as the shader's backdrop, its pixels [scale] px of the glass's each. */
    fun backdrop(bitmap: Bitmap, scale: Float): BitmapShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        if (scale != 1f) setLocalMatrix(Matrix().apply { setScale(scale, scale) })
        filterMode = BitmapShader.FILTER_MODE_LINEAR
    }
}
/**
 * Renders a striped picture through the glass on the GPU and checks that the rim moved and the
 * middle did not: first as a RenderEffect (the live tier), then as a paint's shader over a copy of
 * the picture (the frame-by-frame tier). A device that ignores either, or draws it blank, fails it.
 */
internal object GlassSelfTest {
    private const val W = 240
    private const val H = 96
    private const val STRIPE = 6
    private const val DEPTH = 28f

    private class Measure(val pass: Boolean, val rim: Float, val mid: Float, val blank: Int) {
        val log get() = "rim=${(rim * 100).toInt()}% mid=${(mid * 100).toInt()}% blank=$blank"
    }

    fun run(): SelfTestResult {
        if (Build.VERSION.SDK_INT < 33) return SelfTestResult(GlassRefraction.Status.Unsupported, tr("需要 Android 13（API 33）"))
        return runApi33()
    }

    private fun pct(v: Float) = "${(v * 100).toInt()}%"

    @RequiresApi(33)
    private fun runApi33(): SelfTestResult {
        val node = RenderNode("paper-glass-selftest")
        node.setPosition(0, 0, W, H)
        val canvas = node.beginRecording(W, H)
        val red = Paint().apply { color = android.graphics.Color.rgb(255, 0, 0) }
        val blue = Paint().apply { color = android.graphics.Color.rgb(0, 0, 255) }
        var x = 0
        while (x < W) {
            canvas.drawRect(x.toFloat(), 0f, (x + STRIPE).toFloat(), H.toFloat(), if ((x / STRIPE) % 2 == 0) red else blue)
            x += STRIPE
        }
        node.endRecording()
        val plain = render(node) ?: return SelfTestResult(GlassRefraction.Status.Failed, tr("GPU 无法离屏渲染（ImageReader 无输出）"))

        // A capsule, one pixel to the dp, whose bevel pulls the stripes in from its ends.
        fun glass(): RuntimeShader = GlassShader.configure(
            RuntimeShader(GlassShader.SOURCE),
            GlassShader.Setup(
                W.toFloat(), H.toFloat(), 0f, extent = H / 2f, exponent = 2f, density = 1f,
                refractionDp = DEPTH, bevelDp = DEPTH, fillPx = 0f,
                optics = GlassOptics(GlassModel.Material.Clear, dark = false, fallback = Color.Transparent, rim = 0f, strength = 0f),
            ),
            soft = 0f,
        )

        // 1. As a RenderEffect over the picture.
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(glass(), "content"))
        val live = render(node)?.let { b -> measure(plain, b).also { b.recycle() } }
        node.setRenderEffect(null)

        // 2. As a paint's shader over a copy of the picture.
        val painted = runCatching {
            val probe = RenderNode("paper-glass-paint")
            probe.setPosition(0, 0, W, H)
            val shader = glass().apply { setInputShader("content", GlassShader.backdrop(plain, 1f)) }
            probe.beginRecording(W, H).drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply { this.shader = shader })
            probe.endRecording()
            render(probe)?.let { b -> measure(plain, b).also { b.recycle() } }
        }.getOrNull()

        val stages = if (live?.pass == true) "" else diagnose(node, plain)
        plain.recycle()
        val log = "live[${live?.log}] paint[${painted?.log}] $stages"
        return when {
            live?.pass == true -> SelfTestResult(
                GlassRefraction.Status.Live,
                tr("通过（实时）：边缘 %s 的像素被透镜弯折，中部 %s 变化", pct(live.rim), pct(live.mid)), log,
            )
            painted?.pass == true -> SelfTestResult(
                GlassRefraction.Status.Snapshot,
                tr("通过（逐帧）：此 GPU 不执行 RenderEffect（%s），但能执行 AGSL 画笔着色器，", stages.substringAfter("words=")) +
                    tr("改为逐帧截取玻璃下方的背景再折射。边缘 %s 的像素被弯折，中部 %s 变化", pct(painted.rim), pct(painted.mid)), log,
            )
            else -> SelfTestResult(
                GlassRefraction.Status.Failed,
                tr("未通过：着色器没有弯折背景（实时 %s，逐帧 %s），已改用模糊+着色", live?.let { pct(it.rim) } ?: tr("无输出"), painted?.let { pct(it.rim) } ?: tr("无输出")), log,
            )
        }
    }

    private fun measure(plain: Bitmap, bent: Bitmap): Measure {
        val y = H / 2
        fun redder(b: Bitmap, px: Int): Int {
            val p = b.getPixel(px, y)
            val r = android.graphics.Color.red(p); val bl = android.graphics.Color.blue(p)
            return when { r > bl + 60 -> 1; bl > r + 60 -> -1; else -> 0 }
        }
        var rim = 0; var rimMoved = 0; var mid = 0; var midMoved = 0; var blank = 0
        for (px in 0 until W) {
            val a = redder(plain, px); val b = redder(bent, px)
            if (android.graphics.Color.alpha(bent.getPixel(px, y)) < 128) blank++
            val inset = min(px, W - 1 - px)
            when {
                inset in 2 until (DEPTH - 4).toInt() -> { rim++; if (a != b) rimMoved++ }
                inset >= DEPTH + 4 -> { mid++; if (a != b) midMoved++ }
            }
        }
        val rimShare = rimMoved.toFloat() / max(rim, 1)
        val midShare = midMoved.toFloat() / max(mid, 1)
        return Measure(rimShare >= 0.25f && midShare <= 0.1f && blank < W / 4, rimShare, midShare, blank)
    }

    /**
     * Which link of the live chain the GPU runs: a blur RenderEffect, a shader effect that only
     * passes its input through, and one that ignores it and paints green.
     */
    @RequiresApi(33)
    private fun diagnose(node: RenderNode, plain: Bitmap): String {
        val y = H / 2
        fun attempt(effect: RenderEffect): Bitmap? = runCatching {
            node.setRenderEffect(effect)
            render(node).also { node.setRenderEffect(null) }
        }.getOrNull()
        fun blankCount(b: Bitmap?) = if (b == null) -1 else (0 until W).count { android.graphics.Color.alpha(b.getPixel(it, y)) < 128 }
        fun changed(b: Bitmap?) = if (b == null) -1 else (0 until W).count { b.getPixel(it, y) != plain.getPixel(it, y) }
        val blurred = attempt(RenderEffect.createBlurEffect(8f, 8f, Shader.TileMode.CLAMP))
        val identity = attempt(RenderEffect.createRuntimeShaderEffect(RuntimeShader("uniform shader content; half4 main(float2 p) { return content.eval(p); }"), "content"))
        val green = attempt(RenderEffect.createRuntimeShaderEffect(RuntimeShader("uniform shader content; half4 main(float2 p) { return half4(0.0, 1.0, 0.0, 1.0); }"), "content"))
        val greenSeen = if (green == null) -1 else (0 until W).count { val p = green.getPixel(it, y); android.graphics.Color.green(p) > 200 && android.graphics.Color.red(p) < 60 }
        val blurBlank = blankCount(blurred); val blurChanged = changed(blurred)
        val idBlank = blankCount(identity)
        listOf(blurred, identity, green).forEach { it?.recycle() }
        val blurWords = when {
            blurBlank > W / 2 -> tr("模糊输出为空")
            blurChanged > W / 4 -> tr("模糊可用")
            else -> tr("模糊未生效")
        }
        val shaderWords = when {
            greenSeen > W / 2 && idBlank < W / 4 -> tr("着色器效果可用")
            greenSeen > W / 2 -> tr("着色器效果读不到背景")
            else -> tr("着色器效果输出为空")
        }
        return tr("blur.blank=%s blur.changed=%s identity.blank=%s green=%s/%s words=%s、%s", blurBlank, blurChanged, idBlank, greenSeen, W, blurWords, shaderWords)
    }

    @RequiresApi(33)
    private fun render(node: RenderNode): Bitmap? {
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        val renderer = HardwareRenderer()
        try {
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val image = reader.acquireNextImage() ?: return null
            image.use { img ->
                val buffer = img.hardwareBuffer ?: return null
                buffer.use { hb ->
                    val wrapped = Bitmap.wrapHardwareBuffer(hb, ColorSpace.get(ColorSpace.Named.SRGB)) ?: return null
                    val copy = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                    wrapped.recycle()
                    return copy
                }
            }
        } finally {
            renderer.destroy()
            reader.close()
        }
    }
}

/**
 * The frame-by-frame tier's backdrop: what lies under one piece of glass, rendered on the GPU into
 * a hardware buffer whenever the glass draws. The last two frames stay held so the one on screen
 * is never drawn over while it is shown.
 */
@RequiresApi(33)
private class BackdropCapture {
    private val node = RenderNode("paper-glass-backdrop")
    private val scope = CanvasDrawScope()
    private var reader: ImageReader? = null
    private var renderer: HardwareRenderer? = null
    private var width = 0
    private var height = 0
    private val held = ArrayDeque<Image>()

    fun capture(w: Int, h: Int, density: Density, block: DrawScope.() -> Unit): Bitmap? {
        if (reader == null || w != width || h != height) {
            release()
            val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 4, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
            reader = r
            renderer = HardwareRenderer().apply { setSurface(r.surface); setContentRoot(node) }
            node.setPosition(0, 0, w, h)
            width = w; height = h
        }
        val canvas = node.beginRecording(w, h)
        canvas.drawColor(android.graphics.Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        scope.draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(canvas), Size(w.toFloat(), h.toFloat()), block)
        node.endRecording()
        renderer!!.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val image = reader!!.acquireLatestImage() ?: return null
        val buffer = image.hardwareBuffer ?: run { image.close(); return null }
        val bitmap = Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB))
        buffer.close()
        held.addLast(image)
        while (held.size > 2) held.removeFirst().close()
        return bitmap
    }

    fun release() {
        held.forEach { it.close() }
        held.clear()
        renderer?.destroy(); renderer = null
        reader?.close(); reader = null
    }
}

/**
 * Draws glass in [shape] that bends what [state]'s source shows under it (see the file comment).
 * Callers check [GlassRefraction.active] first; [glassSurface] does.
 */
/**
 * [live]: what is behind can change while this glass stays put (a list scrolling under a bar),
 * so the frame-by-frame tier keeps capturing it. A control over its own track passes false: its
 * backdrop changes only when the control does, and [epoch] (anything that changes then) redraws it.
 */
fun Modifier.liquidGlass(state: HazeState, shape: Shape, optics: GlassOptics, live: Boolean = true, epoch: Any? = null): Modifier =
    this.then(LiquidGlassElement(state, shape, optics, live, epoch))

private data class LiquidGlassElement(val state: HazeState, val shape: Shape, val optics: GlassOptics, val live: Boolean, val epoch: Any?) : ModifierNodeElement<LiquidGlassNode>() {
    override fun create() = LiquidGlassNode(state, shape, optics, live)
    override fun update(node: LiquidGlassNode) = node.update(state, shape, optics, live)
    override fun InspectorInfo.inspectableProperties() { name = "liquidGlass" }
}

private class LiquidGlassNode(
    var state: HazeState,
    var shape: Shape,
    var optics: GlassOptics,
    var live: Boolean,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
    private var layer: GraphicsLayer? = null
    private var releaseLayer: ((GraphicsLayer) -> Unit)? = null
    private var position = Offset.Unspecified
    private var effectKey: Any? = null
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null
    private var redrawAsked = false
    private val windowAt = IntArray(2)

    // Frame-by-frame tier.
    private var capture: Any? = null // BackdropCapture, typed loosely so the class loads below API 33
    private var snapshotShader: Any? = null // RuntimeShader
    private var snapshotKey: Any? = null
    private val paint = Paint()
    private var ticking: Job? = null

    fun update(state: HazeState, shape: Shape, optics: GlassOptics, live: Boolean) {
        this.state = state; this.shape = shape; this.optics = optics; this.live = live
        if (!live) { ticking?.cancel(); ticking = null }
        invalidateDraw()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        // Where Haze measures its source from: the window's position plus the window's on screen.
        currentValueOf(LocalView).rootView.getLocationOnScreen(windowAt)
        val p = coordinates.positionInWindow() + Offset(windowAt[0].toFloat(), windowAt[1].toFloat())
        if (p != position) {
            position = p
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val mode = GlassRefraction.status
        val source = state.contentLayer
        val sourceAt = state.positionOnScreen // a snapshot read: the glass redraws when the source moves
        val ready = Build.VERSION.SDK_INT >= 33 && source != null && !source.isReleased &&
            position.isSpecified && sourceAt.isSpecified && drawContext.canvas.nativeCanvas.isHardwareAccelerated
        if (!ready) {
            drawRect(optics.fallback)
            drawContent()
            if (source == null) askRedraw()
            return
        }
        if (mode == GlassRefraction.Status.Snapshot) drawFrameByFrame(source!!, sourceAt)
        else {
            ticking?.cancel(); ticking = null
            drawLive(source!!, sourceAt)
        }
        drawContent()
    }

    /** The shape's corner as the model sees it: extent (px) and superellipse exponent. */
    private fun ContentDrawScope.corner(w: Float, h: Float): Pair<Float, Float> {
        val half = min(w, h) / 2f
        val s = shape
        if (s is GlassShape) {
            val p = GlassModel.shapeParams(w, h, if (s.capsule) -1f else s.radius.toPx())
            return p.extent to p.exponent
        }
        return when (val outline = s.createOutline(size, layoutDirection, this)) {
            // A plain rounded corner is a circular arc: the model's exponent 2 at the same radius.
            is Outline.Rounded -> min(outline.roundRect.topLeftCornerRadius.x, half) to 2f
            is Outline.Rectangle -> 0f to 2f
            is Outline.Generic -> half to 2f
        }
    }

    private fun ContentDrawScope.setup(): GlassShader.Setup {
        val w = size.width
        val h = size.height
        val (extent, exponent) = corner(w, h)
        val o = optics
        val minDp = min(w, h) / density
        val bevelDp = o.bevelShare?.let { min(it * minDp, o.bevel.value) } ?: o.bevel.value
        val refractionDp = o.refractionShare?.let { it * bevelDp }
            ?: o.refraction?.value
            ?: (GlassModel.defaultRefraction(w / density, h / density) * o.bend)
        val frostPx = o.frost.toPx()
        val fillPx = if (o.material == GlassModel.Material.Regular) {
            // What remains of the wide blur after the frost: √(σfill² − σfrost²).
            val f = GlassModel.fillSigma(o.dark); val fr = GlassModel.FROST_SIGMA
            kotlin.math.sqrt(f * f - fr * fr) * density
        } else 0f
        // Backdrop needed around the glass: the frost's reach, the fill's outer ring, and for glass
        // that reads outward its whole travel (kept the same while the travel eases in and out).
        val outward = if (o.refractionShare != null) GlassOptics.THUMB_SHARE * (1f + 0.1f * o.dispersion) * bevelDp * density * max(o.axisX, o.axisY) else if (refractionDp < 0f) -refractionDp * density else 0f
        val margin = ceil(max(max(frostPx * 3f, fillPx * 1.9f), outward) + 2f)
        return GlassShader.Setup(w, h, margin, extent, exponent, density, refractionDp, bevelDp, o, fillPx)
    }

    @RequiresApi(33)
    private fun ContentDrawScope.drawLive(source: GraphicsLayer, sourceAt: Offset) {
        val s = setup()
        if (s.w < 1f || s.h < 1f) return
        val l = layer ?: currentValueOf(LocalGraphicsContext).let { gc ->
            gc.createGraphicsLayer().also { layer = it; releaseLayer = gc::releaseGraphicsLayer }
        }
        if (s != effectKey) {
            effect = GlassShader.effect(s, optics.frost.toPx()).asComposeRenderEffect()
            effectKey = s
        }
        // The backdrop as it lies under this glass, with room for the frost on every side.
        val delta = sourceAt - position
        l.record(IntSize(ceil(s.w + 2 * s.margin).toInt(), ceil(s.h + 2 * s.margin).toInt())) {
            translate(delta.x + s.margin, delta.y + s.margin) { drawLayer(source) }
        }
        l.renderEffect = effect
        translate(-s.margin, -s.margin) { drawLayer(l) }
    }

    @RequiresApi(33)
    private fun ContentDrawScope.drawFrameByFrame(source: GraphicsLayer, sourceAt: Offset) {
        val s = setup()
        if (s.w < 1f || s.h < 1f) return
        // The frost is done by reading a smaller picture softly: one pixel for every [scale] px.
        val sigma = optics.frost.toPx()
        val scale = max(1f, sigma / 1.5f)
        val cw = max(1, ceil((s.w + 2 * s.margin) / scale).toInt())
        val ch = max(1, ceil((s.h + 2 * s.margin) / scale).toInt())
        val delta = sourceAt - position
        val cap = (capture as? BackdropCapture) ?: BackdropCapture().also { capture = it }
        val bitmap = runCatching {
            cap.capture(cw, ch, this) {
                scale(1f / scale, 1f / scale, pivot = Offset.Zero) {
                    translate(delta.x + s.margin, delta.y + s.margin) { drawLayer(source) }
                }
            }
        }.getOrNull()
        if (bitmap == null) {
            drawRect(optics.fallback)
        } else {
            val shader = (snapshotShader as? RuntimeShader) ?: RuntimeShader(GlassShader.SOURCE).also { snapshotShader = it }
            val key = s to scale
            if (key != snapshotKey) {
                GlassShader.configure(shader, s, soft = if (scale > 1f) scale else 0f)
                snapshotKey = key
            }
            shader.setInputShader("content", GlassShader.backdrop(bitmap, scale))
            paint.shader = shader
            val canvas = drawContext.canvas.nativeCanvas
            canvas.save()
            canvas.translate(-s.margin, -s.margin)
            canvas.drawRect(0f, 0f, s.w + 2 * s.margin, s.h + 2 * s.margin, paint)
            canvas.restore()
        }
        if (live) keepTicking()
    }
    /** What is behind may change without this glass moving (a list scrolling under a bar). */
    private fun keepTicking() {
        if (ticking?.isActive == true || !isAttached) return
        ticking = coroutineScope.launch {
            while (isActive) {
                withFrameNanos { }
                withFrameNanos { } // every other frame: about 30 a second
                invalidateDraw()
            }
        }
    }

    private fun askRedraw() {
        if (redrawAsked || !isAttached) return
        redrawAsked = true
        coroutineScope.launch {
            withFrameNanos { }
            redrawAsked = false
            invalidateDraw()
        }
    }

    override fun onDetach() {
        layer?.let { l -> releaseLayer?.invoke(l) }
        layer = null
        releaseLayer = null
        effect = null
        effectKey = null
        ticking?.cancel(); ticking = null
        if (Build.VERSION.SDK_INT >= 33) (capture as? BackdropCapture)?.release()
        capture = null
        snapshotShader = null
        snapshotKey = null
        paint.shader = null
    }
}
