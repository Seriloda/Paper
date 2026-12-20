package com.paper.core.design.theme

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import com.paper.core.design.component.HighlightIndication
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.sqrt

enum class ThemeMode { SYSTEM, LIGHT, DARK }

val LocalPaperColors = staticCompositionLocalOf { LightColors }
val LocalPaperA11y = staticCompositionLocalOf { PaperA11y() }

/**
 * Motion. Interactive glass moves on the Liquid Glass springs (OPTICS.md §6: a perceptual
 * duration and bounce, stiffness (2π/duration)², damping ratio 1 − bounce): press, release, glow,
 * morph, layout and track, and the switch's own spring. Sheets keep glisse's settle.
 * Durations and the curve for navigation come from apple-design-skill tokens.md
 * (0.3–0.4 s, cubic-bezier(0.32, 0.72, 0, 1)).
 *
 * Every spec settles at once under Reduce Motion (in-app setting, or the system's
 * "Remove animations"), as glisse's springs do under prefers-reduced-motion.
 */
object Motion {
    /** Set by [PaperTheme]; snapshot state so specs read in composition follow it. */
    var reduced by mutableStateOf(false)
        internal set

    val Curve = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    val OutQuart = CubicBezierEasing(0.25f, 1f, 0.5f, 1f)

    private fun <T> glisse(stiffness: Float, damping: Float, visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = damping / (2f * sqrt(stiffness)), stiffness = stiffness, visibilityThreshold = visibilityThreshold)

    private fun <T> lg(s: com.paper.core.design.component.GlassModel.Spring, visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = s.dampingRatio, stiffness = s.stiffness, visibilityThreshold = visibilityThreshold)

    /** A finger on glass: the material catches it (press 0.24 s, bounce 0.2). */
    fun <T> press(): FiniteAnimationSpec<T> = lg(com.paper.core.design.component.GlassModel.PRESS)
    /** Let go: a gel-like overshoot back to rest (release 0.5 s, bounce 0.42). */
    fun <T> release(): FiniteAnimationSpec<T> = lg(com.paper.core.design.component.GlassModel.RELEASE)
    /** Light settling in and out under the finger (glow 0.42 s, no bounce). */
    fun <T> glow(): FiniteAnimationSpec<T> = lg(com.paper.core.design.component.GlassModel.GLOW)
    /** A selection lens moving between segments or tabs, and following a drag (track 0.18 s). */
    fun <T> select(): FiniteAnimationSpec<T> = lg(com.paper.core.design.component.GlassModel.TRACK)
    /** A surface flowing to a new size: a lens lifting while held (layout 0.4 s, bounce 0.16). */
    fun <T> lift(): FiniteAnimationSpec<T> = lg(com.paper.core.design.component.GlassModel.LAYOUT)
    /** A switch's thumb and colour (response 0.47, damping 0.7). */
    fun <T> toggle(): FiniteAnimationSpec<T> = lg(com.paper.core.design.component.GlassModel.SWITCH)
    /** A sheet settling at a height: critically damped (sheet.tsx SETTLE). */
    fun <T> sheet(): FiniteAnimationSpec<T> = glisse(380f, 39f)
    /** A dialog swelling into place, and shrinking away quicker than it came (dialog.tsx). */
    fun <T> dialogIn(): FiniteAnimationSpec<T> = lg(com.paper.core.design.component.GlassModel.MORPH)
    fun <T> dialogOut(): FiniteAnimationSpec<T> = glisse(900f, 60f)
    /** A menu growing out of its trigger and collapsing back into it (morph 0.42 s, bounce 0.18). */
    fun <T> menu(): FiniteAnimationSpec<T> = lg(com.paper.core.design.component.GlassModel.MORPH)
    fun offsetSheet(): FiniteAnimationSpec<IntOffset> = glisse(380f, 39f, IntOffset(1, 1))
    fun offsetDialog(): FiniteAnimationSpec<IntOffset> = lg(com.paper.core.design.component.GlassModel.MORPH, IntOffset(1, 1))

    /** Screen pushes and pops. */
    fun <T> enter(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(durationMillis = 380, easing = Curve)
    fun <T> exit(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(durationMillis = 300, easing = Curve)
    /** Small state changes (colour, opacity). Kept short: frequent interactions get little motion. */
    fun <T> small(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(durationMillis = 200, easing = OutQuart)
    /** A crossfade, used instead of movement when motion is reduced. */
    fun <T> fade(): FiniteAnimationSpec<T> = tween(durationMillis = if (reduced) 120 else 200)
}

/**
 * Type scale: Apple's iOS Dynamic Type sizes at the default (Large) setting
 * (apple-design-skill tokens.md › Type scale). Body is 17, nothing is below 11.
 * Android cannot redistribute SF Pro, so the platform sans-serif carries it; tracking is left
 * at 0 because the same styles set Chinese.
 */
object PaperType {
    private val base = TextStyle(
        fontFamily = FontFamily.Default,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    /** Large Title 34/41, emphasized (bold). */
    val largeTitle = base.copy(fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em, lineHeight = 41.sp)
    /** Title 2 22/28, emphasized. */
    val title = base.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp)
    /** Title 3 20/25, semibold. */
    val title3 = base.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp)
    val navTitle = base.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
    /** Headline 17/22 semibold. */
    val headline = base.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
    /** Body 17/22. */
    val body = base.copy(fontSize = 17.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp)
    val bodyLong = base.copy(fontSize = 17.sp, fontWeight = FontWeight.Normal, lineHeight = 28.sp)
    /** List row title: Body. */
    val rowTitle = base.copy(fontSize = 17.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp)
    /** Callout 16/21. */
    val callout = base.copy(fontSize = 16.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp)
    /** Subhead 15/20. */
    val subhead = base.copy(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp)
    /** Footnote 13/18 with tabular figures (sizes, dates, counts). */
    val meta = base.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp, fontFeatureSettings = "tnum")
    /** Caption 1 12/16. */
    val caption = base.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 16.sp)
    /** Footnote, emphasized — group captions above panels. */
    val section = base.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp)
    /** Caption 2 11/13 — the floor. */
    val tab = base.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium, lineHeight = 13.sp)
    val mono = base.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
}

/** True when the system's "Remove animations" (animator duration scale 0) is on. */
@Composable
private fun systemRemovesAnimations(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

@Composable
fun PaperTheme(mode: ThemeMode = ThemeMode.SYSTEM, a11y: PaperA11y = PaperA11y(), content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val access = a11y.copy(reduceMotion = a11y.reduceMotion || systemRemovesAnimations())
    // Written before any child reads it in this pass, so specs built below already follow it.
    if (Motion.reduced != access.reduceMotion) Motion.reduced = access.reduceMotion
    val c = (if (dark) DarkColors else LightColors).adjustedFor(access)
    // Finds out once whether this device really draws glass that bends (see LiquidGlass.kt).
    val appContext = LocalContext.current.applicationContext
    LaunchedEffect(Unit) { com.paper.core.design.component.GlassRefraction.ensureChecked(appContext) }
    val scheme = if (dark) darkColorScheme(
        primary = c.accent, onPrimary = Color.White,
        background = c.bg, onBackground = c.text, surface = c.surface, onSurface = c.text,
        surfaceVariant = c.surface2, onSurfaceVariant = c.text2, outline = c.faint, outlineVariant = c.hairline,
        error = c.danger, surfaceContainer = c.surface, surfaceContainerHigh = c.surface2,
        surfaceContainerLow = c.surface, surfaceContainerHighest = c.surface2, secondaryContainer = c.accentSoft,
        onSecondaryContainer = c.accent, primaryContainer = c.accentSoft, onPrimaryContainer = c.accent,
    ) else lightColorScheme(
        primary = c.accent, onPrimary = Color.White,
        background = c.bg, onBackground = c.text, surface = c.surface, onSurface = c.text,
        surfaceVariant = c.surface2, onSurfaceVariant = c.text2, outline = c.faint, outlineVariant = c.hairline,
        error = c.danger, surfaceContainer = c.surface, surfaceContainerHigh = c.surface,
        surfaceContainerLow = c.surface, surfaceContainerHighest = c.surface2, secondaryContainer = c.accentSoft,
        onSecondaryContainer = c.accent, primaryContainer = c.accentSoft, onPrimaryContainer = c.accent,
    )
    val typography = Typography(
        displaySmall = PaperType.largeTitle, headlineSmall = PaperType.title, titleLarge = PaperType.title,
        titleMedium = PaperType.headline, titleSmall = PaperType.rowTitle, bodyLarge = PaperType.body,
        bodyMedium = PaperType.subhead, bodySmall = PaperType.meta, labelLarge = PaperType.headline,
        labelMedium = PaperType.caption, labelSmall = PaperType.tab,
    )
    CompositionLocalProvider(LocalPaperColors provides c, LocalPaperA11y provides access) {
        MaterialTheme(colorScheme = scheme, typography = typography) {
            // Every clickable highlights as an iOS cell does instead of showing Material ripples.
            CompositionLocalProvider(LocalIndication provides HighlightIndication, content = content)
        }
    }
}

/** Shorthand: `Paper.colors.accent`. */
object Paper {
    val colors: PaperColors
        @Composable get() = LocalPaperColors.current
    val a11y: PaperA11y
        @Composable get() = LocalPaperA11y.current
}
