package com.paper.core.design.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.paper.core.design.theme.LocalPaperColors
import com.paper.core.design.theme.Motion
import com.paper.core.design.theme.Paper
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The light under a finger on a piece of glass, shared by [glassPress] and [glassGlow]. */
@Stable
class GlassPress {
    internal val glow = Animatable(0f)
    internal var at by mutableStateOf(Offset.Unspecified)
}

@Composable
fun rememberGlassPress(): GlassPress = remember { GlassPress() }

/**
 * How interactive glass answers a finger (Liquid Glass OPTICS.md §6):
 * - it grows by min(16 %, 8 dp / its longer side) on the press spring;
 * - dragged while pressed it is pulled toward the finger along a rubber band
 *   (stretchLimit: 4 dp + 15 % of its size for controls up to 72 dp) and stretches with the pull
 *   and its speed, preserving volume: sx = (1+grow)(1+ex)/√(1+ey), ex ≤ 0.2 (0.12 for larger glass);
 * - let go, it returns on the release spring with a gel-like overshoot;
 * - light blooms under the finger ([glassGlow], on the glow spring).
 * Under Reduce Motion there is no grow, stretch or overshoot; the light remains.
 *
 * Place it before the clip/background of the control, so the whole piece of glass moves, pass
 * the same [source] to the control's clickable, and put [glassGlow] after its background.
 */
@Composable
fun Modifier.glassPress(source: MutableInteractionSource, enabled: Boolean = true, stretch: Boolean = true, press: GlassPress? = null): Modifier {
    val density = LocalDensity.current
    val reduced = Motion.reduced
    val state = press ?: remember { GlassPress() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var pressed by remember { mutableStateOf(false) }
    val p = remember { Animatable(0f) }
    val tx = remember { Animatable(0f) }
    val ty = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(source) {
        source.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> { pressed = true; state.at = i.pressPosition }
                is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
            }
        }
    }
    LaunchedEffect(pressed) { state.glow.animateTo(if (pressed) 1f else 0f, Motion.glow()) }
    LaunchedEffect(pressed, enabled) { p.animateTo(if (pressed && enabled) 1f else 0f, if (pressed) Motion.press() else Motion.release()) }

    return this
        .onSizeChanged { size = it }
        .pointerInput(enabled, stretch) {
            if (!enabled || !stretch) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val start = down.position
                val wDp = size.width / density.density
                val hDp = size.height / density.density
                val limit = GlassModel.stretchLimit(wDp, hDp) * density.density
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val d = change.position - start
                    val gx = GlassModel.rubberBand(d.x, limit)
                    val gy = GlassModel.rubberBand(d.y, limit)
                    scope.launch { tx.animateTo(gx, Motion.select()) }
                    scope.launch { ty.animateTo(gy, Motion.select()) }
                }
                scope.launch { tx.animateTo(0f, Motion.release()) }
                scope.launch { ty.animateTo(0f, Motion.release()) }
            }
        }
        .graphicsLayer {
            val w = size.width / density.density
            val h = size.height / density.density
            if (w > 0f && h > 0f) {
                val (sx, sy) = GlassModel.pressScale(
                    w, h, p.value,
                    tx.value / density.density, ty.value / density.density,
                    tx.velocity / density.density, ty.velocity / density.density, reduced,
                )
                scaleX = sx; scaleY = sy
                translationX = if (reduced) 0f else tx.value
                translationY = if (reduced) 0f else ty.value
            }
        }
}

/**
 * The light that blooms under a finger on glass: white at 30 % (light) / 16 % (dark) times the
 * glow spring, falling linearly to nothing at 0.9 × the longer side (36–180 dp). Placed after the
 * control's background, it is clipped to the glass and drawn beneath the control's content.
 */
fun Modifier.glassGlow(press: GlassPress, dark: Boolean): Modifier = this.drawBehind {
    val g = press.glow.value
    if (g <= 0f) return@drawBehind
    val center = if (press.at.isSpecified) press.at else Offset(size.width / 2, size.height / 2)
    val radius = GlassModel.glowRadius(size.width / density, size.height / density) * density
    val a = GlassModel.glowAlpha(dark) * g
    drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = a), Color.White.copy(alpha = 0f)), center = center, radius = radius))
}
/**
 * Press feedback for content (cards, tiles): a slight settle to [scaleTo] while pressed and a
 * damped return. Content is not glass, so it doesn't grow or light up.
 */
@Composable
fun Modifier.pressable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    scaleTo: Float = 0.97f,
    role: Role = Role.Button,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(source) {
        source.interactions.collect { i ->
            launch {
                when (i) {
                    is PressInteraction.Press -> if (!Motion.reduced) scale.animateTo(scaleTo, Motion.press())
                    is PressInteraction.Release, is PressInteraction.Cancel -> scale.animateTo(1f, Motion.lift())
                }
            }
        }
    }
    return this
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .combinedClickable(
            interactionSource = source, indication = null, enabled = enabled, role = role,
            onClick = onClick, onLongClick = onLongClick,
        )
}

/**
 * The default indication for every `clickable` in Paper, replacing Material's ripple: the
 * pressed element darkens (light) or lightens (dark) at once and fades back on release, as a
 * table cell does on iOS.
 */
object HighlightIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = HighlightNode(interactionSource)
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 0x5A9E
}

private class HighlightNode(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val alpha = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            var presses = 0
            source.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> { presses++; launch { alpha.snapTo(1f); invalidateDraw() } }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        presses = (presses - 1).coerceAtLeast(0)
                        if (presses == 0) launch { alpha.animateTo(0f, tween(220)) { invalidateDraw() } }
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val a = alpha.value
        if (a > 0f) {
            val dark = currentValueOf(LocalPaperColors).isDark
            drawRect((if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.07f)).let { it.copy(alpha = it.alpha * a) })
        }
    }
}
