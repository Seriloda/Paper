package com.paper.feature.presentation

import com.paper.core.common.tr
import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.PaperButton
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.slides.AnimTarget
import com.paper.core.engine.slides.Placement
import com.paper.core.engine.slides.SlideData
import com.paper.core.engine.slides.SlideElement
import com.paper.core.engine.slides.SlideRenderer
import com.paper.core.engine.slides.SlideTimeline
import com.paper.core.engine.slides.SlideTransition
import kotlin.math.abs

/*
 * The slideshow plays a presentation as PowerPoint does: each slide comes in with its own
 * transition (fade, push, wipe, split, cover, zoom …), its "with/after previous" effects that start
 * by themselves play as it arrives, and every tap plays the next click's effects — elements fly,
 * fade, wipe, zoom, spin or follow their motion path in, are emphasised, or leave. A tap while an
 * effect is still running finishes it; once a slide's effects are done the next tap moves on.
 * Back (left third, or a swipe right) shows the previous step as it ends, without replaying it.
 * Slides that advance by themselves after a set time do so.
 */

private class TransitionRun(val from: Bitmap?, val to: Bitmap, val spec: SlideTransition)

/** Full-screen slideshow: tap/swipe to advance, system bars hidden, screen kept on. */
@Composable
internal fun PresenterMode(vm: SlidesViewModel, start: Int, onExit: () -> Unit) {
    val doc = vm.doc ?: return
    val renderer = vm.renderer ?: return
    val timelines = remember(doc) { HashMap<Int, SlideTimeline>() }
    fun timeline(i: Int) = timelines.getOrPut(i) { doc.timeline(i) }

    var index by remember { mutableIntStateOf(start) }
    var step by remember { mutableIntStateOf(0) }
    /** Ms into the current step. */
    var t by remember { mutableLongStateOf(0L) }
    /** Bumped to (re)start the clock of the current step. */
    var run by remember { mutableIntStateOf(0) }
    var transition by remember { mutableStateOf<TransitionRun?>(null) }
    var transP by remember { mutableFloatStateOf(1f) }
    var showUi by remember { mutableStateOf(false) }
    var canvasW by remember { mutableIntStateOf(1280) }

    val view = LocalView.current
    val activity = LocalContext.current as? Activity
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        setImmersive(activity, true)
        onDispose { view.keepScreenOn = false; setImmersive(activity, false) }
    }
    BackHandler { onExit() }
    val visible = remember(doc) { (0 until doc.slideCount).filter { !vm.slide(it).hidden }.ifEmpty { listOf(0) } }

    fun placements(data: SlideData): Map<Int, Placement> {
        val out = HashMap<Int, Placement>()
        val sw = doc.slideWidth.toFloat(); val sh = doc.slideHeight.toFloat()
        fun walk(list: List<SlideElement>) {
            for (e in list) {
                val b = e.box
                out[e.id] = Placement((b.x + b.w / 2f) / sw, (b.y + b.h / 2f) / sh, b.w / sw, b.h / sh)
                if (e is SlideElement.Group) walk(e.children)
            }
        }
        walk(data.elements)
        return out
    }

    fun looksFor(i: Int, s: Int, ms: Long): SlideRenderer.LookSource? {
        val tl = timeline(i)
        if (tl.isEmpty) return null
        val data = vm.slide(i)
        val places = placements(data)
        val cache = HashMap<AnimTarget, com.paper.core.engine.slides.ElementLook?>()
        return SlideRenderer.LookSource { target ->
            if (target !in tl.targets) null
            else cache.getOrPut(target) { tl.look(target, s, ms, places[target.shapeId] ?: Placement(0.5f, 0.5f, 0.1f, 0.1f)) }
        }
    }

    fun render(i: Int, s: Int, ms: Long): Bitmap = renderer.renderBitmap(vm.slide(i), canvasW.coerceIn(320, 1920), looksFor(i, s, ms))

    fun goTo(next: Int, withTransition: Boolean) {
        val spec = timeline(next).transition
        val from = if (withTransition && spec != null && spec.kind != "cut" && spec.durationMs > 0) {
            val tl = timeline(index)
            render(index, tl.steps, Long.MAX_VALUE / 8)
        } else null
        index = next
        step = 0
        t = 0L
        if (from != null && spec != null) {
            transition = TransitionRun(from, render(next, 0, 0L), spec)
            transP = 0f
        } else transition = null
        run++
    }

    fun forward() {
        if (transition != null) { transP = 1f; transition = null; run++; return }
        val tl = timeline(index)
        val len = tl.stepLengthMs(step)
        if (t < len && !tl.loops(step)) { t = len; return }
        if (step < tl.steps) { step++; t = 0L; run++; return }
        val pos = visible.indexOf(index).let { if (it < 0) visible.indexOfFirst { v -> v >= index }.coerceAtLeast(0) else it }
        if (pos + 1 >= visible.size) { onExit(); return }
        goTo(visible[pos + 1], withTransition = true)
    }

    fun back() {
        transition = null
        if (step > 0) { step--; t = timeline(index).stepLengthMs(step); run++; return }
        val pos = visible.indexOf(index)
        if (pos <= 0) return
        index = visible[pos - 1]
        val tl = timeline(index)
        step = tl.steps
        t = tl.stepLengthMs(step)
        run++
    }

    // The clock: the transition first, then the current step's effects; then, if the slide moves on
    // by itself after a set time, it does.
    LaunchedEffect(index, step, run) {
        transition?.let { tr ->
            val startAt = withFrameMillis { it }
            while (true) {
                val now = withFrameMillis { it }
                transP = ((now - startAt).toFloat() / tr.spec.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)
                if (transP >= 1f) break
            }
            transition = null
        }
        val tl = timeline(index)
        val len = tl.stepLengthMs(step)
        val loops = tl.loops(step)
        if (t < len || loops) {
            val from = t
            val startAt = withFrameMillis { it }
            while (true) {
                val now = withFrameMillis { it }
                t = from + (now - startAt)
                if (t >= len && !loops) { t = len; break }
            }
        }
        val auto = tl.transition?.advanceAfterMs
        if (step >= tl.steps && auto != null) {
            kotlinx.coroutines.delay((auto - len).coerceAtLeast(0L))
            forward()
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { p -> if (p.x < size.width * 0.3f) back() else forward() }, onLongPress = { showUi = !showUi })
            }
            .pointerInput(Unit) {
                var acc = 0f
                detectHorizontalDragGestures(onDragEnd = { if (abs(acc) > 80) { if (acc < 0) forward() else back() }; acc = 0f }) { _, d -> acc += d }
            },
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val ratio = doc.slideHeight.toFloat() / doc.slideWidth
            val w = minOf(maxWidth, maxHeight / ratio)
            val tr = transition
            val data = vm.slide(index)
            val s = step; val ms = t; val p = transP
            Canvas(Modifier.size(w, w * ratio)) {
                canvasW = size.width.toInt()
                drawIntoCanvas { c ->
                    if (tr != null) renderer.drawTransition(c.nativeCanvas, tr.from, tr.to, tr.spec, p, size.width, size.height)
                    else renderer.draw(c.nativeCanvas, data, size.width, looks = looksFor(index, s, ms))
                }
            }
        }
        val tl = timeline(index)
        val stepNote = if (tl.steps > 0) tr(" · 动画 %s/%s", step, tl.steps) else ""
        Text("${index + 1} / ${doc.slideCount}$stepNote", style = PaperType.caption, color = Color.White.copy(alpha = 0.5f), modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
        if (showUi) Row(Modifier.align(Alignment.TopEnd).padding(16.dp)) {
            PaperButton(tr("结束放映"), onExit, style = ButtonStyle.Secondary, icon = PaperIcons.Close)
        }
        if (!showUi) Text(tr("轻点右侧播放下一个动画或下一页 · 左侧上一步 · 长按显示菜单"), style = PaperType.caption, color = Color.White.copy(alpha = 0.35f), modifier = Modifier.align(Alignment.BottomStart).padding(16.dp))
    }
}
