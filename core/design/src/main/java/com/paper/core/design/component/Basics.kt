package com.paper.core.design.component

import com.paper.core.common.tr
import androidx.compose.animation.animateColorAsState
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Motion
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.design.theme.Space
import dev.chrisbanes.haze.HazeState

/** A grouped panel (content layer): flat cell colour, rounded, no shadow and never glass. */
fun Modifier.panel(color: Color, radius: Dp = Radius.panel, @Suppress("UNUSED_PARAMETER") elevation: Dp = 0.dp): Modifier =
    this.clip(RoundedCornerShape(radius)).background(color)

/** One panel holding sibling rows separated by hairlines (inset grouped list). */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Paper.colors
    Column(modifier.fillMaxWidth().panel(c.surface), content = content)
}

@Composable
fun Hairline(modifier: Modifier = Modifier, startIndent: Dp = 0.dp) {
    HorizontalDivider(modifier.padding(start = startIndent), thickness = 0.5.dp, color = Paper.colors.hairline)
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    val c = Paper.colors
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 24.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = PaperType.title3.copy(fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Text(
                action, style = PaperType.subhead, color = c.accentLink,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onAction)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
    }
}

/** Grouped-list caption above a panel (iOS footnote, secondary). */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = PaperType.meta, color = Paper.colors.text3, modifier = modifier.padding(start = 36.dp, top = 24.dp, bottom = 7.dp))
}

/** A row inside a [Panel]: optional leading content, title/subtitle, trailing content, ≥ 52dp tall. */
@Composable
fun PanelRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    showChevron: Boolean = false,
    titleColor: Color? = null,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = Paper.colors
    val bg by animateColorAsState(if (selected) c.accentSoft else Color.Transparent, Motion.small(), label = "rowSel")
    val clickMod = if (onClick != null || onLongClick != null) Modifier.combinedClickable(
        onClick = { onClick?.invoke() }, onLongClick = onLongClick,
    ) else Modifier
    Row(
        modifier.fillMaxWidth().background(bg).then(clickMod).heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (leading != null) leading()
        else if (icon != null) Icon(icon, null, tint = iconTint ?: c.text3, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = PaperType.rowTitle, color = titleColor ?: c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = PaperType.meta, color = c.text3, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
        trailing?.invoke(this)
        if (showChevron) Icon(PaperIcons.ChevronRight, null, tint = c.faint, modifier = Modifier.size(18.dp))
    }
}

/**
 * The switch, sized as the Liquid Glass touch switch (COMPONENTS.md): a 63 × 28 track and a
 * 37 × 24 capsule thumb in a 44 dp tall touch box, moving on the switch spring (response 0.47,
 * damping 0.7). Tap it, or drag its thumb across. At rest the thumb is an opaque white capsule with
 * a soft shadow; pressed, it swells to 61 × 40 dp, past the track, into a clear lens with a hairline
 * and a deeper shadow: the track shows through it magnified and bends round inside its rim. Where the device bends glass, dragging it also bends the
 * track in from the thumb's ends, split into colours; otherwise the lifted thumb is a frosted white.
 */
@Composable
fun PaperSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val enabled = true
    val c = Paper.colors
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val trackW = 63.dp; val trackH = 28.dp; val thumbW0 = 37.dp; val thumbH0 = 24.dp; val inset = 2.dp
    val travel = trackW - inset * 2 - thumbW0
    val travelPx = with(density) { travel.toPx() }
    val pos = remember { Animatable(if (checked) 1f else 0f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(checked) { if (!dragging) pos.animateTo(if (checked) 1f else 0f, Motion.toggle()) }
    val change by rememberUpdatedState(onCheckedChange)
    val isOn by rememberUpdatedState(checked)
    val on = pos.value
    val lift by animateFloatAsState(if ((held || dragging) && !Motion.reduced) 1f else 0f, if (held || dragging) Motion.press() else Motion.release(), label = "switchLift")
    val drag by animateFloatAsState(if (dragging && !Motion.reduced) 1f else 0f, Motion.lift(), label = "switchDrag")
    val track = lerp(c.track, c.live, on.coerceIn(0f, 1f))
    val glass = glassThumbs()
    val backdrop = remember { HazeState() }
    val pill = GlassShape.Capsule
    val boxW = trackW + 20.dp
    Box(
        Modifier.size(width = boxW, height = 44.dp)
            .toggleable(value = checked, interactionSource = source, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            // Dragging the thumb: after the touch slop it follows the finger; let go and the switch
            // takes the side the thumb is nearer. A drag is not also a tap.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = if (isOn) 1f else 0f
                    var moved = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        val dx = ch.position.x - down.position.x
                        if (!moved && kotlin.math.abs(dx) > viewConfiguration.touchSlop) { moved = true; dragging = true }
                        if (moved) {
                            ch.consume()
                            val f = (start + dx / travelPx).coerceIn(0f, 1f)
                            scope.launch { pos.snapTo(f) }
                        }
                    }
                    if (moved) {
                        val v = pos.value > 0.5f
                        dragging = false
                        scope.launch { pos.animateTo(if (v) 1f else 0f, Motion.toggle()) }
                        if (v != isOn) change(v)
                    }
                }
            }
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f },
        contentAlignment = Alignment.Center,
    ) {
        // The track, in a backdrop of its own (with room around it) for the glass thumb to bend.
        Box(Modifier.matchParentSize().then(if (glass) Modifier.glassSource(backdrop) else Modifier), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = trackW, height = trackH).clip(pill).background(track))
        }
        // Held, the thumb swells past the track (61 × 40) into clear glass.
        val growX = 12.dp * lift
        val growY = 8.dp * lift
        val thumbW = thumbW0 + growX * 2
        val thumbH = thumbH0 + growY * 2
        val trackX = (boxW - trackW) / 2
        val x = trackX + inset + travel * on - growX
        val y = (44.dp - thumbH0) / 2 - growY
        Box(Modifier.matchParentSize()) {
            if (glass) {
                Box(
                    Modifier.offset(x = x, y = y).size(width = thumbW, height = thumbH)
                        .shadow(2.dp + 7.dp * lift, pill, ambientColor = Color(0x38000000), spotColor = Color(0x38000000))
                        .clip(pill)
                        .liquidGlass(
                            backdrop, pill,
                            // Opaque white at rest, crossfading into a clear lens as it lifts: the track
                            // shows through magnified, and its rim reads outward — white where the
                            // track ends, the track's colour where it runs on — so the track bends
                            // round inside it.
                            GlassOptics.thumb(
                                c, drag, lifted = lift,
                                under = c.surface,
                                veil = Color.White.copy(alpha = 1f - lift),
                                dispersion = 0.8f,
                                bevelShare = 0.3f,
                                bendLift = 1.2f,
                                bendDrag = 1.5f,
                                zoomLift = 0.08f,
                                axisY = 1f,
                            ),
                            live = false, epoch = on,
                        )
                        .drawWithContent {
                            drawContent()
                            if (lift > 0.01f) drawOutline(pill.createOutline(size, layoutDirection, this), glassHairline(c).let { it.copy(alpha = it.alpha * 1.5f * lift) }, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                        },
                )
            } else {
                Box(
                    Modifier.offset(x = x, y = y).size(width = thumbW, height = thumbH)
                        .shadow(2.dp + 3.dp * lift, pill, ambientColor = Color(0x40000000), spotColor = Color(0x40000000))
                        .clip(pill)
                        .background(Color.White.copy(alpha = 1f - 0.3f * lift))
                        .glassRim(pill, c),
                )
            }
        }
    }
}
/**
 * Button roles (glisse Button): [Primary] is filled with the accent and used once or twice per
 * view; [Secondary] is a tinted (glass) button with a monochrome label; [Plain] is text only;
 * [Destructive] is an action that deletes or can't be undone.
 */
enum class ButtonStyle { Primary, Secondary, Plain, Destructive }

@Composable
fun PaperButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    fill: Boolean = false,
    /** A spinner takes the icon's place and the button takes no presses. */
    loading: Boolean = false,
) {
    val c = Paper.colors
    val (bg, fg) = when (style) {
        ButtonStyle.Primary -> c.accentFill to Color.White
        ButtonStyle.Secondary -> c.fill to c.text
        ButtonStyle.Plain -> Color.Transparent to c.accentLink
        ButtonStyle.Destructive -> c.dangerFill.copy(alpha = if (c.isDark) 0.22f else 0.12f) to c.danger
    }
    val active = enabled && !loading
    val source = remember { MutableInteractionSource() }
    val press = rememberGlassPress()
    Row(
        modifier
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = if (fill) 50.dp else Space.touch)
            .then(if (style != ButtonStyle.Plain) Modifier.glassPress(source, active, press = press) else Modifier)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clip(GlassShape.Capsule)
            .background(bg)
            .then(if (style != ButtonStyle.Plain) Modifier.glassGlow(press, c.isDark) else Modifier)
            .combinedClickable(interactionSource = source, indication = if (style == ButtonStyle.Plain) HighlightIndication else null, enabled = active, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (loading) Spinner(size = 18.dp, color = fg)
        else if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        Text(text, style = PaperType.headline, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A 44dp icon button (icon 22dp), for bars and toolbars. Pressed, a disc of light appears behind
 * the icon and the button grows on glisse's press spring; [active] marks a toggled tool.
 */
@Composable
fun IconAction(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 22.dp,
) {
    val c = Paper.colors
    val source = remember { MutableInteractionSource() }
    val press = rememberGlassPress()
    val pressed by source.collectIsPressedAsState()
    val bg by animateColorAsState(
        when {
            active -> c.accentSoft
            pressed -> c.selection
            else -> Color.Transparent
        },
        if (pressed) Motion.press() else Motion.small(), label = "iconAct",
    )
    Box(
        modifier.size(Space.touch)
            .glassPress(source, enabled, stretch = false, press = press)
            .clip(CircleShape).background(bg)
            .glassGlow(press, c.isDark)
            .combinedClickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .graphicsLayer { alpha = if (enabled) 1f else 0.35f },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = tint ?: if (active) c.accent else c.text, modifier = Modifier.size(size))
    }
}

/**
 * Segmented control (2–5 options): a thumb that springs between segments (glisse segments REST)
 * and lifts while held. Labels stay monochrome; the chosen one is semibold. Where the device bends
 * glass the thumb is a lens lying over the labels: the label under it shows through, bent and
 * fringed at the thumb's ends as it slides, and magnified while the thumb is held.
 */
@Composable
fun <T> SegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Paper.colors
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val glass = glassThumbs()
    val backdrop = remember { HazeState() }
    val pill = GlassShape.Capsule
    val scope = rememberCoroutineScope()
    val choose by rememberUpdatedState(onSelect)
    val opts by rememberUpdatedState(options)
    BoxWithConstraints(
        modifier.height(40.dp).clip(pill).background(c.fill).padding(3.dp),
    ) {
        val w = maxWidth / options.size
        val segPx = constraints.maxWidth.toFloat() / options.size
        val pos = remember { Animatable(index * segPx) }
        var dragging by remember { mutableStateOf(false) }
        var held by remember { mutableStateOf(false) }
        LaunchedEffect(index, segPx) { if (!dragging) pos.animateTo(index * segPx, Motion.select()) }
        val lift by animateFloatAsState(if (held && !Motion.reduced) 1f else 0f, Motion.lift(), label = "segLift")
        val drag by animateFloatAsState(if (dragging && !Motion.reduced) 1f else 0f, Motion.lift(), label = "segDrag")
        val x = with(LocalDensity.current) { pos.value.toDp() }
        // Liquid Glass pressScale: held, the thumb grows; moving, it stretches along its travel with
        // its speed and narrows across it, preserving its volume.
        val dens = LocalDensity.current.density
        val (sx, sy) = GlassModel.pressScale(w.value, 34f, lift, vx = pos.velocity / dens, reduced = Motion.reduced)
        val tw = w * sx
        val tx = x - (tw - w) / 2
        val th = sy.coerceAtMost(1f)
        // Tap a segment, or drag the thumb along: it follows the finger and settles on the nearest
        // segment when let go. A vertical drag is left to the list around it.
        val gestures = Modifier.pointerInput(options.size) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val seg = size.width.toFloat() / opts.size
                val grab = down.position.x - pos.value
                val onThumb = grab in 0f..seg
                held = true
                var moved = false
                var cancelled = false
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (ch.isConsumed && !moved) { cancelled = true; break }
                    val dx = ch.position.x - down.position.x
                    val dy = ch.position.y - down.position.y
                    if (!moved && kotlin.math.abs(dx) > viewConfiguration.touchSlop && kotlin.math.abs(dx) > kotlin.math.abs(dy)) { moved = true; dragging = true }
                    if (moved) {
                        ch.consume()
                        val target = (if (onThumb) ch.position.x - grab else ch.position.x - seg / 2).coerceIn(0f, size.width - seg)
                        // The thumb follows on the track spring, so it has a speed to stretch with.
                        scope.launch { pos.animateTo(target, Motion.select()) }
                    }
                }
                held = false
                if (cancelled) { dragging = false; return@awaitEachGesture }
                val i = if (moved) ((pos.value + seg / 2) / seg).toInt() else (down.position.x / seg).toInt()
                val pick = i.coerceIn(0, opts.lastIndex)
                dragging = false
                scope.launch { pos.animateTo(pick * seg, Motion.select()) }
                choose(opts[pick].first)
            }
        }
        val labels: @Composable () -> Unit = { SegmentLabels(options, index, onSelect) }
        if (glass) {
            // The labels alone make the backdrop; the lens rides on the thumb, its fill laid under the
            // labels inside it, and bends them only while it is dragged. The thumb's own edge is not
            // in the backdrop, so the bend never rings it with split colours.
            Box(Modifier.matchParentSize().glassSource(backdrop)) { labels() }
            Box(
                Modifier.offset(x = tx).width(tw).fillMaxHeight(th).align(Alignment.CenterStart)
                    .shadow(if (c.isDark) 0.dp else 2.dp, pill, ambientColor = c.shadow, spotColor = c.shadow)
                    .clip(pill)
                    .liquidGlass(backdrop, pill, GlassOptics.thumb(c, drag, lifted = lift, under = c.thumb), live = false, epoch = pos.value),
            )
        } else {
            Box(
                Modifier.offset(x = tx).width(tw).fillMaxHeight(th).align(Alignment.CenterStart)
                    .shadow(if (c.isDark) 0.dp else 2.dp, pill, ambientColor = c.shadow, spotColor = c.shadow)
                    .clip(pill)
                    .background(c.thumb),
            )
            labels()
        }
        Box(Modifier.matchParentSize().then(gestures))
    }
}

@Composable
private fun <T> SegmentLabels(options: List<Pair<T, String>>, index: Int, onSelect: (T) -> Unit) {
    val c = Paper.colors
    Row(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (value, label) ->
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .semantics {
                        role = Role.Tab
                        this.selected = i == index
                        onClick(label = label) { onSelect(value); true }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = PaperType.subhead.copy(fontWeight = if (i == index) FontWeight.SemiBold else FontWeight.Medium), color = c.text, maxLines = 1)
            }
        }
    }
}
/** Capsule search field (tinted fill) used in nav bars and pickers. */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = tr("搜索"),
    onSearch: (() -> Unit)? = null,
    autoFocusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    /** Focus the field when it first appears (find bars). */
    autoFocus: Boolean = false,
) {
    val c = Paper.colors
    val ownFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val focusReq = autoFocusRequester ?: ownFocus.takeIf { autoFocus }
    if (autoFocus && autoFocusRequester == null) LaunchedEffect(Unit) { runCatching { ownFocus.requestFocus() } }
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(50)).background(c.fill).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PaperIcons.Search, null, tint = c.placeholder, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = PaperType.body, color = c.placeholder, maxLines = 1)
            BasicTextField(
                value = value, onValueChange = onValueChange, singleLine = true,
                textStyle = PaperType.body.copy(color = c.text), cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
                modifier = Modifier.fillMaxWidth().let { m -> if (focusReq != null) m.then(Modifier.focusRequester(focusReq)) else m }
                    // Hardware keyboards: Enter runs the search instead of reaching other controls.
                    .onPreviewKeyEvent { e ->
                        val enter = e.key == androidx.compose.ui.input.key.Key.Enter || e.key == androidx.compose.ui.input.key.Key.NumPadEnter
                        if (enter && onSearch != null) { if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) onSearch(); true } else false
                    },
            )
        }
        if (value.isNotEmpty()) {
            Box(Modifier.size(36.dp).clip(CircleShape).clickable { onValueChange("") }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(17.dp).clip(CircleShape).background(c.placeholder), contentAlignment = Alignment.Center) {
                    Icon(PaperIcons.Close, tr("清除"), tint = c.surface, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

/** Small pill tag. */
@Composable
fun Tag(text: String, accent: Boolean = false, modifier: Modifier = Modifier) {
    val c = Paper.colors
    Text(
        text, style = PaperType.caption, color = if (accent) c.accentLink else c.text2,
        modifier = modifier.clip(RoundedCornerShape(50)).background(if (accent) c.accentSoft else c.fill).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

@Composable
fun LabeledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    isPassword: Boolean = false,
    error: String? = null,
) {
    val c = Paper.colors
    Column(modifier.fillMaxWidth()) {
        if (label.isNotEmpty()) Text(label, style = PaperType.meta, color = c.text3, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Box(
            Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(Radius.thumb)).background(c.fill)
                .then(if (error != null) Modifier.border(1.dp, c.danger, RoundedCornerShape(Radius.thumb)) else Modifier)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = PaperType.body, color = c.placeholder)
            BasicTextField(
                value = value, onValueChange = onValueChange, singleLine = singleLine,
                textStyle = PaperType.body.copy(color = c.text), cursorBrush = SolidColor(c.accent),
                keyboardOptions = keyboardOptions,
                visualTransformation = if (isPassword) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (error != null) Text(error, style = PaperType.caption, color = c.danger, modifier = Modifier.padding(start = 4.dp, top = 5.dp))
    }
}

@Composable
fun TextStyle.withColor(color: Color) = this.copy(color = color)

val ContentPadding = PaddingValues(horizontal = 16.dp)
