package com.paper.core.design.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Paper design tokens.
 *
 * Sources (see docs/05-界面与动效.md):
 * - apple-design-skill `references/tokens.md`: semantic colour names, the accent split into
 *   accent / accentFill / accentText so that white-on-blue and blue-on-light both reach 4.5:1,
 *   label-2 raised to 73 %, placeholder raised to 76 %, fill-2, the 4–32 spacing scale and the
 *   10/14/22 radii (skill suggestions, not Apple numbers).
 * - glisse `styles.css`: the glass material (tint, rim, edge, drop, selection, surface) for
 *   light and dark, the destructive red and the switch "on" green.
 *
 * Content (lists, cards, pages) never uses the glass tokens: glass is only for the functional
 * layer — bars, toolbars, the tab bar, sheets, dialogs, toasts.
 */
@Immutable
data class PaperColors(
    val isDark: Boolean,
    val bg: Color,          // systemGroupedBackground — page ground
    val surface: Color,     // secondarySystemGroupedBackground — cells, panels
    val surface2: Color,    // fields and wells inside a surface
    val hover: Color,       // pressed row
    val text: Color,        // label
    val textBody: Color,    // long-form body copy
    val text2: Color,       // secondary label (≥ 4.5:1 on bg and surface)
    val text3: Color,       // tertiary label, meta lines (≥ 4.5:1 on bg and surface)
    val text4: Color,       // disabled and decorative only — never for text that must be read
    val placeholder: Color, // field hints (≥ 4.5:1 on the field)
    val faint: Color,       // chevrons, grabbers
    val hairline: Color,    // separator
    val accent: Color,      // tint for icons, focus, selection
    val accentFill: Color,  // background of the prominent (filled) button: white label ≥ 4.5:1
    val accentLink: Color,  // blue text on light/cell backgrounds: ≥ 4.5:1
    val accentSoft: Color,  // tinted selection background
    val fill: Color,        // fill-2: tinted (secondary) control fill and field fill
    val track: Color,       // switch off / progress track
    val danger: Color,      // destructive — text-safe red (≥ 4.5:1)
    val dangerFill: Color,  // destructive fill behind white
    val live: Color,        // switch on, success
    val heat: Color,        // warnings
    val glass: Color,       // Regular glass tint for bars (60–80 % fill)
    val glassStrong: Color, // glass for sheets, dialogs, toasts (text-heavy)
    val glassEdge: Color,   // hairline rim around glass
    val rimShine: Color,    // top-edge highlight of the rim
    val selection: Color,   // selected item on glass (tab pill, segmented thumb in dark)
    val thumb: Color,       // segmented / switch thumb
    val shadow: Color,      // drop under floating glass
    val scrim: Color,
    val canvas: Color,      // editor work area behind pages/slides
    // Glass that really bends what is behind it (AGSL, see LiquidGlass.kt) needs less tint for the
    // bend to show: glisse styles.css --lg-glass (regular) and --lg-glass-clear. Without the bend,
    // [glass] / [glassStrong] stay as they are so labels keep their contrast.
    val glassLens: Color,       // regular refracting glass
    val glassLensStrong: Color, // refracting glass under text-heavy content (toasts)
    val glassClear: Color,      // clear glass: bent at the rim, hardly tinted
)

val LightColors = PaperColors(
    isDark = false,
    bg = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFEEEEF3),
    hover = Color(0xFFE5E5EA),
    text = Color(0xFF000000),
    textBody = Color(0xFF1C1C1E),
    text2 = Color(0xCC3C3C43),       // 80 %
    text3 = Color(0xBA3C3C43),       // 73 % — apple-design-skill label-2
    text4 = Color(0x4D3C3C43),       // 30 % — disabled only
    placeholder = Color(0xC23C3C43), // 76 %
    faint = Color(0xFFC4C4C7),
    hairline = Color(0x263C3C43),    // 15 % — glisse separator
    accent = Color(0xFF007AFF),
    accentFill = Color(0xFF0071EC),
    accentLink = Color(0xFF0062CE),
    accentSoft = Color(0x1F007AFF),
    fill = Color(0x1F787880),        // 12 %
    track = Color(0x29787880),       // 16 %
    danger = Color(0xFFD70015),
    dangerFill = Color(0xFFFF383C),
    live = Color(0xFF34C759),
    heat = Color(0xFFC93400),
    glass = Color(0xC7FAFAFC),       // 78 %
    glassStrong = Color(0xE0FAFAFC), // 88 %
    glassEdge = Color(0x14000000),
    rimShine = Color(0xD9FFFFFF),
    selection = Color(0x1A000000),
    thumb = Color(0xFFFFFFFF),
    shadow = Color(0x1F191923),
    scrim = Color(0x40000000),
    canvas = Color(0xFFE6E6EB),
    glassLens = Color(0x99FFFFFF),       // rgb(255 255 255 / 0.6)
    glassLensStrong = Color(0xCCFAFAFC), // 80 %
    glassClear = Color(0x24FFFFFF),      // rgb(255 255 255 / 0.14)
)

val DarkColors = PaperColors(
    isDark = true,
    bg = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    surface2 = Color(0xFF2C2C2E),
    hover = Color(0xFF3A3A3C),
    text = Color(0xFFFFFFFF),
    textBody = Color(0xFFE5E5EA),
    text2 = Color(0xB3EBEBF5),       // 70 %
    text3 = Color(0x99EBEBF5),       // 60 %
    text4 = Color(0x4DEBEBF5),
    placeholder = Color(0x99EBEBF5),
    faint = Color(0xFF5A5A5F),
    hairline = Color(0x29EBEBF5),
    accent = Color(0xFF0A84FF),
    accentFill = Color(0xFF0974DF),
    accentLink = Color(0xFF3F9EFF),
    accentSoft = Color(0x330A84FF),
    fill = Color(0x3D787880),        // 24 %
    track = Color(0xFF39393D),
    danger = Color(0xFFFF6961),
    dangerFill = Color(0xFFFF4245),
    live = Color(0xFF30D158),
    heat = Color(0xFFFF9F0A),
    glass = Color(0xCC202022),       // 80 %
    glassStrong = Color(0xE01C1C1F),
    glassEdge = Color(0x21FFFFFF),
    rimShine = Color(0x38FFFFFF),
    selection = Color(0x25FFFFFF),
    thumb = Color(0xFF636366),
    shadow = Color(0x61000000),
    scrim = Color(0x80000000),
    canvas = Color(0xFF0E0E10),
    glassLens = Color(0x9E282828),       // rgb(40 40 40 / 0.62)
    glassLensStrong = Color(0xCC242426),
    glassClear = Color(0x1FFFFFFF),      // rgb(255 255 255 / 0.12)
)

/**
 * Accessibility preferences that change the material, not the layout.
 * Mirrors Apple's Reduce Transparency, Increase Contrast and Reduce Motion.
 */
@Immutable
data class PaperA11y(
    val reduceTransparency: Boolean = false,
    val increaseContrast: Boolean = false,
    val reduceMotion: Boolean = false,
)

/** Applies Reduce Transparency (opaque glass) and Increase Contrast (stronger lines, labels). */
fun PaperColors.adjustedFor(a: PaperA11y): PaperColors {
    var c = this
    // Liquid Glass OPTICS.md §8: an opaque fill instead of the material (#F2F2F7 / #1C1C1E at 0.94).
    if (a.reduceTransparency) c = c.copy(
        glass = if (isDark) Color(0xF01C1C1E) else Color(0xF0F2F2F7),
        glassStrong = if (isDark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF),
    )
    if (a.increaseContrast) c = c.copy(
        hairline = if (isDark) Color(0x66EBEBF5) else Color(0x663C3C43),
        // §8: a 1 dp inner border, black 18 % (light) / white 28 % (dark).
        glassEdge = if (isDark) Color(0x47FFFFFF) else Color(0x2E000000),
        text2 = if (isDark) Color(0xE6EBEBF5) else Color(0xF23C3C43),
        text3 = if (isDark) Color(0xCCEBEBF5) else Color(0xE03C3C43),
        faint = if (isDark) Color(0xFF8E8E93) else Color(0xFF8A8A8E),
        fill = if (isDark) Color(0x5C787880) else Color(0x38787880),
        // Contrast before the bend: refracting glass keeps its rim but takes the full tint.
        glassLens = glass,
        glassLensStrong = glassStrong,
        glassClear = glass,
    )
    return c
}

/** Radius tiers — never invent in-between values. Nested shapes stay concentric. */
object Radius {
    val chip = 6.dp
    val thumb = 10.dp
    val sheet = 14.dp
    val card = 14.dp
    val panel = 22.dp
    val hero = 26.dp
    /** Floating sheets and the tab bar: concentric with a phone's display corner. */
    val floating = 32.dp
}

object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val section = 32.dp
    /** Default touch target (Apple HIG 44pt). */
    val touch = 44.dp
    /** Smallest allowed touch target (Apple HIG 28pt). */
    val touchMin = 28.dp
}
