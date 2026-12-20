package com.paper.core.design.component

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * The Liquid Glass outline: continuous corners, each a superellipse quadrant (exponent 3.26)
 * reaching 1.528 × [radius] along its edges, so the corner meets the straight edge with continuous
 * curvature as Apple's do; large radii blend into a capsule. Clips, borders and the glass shader use
 * the same outline (GlassModel.shapeOutline / shapeField). [capsule]: fully round ends.
 */
@Immutable
class GlassShape private constructor(val radius: Dp, val capsule: Boolean) : Shape {
    constructor(radius: Dp) : this(radius, false)

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = if (capsule) -1f else with(density) { radius.toPx() }
        val points = GlassModel.shapeOutline(size.width, size.height, r, segments = 24)
        val path = Path()
        points.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        path.close()
        return Outline.Generic(path)
    }

    override fun equals(other: Any?) = other is GlassShape && other.capsule == capsule && other.radius == radius
    override fun hashCode() = radius.hashCode() * 31 + capsule.hashCode()
    override fun toString() = if (capsule) "GlassShape.Capsule" else "GlassShape($radius)"

    companion object {
        val Capsule = GlassShape(0.dp, true)
        val Circle = Capsule

        /** The radius of a shape inset by [inset] inside a GlassShape of [outer] radius, so the gap stays even. */
        fun concentric(outer: Dp, inset: Dp): GlassShape = GlassShape((outer.value - inset.value / GlassModel.CONTINUOUS_EXTENT).coerceAtLeast(0f).dp)
    }
}
