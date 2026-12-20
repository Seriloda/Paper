package com.paper.core.design.component

import androidx.compose.animation.core.animateDpAsState
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.paper.core.design.theme.Motion
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperColors
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild

/*
 * Liquid Glass, after apple-design-skill (references/hig/liquid-glass.md) and glisse (rules/glass.md).
 *
 * - Glass is the functional layer only: bars, toolbars, the tab bar, sheets, dialogs, toasts.
 *   Lists, cards and pages stay solid (content layer).
 * - Glass bends what is behind it (LiquidGlass.kt: glisse's optics shader in AGSL, Android 13+):
 *   bent and colour-split through its bevel, frosted 16 dp, 60 % tint, rim lit by the shader.
 *   Where the device cannot (API < 33, or the GPU self-test fails) it is Haze's frost instead:
 *   blur 24–30 dp, 78–88 % tint, a hairline rim lit along its top edge — and says so in Settings.
 * - Where content meets a bar there is no hard line: the bar blurs and fades out over a band
 *   (the scroll-edge effect).
 * - Controls on a bar sit on their own pieces of glass; several buttons share one piece.
 * - Reduce Transparency swaps every piece of glass for an opaque surface.
 */

/** Regular glass. [strong] is for text-heavy surfaces (toasts, menus). */
fun glassStyle(c: PaperColors, strong: Boolean = false): HazeStyle = HazeStyle(
    backgroundColor = c.bg,
    tints = listOf(HazeTint(if (strong) c.glassStrong else c.glass)),
    blurRadius = if (strong) 30.dp else 24.dp,
    noiseFactor = 0f,
    fallbackTint = HazeTint(c.glassStrong),
)

fun Modifier.glassSource(state: HazeState): Modifier = this.haze(state)

fun Modifier.glass(state: HazeState, c: PaperColors): Modifier = this.hazeChild(state, glassStyle(c))

/**
 * The rim light where the shader does not run (Liquid Glass fallback material): a fine specular
 * line along the top and bottom of the outline, brightest where the edge faces up or down, and a
 * shade on the left and right sides.
 */
fun Modifier.glassRim(shape: Shape, c: PaperColors): Modifier = this.drawWithContent {
    drawContent()
    val outline = shape.createOutline(size, layoutDirection, this)
    val light = if (c.isDark) 0.82f else 1f
    val spec = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.9f * light), 0.22f to Color.White.copy(alpha = 0f),
        0.78f to Color.White.copy(alpha = 0f), 1f to Color.White.copy(alpha = 0.55f * light),
    )
    val shadeA = if (c.isDark) 0.6f else 0.48f
    val shade = Brush.horizontalGradient(
        0f to Color.Black.copy(alpha = 0.16f * shadeA), 0.08f to Color.Transparent,
        0.92f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.16f * shadeA),
    )
    drawOutline(outline, shade, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
    drawOutline(outline, spec, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
    drawOutline(outline, c.glassEdge, style = androidx.compose.ui.graphics.drawscope.Stroke(0.5.dp.toPx()))
}

/**
 * One piece of glass in [shape] (Liquid Glass): drop shadow (when [floating]), then what is behind
 * it from [state] refracted through the glass where the device runs the shader — Regular
 * (frosted) glass by default, [clear] glass over pictures and colour, and [strong] for text-heavy
 * floating panels, which also mix toward a solid backing so their text reads over anything —
 * then its rim light. Without the shader it is Haze's frost and tint with a drawn rim light;
 * under Reduce Transparency an opaque fill with the rim light; Increase Contrast adds a 1 dp inner
 * border and makes Clear glass Regular.
 */
@Composable
fun Modifier.glassSurface(
    shape: Shape,
    state: HazeState? = LocalHazeState.current,
    strong: Boolean = false,
    floating: Boolean = true,
    elevation: Dp = 8.dp,
    clear: Boolean = false,
    tint: Color? = null,
): Modifier {
    val c = Paper.colors
    val a11y = Paper.a11y
    val opaque = a11y.reduceTransparency || state == null
    val bends = !opaque && GlassRefraction.active && LocalGlassBends.current
    val isClear = clear && !a11y.increaseContrast
    return this
        .then(if (floating) Modifier.shadow(elevation, shape, clip = false, ambientColor = c.shadow, spotColor = c.shadow) else Modifier)
        .clip(shape)
        .then(
            when {
                opaque -> Modifier.background(if (strong || state == null) c.glassStrong else c.glass).glassRim(shape, c)
                // The shader draws the rim light itself.
                bends -> Modifier.liquidGlass(state!!, shape, GlassOptics.of(c, strong, isClear, tint))
                else -> Modifier.hazeChild(state!!, glassStyle(c, strong)).glassRim(shape, c)
            },
        )
        .then(
            when {
                a11y.increaseContrast -> Modifier.border(1.dp, c.glassEdge, shape)
                // A fine grey outline round floating glass, so a white bar reads on a white page.
                floating -> Modifier.drawWithContent {
                    drawContent()
                    drawOutline(shape.createOutline(size, layoutDirection, this), glassHairline(c), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                }
                else -> Modifier
            },
        )
}

/** The outline of floating glass and of a lifted lens. */
fun glassHairline(c: PaperColors): Color = if (c.isDark) Color(0x2EFFFFFF) else Color(0x24000000)
/**
 * Whether thumbs you drag (switches, segmented controls, the tab bar selection) are drawn as
 * lenses of glass over their own track: where the device bends glass, unless Reduce Transparency
 * is on or a screen turns bending off for comparison.
 */
@Composable
fun glassThumbs(): Boolean = !Paper.a11y.reduceTransparency && GlassRefraction.active && LocalGlassBends.current

/** A floating panel over content (find bars, popovers): strong glass, opaque fallback, rim and drop. */
@Composable
fun floatingPanel(): Modifier = Modifier.glassSurface(GlassShape(Radius.panel), null, strong = true, elevation = 12.dp)

/** Several controls gathered on one piece of glass (glisse Toolbar group). Empty content shows nothing. */
@Composable
fun GlassGroup(
    state: HazeState?,
    modifier: Modifier = Modifier,
    shape: Shape = GlassShape.Capsule,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.glassSurface(shape, state, elevation = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * The scroll-edge effect: glass that fades out across [band] at the edge facing the content,
 * instead of a solid bar with a hairline.
 */
@Composable
fun ScrollEdge(state: HazeState?, top: Boolean, modifier: Modifier = Modifier, band: Dp = 16.dp, alpha: Float = 1f) {
    val c = Paper.colors
    var h by remember { mutableIntStateOf(0) }
    val bandPx = with(LocalDensity.current) { band.toPx() }
    val height = h
    val fade: Brush? = if (height <= 0) null else {
        val edge = (bandPx / height).coerceIn(0f, 1f)
        if (top) Brush.verticalGradient(0f to Color.Black, (1f - edge) to Color.Black, 1f to Color.Transparent)
        else Brush.verticalGradient(0f to Color.Transparent, edge to Color.Black, 1f to Color.Black)
    }
    val m = modifier.onSizeChanged { h = it.height }
    if (Paper.a11y.reduceTransparency || state == null) {
        val solid = c.glassStrong
        val stops = if (height <= 0) arrayOf(0f to solid, 1f to solid) else {
            val edge = (bandPx / height).coerceIn(0f, 1f)
            if (top) arrayOf(0f to solid, (1f - edge) to solid, 1f to solid.copy(alpha = 0f))
            else arrayOf(0f to solid.copy(alpha = 0f), edge to solid, 1f to solid)
        }
        Box(m.graphicsLayer { this.alpha = alpha }.background(Brush.verticalGradient(*stops)))
    } else {
        Box(
            m.hazeChild(state, glassStyle(c)) {
                this.alpha = alpha
                mask = fade
            },
        )
    }
}

/** Screens inside the main tab shell share one HazeState so the glass tab bar can blur them. */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

/** Height reserved at the bottom of scrolling content for the floating glass tab bar. */
val LocalBottomBarPadding = staticCompositionLocalOf { 0.dp }

/**
 * iOS-style large-title screen. The large title sits in the scroll content; once it scrolls
 * away the scroll edge materialises behind a centred title. Leading and trailing controls float
 * on their own glass the whole time.
 */
@Composable
fun LargeTitleScaffold(
    title: String,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    subtitle: String? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val c = Paper.colors
    val hazeState = LocalHazeState.current ?: remember { HazeState() }
    val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 70 } }
    val alpha by animateFloatAsState(if (collapsed) 1f else 0f, Motion.small(), label = "navAlpha")
    val top = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val bottomPad = LocalBottomBarPadding.current
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(modifier.fillMaxSize().background(c.bg)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().glassSource(hazeState),
            contentPadding = PaddingValues(top = top + 56.dp, bottom = maxOf(bottomPad, navBottom) + 24.dp),
        ) {
            item(key = "__large_title") {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp)) {
                    Text(title, style = PaperType.largeTitle, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = PaperType.subhead, color = c.text3, modifier = Modifier.padding(top = 2.dp))
                }
            }
            content()
        }
        Box(Modifier.fillMaxWidth()) {
            ScrollEdge(hazeState, top = true, modifier = Modifier.matchParentSize(), alpha = alpha)
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(top = top).height(56.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { if (navigationIcon != null) GlassGroup(hazeState, shape = CircleShape) { navigationIcon() } }
                    Text(
                        title, style = PaperType.navTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(2f).graphicsLayer { this.alpha = alpha }, textAlign = TextAlign.Center,
                    )
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        GlassGroup(hazeState, content = actions)
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
        overlay()
    }
}

/**
 * Compact top bar for editors and detail screens: back on a glass circle, title and status,
 * trailing actions gathered on one glass capsule, all over a scroll edge.
 * Content is expected to draw behind it with [glassSource] on the same [state].
 */
@Composable
fun GlassTopBar(
    title: String,
    state: HazeState,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    @Suppress("UNUSED_PARAMETER") showHairline: Boolean = true,
) {
    val c = Paper.colors
    Box(modifier.fillMaxWidth()) {
        ScrollEdge(state, top = true, modifier = Modifier.matchParentSize())
        Column {
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout)).height(56.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (navigationIcon != null) GlassGroup(state, shape = CircleShape) { navigationIcon() } else Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(title, style = PaperType.navTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(subtitle, style = PaperType.caption, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                GlassGroup(state, content = actions)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * Bottom toolbar. [floating]: one capsule of glass inset from the edges (iOS 26 toolbar), for a
 * single row of buttons. Otherwise docked full width over a scroll edge, for bars that hold
 * more (thumbnails, sheet tabs). Respects the navigation bar inset either way.
 */
@Composable
fun GlassBottomBar(
    state: HazeState,
    modifier: Modifier = Modifier,
    floating: Boolean = false,
    content: @Composable () -> Unit,
) {
    if (floating) {
        Box(
            modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().glassSurface(GlassShape(Radius.floating), state, elevation = 10.dp).padding(horizontal = 4.dp)) { content() }
        }
    } else {
        Box(modifier.fillMaxWidth()) {
            ScrollEdge(state, top = false, modifier = Modifier.matchParentSize(), band = 14.dp)
            Column {
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)) { content() }
            }
        }
    }
}

/** A destination of [GlassTabBar]. */
data class GlassTab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector = icon)

/** Height of [GlassTabBar] above the navigation bar inset, margins included. */
val GlassTabBarHeight = 62.dp + 8.dp + 10.dp

/**
 * The tab bar: one floating capsule of glass whose selection is a pill that springs between
 * tabs, follows a finger dragged along the bar and lifts while it is held (glisse TabBar).
 * The selected tab is tinted; the rest stay monochrome. Where the device bends glass the pill is a
 * lens over the tabs: the chosen icon and label show through it, bent and colour-fringed at its
 * ends while it slides, and magnified while it is held.
 */
@Composable
fun GlassTabBar(
    tabs: List<GlassTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    state: HazeState?,
    modifier: Modifier = Modifier,
) {
    val c = Paper.colors
    var held by remember { mutableIntStateOf(-1) }
    var dragging by remember { mutableStateOf(false) }
    val select by rememberUpdatedState(onSelect)
    val shown = if (held >= 0) held else selected
    val scope = rememberCoroutineScope()
    val pillAt = remember { Animatable(-1f) }
    Box(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.widthIn(max = 460.dp).fillMaxWidth().height(62.dp)) {
        // The bar's glass on its own, so the lens lifted from it can rise past its edges.
        Box(Modifier.matchParentSize().glassSurface(GlassShape.Capsule, state, elevation = 12.dp))
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .padding(4.dp)
                // Tap a tab, or drag along the bar: past the touch slop the pill follows the finger
                // and lands on the tab it is let go over.
                .pointerInput(tabs.size) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val seg = size.width / tabs.size.toFloat()
                        fun at(x: Float) = (x / seg).toInt().coerceIn(0, tabs.lastIndex)
                        held = at(down.position.x)
                        var lifted = false
                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) { lifted = true; break }
                            if (!moved && kotlin.math.abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) { moved = true; dragging = true }
                            if (moved) {
                                val left = (change.position.x - seg / 2).coerceIn(0f, size.width - seg)
                                // On the track spring, so the lens has a speed to stretch with.
                                scope.launch { pillAt.animateTo(left, Motion.select()) }
                                held = at(left + seg / 2)
                            } else held = at(change.position.x)
                            change.consume()
                        }
                        val target = held
                        held = -1
                        dragging = false
                        if (target >= 0) scope.launch { pillAt.animateTo(target * seg, Motion.select()) }
                        if (lifted && target >= 0) select(target)
                    }
                },
        ) {
            val w = maxWidth / tabs.size
            val segPx = constraints.maxWidth.toFloat() / tabs.size
            LaunchedEffect(selected, segPx) {
                if (dragging) return@LaunchedEffect
                if (pillAt.value < 0f) pillAt.snapTo(selected * segPx) else pillAt.animateTo(selected * segPx, Motion.select())
            }
            LaunchedEffect(held) { if (held >= 0 && !dragging) pillAt.animateTo(held * segPx, Motion.select()) }
            val x = with(LocalDensity.current) { pillAt.value.coerceAtLeast(0f).toDp() }
            val lift by animateFloatAsState(if (held >= 0) 1f else 0f, Motion.lift(), label = "tabLift")
            val drag by animateFloatAsState(if (dragging && !Motion.reduced) 1f else 0f, Motion.lift(), label = "tabDrag")
            val glass = glassThumbs()
            val backdrop = remember { HazeState() }
            val pill = GlassShape.Capsule
            // Liquid Glass pressScale: the lens grows while held and stretches along the bar with its
            // speed, narrowing across it to keep its volume.
            val dens = LocalDensity.current.density
            val (sx, sy) = GlassModel.pressScale(w.value, 54f, lift, vx = pillAt.velocity / dens, reduced = Motion.reduced)
            val lw = w * sx
            val lx = x - (lw - w) / 2
            val lh = sy.coerceAtMost(1f)
            if (shown >= 0 && !glass) Box(
                Modifier.offset(x = lx).width(lw).fillMaxHeight(lh).align(Alignment.CenterStart)
                    .clip(pill)
                    .background(if (held >= 0) c.selection.copy(alpha = (c.selection.alpha * 1.4f).coerceAtMost(1f)) else c.selection),
            )
            // With glass the tabs alone make the lens's backdrop and the pill's colour is laid under
            // them inside the lens: at rest the chosen tab shows sharp, only dragging bends it, and the
            // pill's own edge never rings with split colours.
            Box(Modifier.fillMaxSize().then(if (glass) Modifier.glassSource(backdrop) else Modifier)) {
            Row(Modifier.fillMaxSize()) {
                tabs.forEachIndexed { i, t ->
                    val on = i == selected
                    // Android: unselected tabs at 85 % (COMPONENTS.md tab bar).
                    val tint = if (on) c.accent else c.text.copy(alpha = c.text.alpha * 0.85f)
                    Column(
                        Modifier.weight(1f).fillMaxHeight().semantics(mergeDescendants = true) {
                            role = Role.Tab
                            this.selected = on
                            onClick(label = t.label) { onSelect(i); true }
                        },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(if (on) t.selectedIcon else t.icon, null, tint = tint, modifier = Modifier.size(24.dp))
                        Text(t.label, style = PaperType.tab.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), color = tint, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            }
            if (shown >= 0 && glass) {
                // Held, the pill lifts into a clear lens wider than its tab and taller than the bar
                // (8 dp each way), with a hairline and a shadow; the bar's edge and the page beyond
                // it show bent into its top and bottom. Dragged, it stretches with its speed and its
                // ends bend the tabs they pass over, split into colours. At rest it is the grey pill.
                val lensW = w + 16.dp * lift
                val lensH = 54.dp + 16.dp * lift
                val (vx, vy) = GlassModel.pressScale(lensW.value, lensH.value, 0f, vx = pillAt.velocity / dens, reduced = Motion.reduced)
                val lensWs = lensW * vx
                val lensHs = lensH * vy
                val lensX = x - (lensWs - w) / 2
                val ld = LocalDensity.current
                val scene = with(ld) {
                    val top = (54.dp - lensHs).toPx() / 2f
                    val left = lensX.toPx()
                    GlassScene(
                        rect = androidx.compose.ui.geometry.Rect(-4.dp.toPx() - left, -4.dp.toPx() - top, constraints.maxWidth + 4.dp.toPx() - left, 58.dp.toPx() - top),
                        radius = 31.dp.toPx(),
                        fill = lerp(c.bg, c.glass.copy(alpha = 1f), c.glass.alpha),
                        page = c.bg,
                        edge = glassHairline(c).let { it.copy(alpha = (it.alpha * 2.2f).coerceAtMost(1f)) },
                        hairline = 1.dp.toPx(),
                        amount = lift,
                    )
                }
                val hairline = glassHairline(c)
                Box(
                    Modifier.align(Alignment.CenterStart).offset(x = lensX).requiredSize(lensWs, lensHs)
                        .shadow(10.dp * lift, pill, clip = false, ambientColor = c.shadow, spotColor = c.shadow)
                        .clip(pill)
                        .liquidGlass(
                            backdrop, pill,
                            GlassOptics.thumb(
                                c, drag, lifted = lift,
                                // The see-through pill over the bar's glass, as a solid colour.
                                under = if (c.isDark) Color(0xFF464648) else Color(0xFFE3E3E7),
                                dispersion = 1.2f + 2.6f * drag,
                                // Bending kept to a rim (about 18 dp of 70), so the tab under the middle stays sharp.
                                bevelShare = 0.26f,
                                bendLift = 0.9f,
                                axisY = 0.2f + 0.25f * lift,
                                scene = scene,
                            ),
                            live = false, epoch = pillAt.value,
                        )
                        .drawWithContent {
                            drawContent()
                            if (lift > 0.01f) drawOutline(pill.createOutline(size, layoutDirection, this), hairline.copy(alpha = hairline.alpha * 1.4f * lift), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                        },
                )
            }
        }
        }
    }
}

@Composable
fun statusBarHeight(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

@Composable
fun navBarHeight(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

@Composable
fun Dp.toPx(): Float = with(LocalDensity.current) { this@toPx.toPx() }
