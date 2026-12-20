package com.paper.feature.pdf

import com.paper.core.common.tr
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.text.TextPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.paper.core.engine.pdf.DisplayAnnot
import com.paper.core.engine.pdf.MarkupKind
import com.paper.core.engine.pdf.NPoint
import com.paper.core.engine.pdf.NRect
import com.paper.core.engine.pdf.PdfEdit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

val InvertFilter = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))

/** Current tool settings shared by all pages. */
class ToolState {
    var tool by mutableStateOf(Tool.NONE)
    var color by mutableIntStateOf(0xFFFFD60A.toInt())
    var inkColor by mutableIntStateOf(0xFFFF3B30.toInt())
    var inkWidth by mutableStateOf(2.5f)
    /** Image waiting to be placed (signature / picture): PNG bytes + aspect (h/w). */
    var placing by mutableStateOf<Pair<ByteArray, Float>?>(null)
}

/**
 * One page: system-rendered bitmap + existing annotations + pending (unsaved) edits + search hits,
 * with tool gestures (markup drag snapping to text, ink, tap-to-place text/images).
 */
@Composable
fun PdfPageView(
    vm: PdfViewModel,
    page: Int,
    width: Dp,
    dark: Boolean,
    tools: ToolState,
    highlightHits: Boolean,
    onTapText: (Int, NPoint) -> Unit,
    onPlace: (Int, NPoint) -> Unit,
    onTapPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val r = vm.renderer ?: return
    val density = LocalDensity.current
    val ratio = r.ratio(page)
    val wPx = with(density) { width.toPx() }
    val hPx = wPx * ratio
    val height = with(density) { hPx.toDp() }
    // Render at a quantised width so small zoom changes reuse bitmaps.
    val target = (((wPx / 256f).toInt() + 1) * 256).coerceAtMost(3072)
    var bmp by remember(vm.gen, page) { mutableStateOf<ImageBitmap?>(r.cached(page, target)?.asImageBitmap()) }
    LaunchedEffect(vm.gen, page, target) {
        if (bmp == null) delay(16) else delay(220)
        r.render(page, target)?.let { bmp = it.asImageBitmap() }
    }
    var annotTick by remember { mutableIntStateOf(0) }
    val annots = remember(vm.gen, page, annotTick) { vm.annotations(page) { annotTick++ } }
    val pendingHere = vm.pending.filter { it.page == page }
    val hits = if (highlightHits) vm.hits.filter { it.page == page } else emptyList()
    val pageWPt = r.widths.getOrElse(page) { 0f }.takeIf { it > 0 } ?: 595f

    // live gesture state
    var liveStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var liveRects by remember { mutableStateOf<List<NRect>>(emptyList()) }
    val scope = rememberCoroutineScope()
    val tool = tools.tool
    var pageChars by remember(vm.gen, page) { mutableStateOf<List<NRect>?>(null) }
    val markupTool = tool == Tool.HIGHLIGHT || tool == Tool.UNDERLINE || tool == Tool.STRIKE
    LaunchedEffect(markupTool, vm.gen, page) { if (markupTool && pageChars == null) pageChars = vm.charRects(page) }

    Box(modifier.size(width, height).background(Color.White)) {
        bmp?.let { Image(it, tr("第 %s 页", page + 1), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = if (dark) InvertFilter else null) }
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(tool, page, vm.gen, tools.placing) {
                    detectTapGestures(onTap = { p ->
                        val n = NPoint(p.x / size.width, p.y / size.height)
                        when {
                            tools.placing != null -> onPlace(page, n)
                            tool == Tool.TEXT || tool == Tool.TEXTBOX -> onTapText(page, n)
                            else -> onTapPage()
                        }
                    })
                }
                .then(
                    if (tool == Tool.INK || tool == Tool.HIGHLIGHT || tool == Tool.UNDERLINE || tool == Tool.STRIKE) Modifier.pointerInput(tool, page, vm.gen, pageChars) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val pts = arrayListOf(down.position)
                            var moved = false
                            val chars = if (tool != Tool.INK) pageChars.orEmpty() else emptyList()
                            do {
                                val ev = awaitPointerEvent()
                                if (ev.changes.size > 1) break
                                val ch = ev.changes.first()
                                if (ch.positionChanged()) {
                                    if (!moved && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop / 2) moved = true
                                    if (moved) {
                                        ch.consume()
                                        pts += ch.position
                                        if (tool == Tool.INK) liveStroke = pts.toList()
                                        else liveRects = selectChars(chars, NPoint(down.position.x / size.width, down.position.y / size.height), NPoint(ch.position.x / size.width, ch.position.y / size.height))
                                    }
                                }
                            } while (ev.changes.any { it.pressed })
                            if (moved) {
                                if (tool == Tool.INK) {
                                    val stroke = simplify(pts).map { NPoint(it.x / size.width, it.y / size.height) }
                                    vm.addEdit(PdfEdit.Ink(page, listOf(stroke), tools.inkColor, tools.inkWidth))
                                } else {
                                    if (chars.isEmpty()) vm.message = (if (pageChars == null) tr("正在分析本页文字，请稍后再试") else tr("此页没有可选择的文字（可能是扫描件），请改用画笔标注")) to true
                                    else if (liveRects.isNotEmpty()) {
                                        val kind = when (tool) { Tool.UNDERLINE -> MarkupKind.UNDERLINE; Tool.STRIKE -> MarkupKind.STRIKE; else -> MarkupKind.HIGHLIGHT }
                                        vm.addEdit(PdfEdit.Markup(page, kind, liveRects, if (kind == MarkupKind.HIGHLIGHT) tools.color else tools.inkColor))
                                    }
                                }
                            }
                            liveStroke = emptyList(); liveRects = emptyList()
                        }
                    } else Modifier,
                ),
        ) {
            val w = size.width; val h = size.height
            val ptScale = w / pageWPt
            // existing annotations & form values
            for (a in annots) drawDisplayAnnot(a, w, h, ptScale)
            // pending edits
            for (e in pendingHere) drawPending(e, w, h, ptScale)
            // search hits
            for (hit in hits) for (rr in hit.rects) drawRect(Color(0x66FF9500), Offset(rr.l * w, rr.t * h), Size((rr.r - rr.l) * w, (rr.b - rr.t) * h))
            // live gesture
            if (liveStroke.size > 1) {
                val path = Path().apply { moveTo(liveStroke[0].x, liveStroke[0].y); liveStroke.drop(1).forEach { lineTo(it.x, it.y) } }
                drawPath(path, Color(tools.inkColor), style = Stroke(tools.inkWidth * ptScale, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            for (rr in liveRects) drawRect(Color(0x553478F6), Offset(rr.l * w, rr.t * h), Size((rr.r - rr.l) * w, (rr.b - rr.t) * h))
        }
    }
    @Suppress("UNUSED_VARIABLE") val u = scope to abs(0)
}

private fun DrawScope.drawDisplayAnnot(a: DisplayAnnot, w: Float, h: Float, ptScale: Float) {
    when (a) {
        is DisplayAnnot.Markup -> for (r in a.rects) {
            val col = Color(a.color)
            when (a.subtype) {
                "Highlight" -> drawRect(col.copy(alpha = 0.4f), Offset(r.l * w, r.t * h), Size((r.r - r.l) * w, (r.b - r.t) * h))
                "StrikeOut" -> { val y = (r.t + r.b) / 2 * h; drawLine(col, Offset(r.l * w, y), Offset(r.r * w, y), 1.5f * ptScale) }
                else -> { val y = r.b * h - ptScale; drawLine(col, Offset(r.l * w, y), Offset(r.r * w, y), 1.2f * ptScale) }
            }
        }
        is DisplayAnnot.Ink -> for (s in a.strokes) {
            if (s.isEmpty()) continue
            val path = Path().apply { moveTo(s[0].x * w, s[0].y * h); s.drop(1).forEach { lineTo(it.x * w, it.y * h) } }
            drawPath(path, Color(a.color), style = Stroke(maxOf(1f, a.widthRatio * w), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        is DisplayAnnot.Shape -> {
            val tl = Offset(a.rect.l * w, a.rect.t * h); val sz = Size((a.rect.r - a.rect.l) * w, (a.rect.b - a.rect.t) * h)
            when (a.subtype) {
                "Circle" -> drawOval(Color(a.color), tl, sz, style = Stroke(1.2f * ptScale))
                "Square" -> drawRect(Color(a.color), tl, sz, style = Stroke(1.2f * ptScale))
                "FreeText" -> drawIntoCanvas { cv ->
                    val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f * ptScale; color = android.graphics.Color.BLACK }
                    (a.text ?: "").split('\n').forEachIndexed { i, l -> cv.nativeCanvas.drawText(l, tl.x + 2, tl.y + tp.textSize * (i + 1), tp) }
                }
                else -> drawRect(Color(a.color), tl, sz, style = Stroke(1f * ptScale))
            }
        }
        is DisplayAnnot.Note -> drawRect(Color(0xFFFFCC00), Offset(a.rect.l * w, a.rect.t * h), Size(14f * ptScale, 14f * ptScale))
        is DisplayAnnot.Field -> if (a.value.isNotEmpty()) drawIntoCanvas { cv ->
            val rh = (a.rect.b - a.rect.t) * h
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = (rh * 0.7f).coerceIn(6f * ptScale, 14f * ptScale); color = 0xFF1D1D1F.toInt() }
            cv.nativeCanvas.save()
            cv.nativeCanvas.clipRect(a.rect.l * w, a.rect.t * h, a.rect.r * w, a.rect.b * h)
            cv.nativeCanvas.drawText(a.value, a.rect.l * w + 2 * ptScale, a.rect.t * h + rh / 2 + tp.textSize / 3, tp)
            cv.nativeCanvas.restore()
        }
    }
}

private val decodedCache = object : android.util.LruCache<Int, android.graphics.Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: Int, value: android.graphics.Bitmap) = value.byteCount
}

private fun DrawScope.drawPending(e: PdfEdit, w: Float, h: Float, ptScale: Float) {
    when (e) {
        is PdfEdit.Markup -> drawDisplayAnnot(DisplayAnnot.Markup(e.kind.subtype, e.rects, e.color), w, h, ptScale)
        is PdfEdit.Ink -> drawDisplayAnnot(DisplayAnnot.Ink(e.strokes, e.color, e.widthPt * ptScale / w), w, h, ptScale)
        is PdfEdit.Text -> drawIntoCanvas { cv ->
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = e.sizePt * ptScale; color = e.color or 0xFF000000.toInt() }
            val lines = e.text.split('\n')
            val x = e.at.x * w; var y = e.at.y * h + e.sizePt * ptScale
            val lineH = e.sizePt * 1.25f * ptScale
            if (e.boxed) {
                val maxW = lines.maxOf { tp.measureText(it) }
                cv.nativeCanvas.drawRect(x - 4 * ptScale, e.at.y * h - 4 * ptScale + e.sizePt * ptScale * 0.2f, x + maxW + 4 * ptScale, e.at.y * h + lineH * lines.size + 4 * ptScale, Paint().apply { style = Paint.Style.STROKE; color = e.color or 0xFF000000.toInt(); strokeWidth = 0.8f * ptScale })
            }
            for (l in lines) { cv.nativeCanvas.drawText(l, x, y, tp); y += lineH }
        }
        is PdfEdit.Image -> drawIntoCanvas { cv ->
            val key = System.identityHashCode(e.png)
            val bmp = decodedCache.get(key) ?: BitmapFactory.decodeByteArray(e.png, 0, e.png.size)?.also { decodedCache.put(key, it) } ?: return@drawIntoCanvas
            cv.nativeCanvas.drawBitmap(bmp, null, android.graphics.RectF(e.rect.l * w, e.rect.t * h, e.rect.r * w, e.rect.b * h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }
}

/** Chars between the nearest char to [a] and to [b] (reading order), merged per line. */
fun selectChars(chars: List<NRect>, a: NPoint, b: NPoint): List<NRect> {
    if (chars.isEmpty()) return emptyList()
    fun nearest(p: NPoint): Int = chars.indices.minBy { i ->
        val r = chars[i]
        val dx = if (p.x < r.l) r.l - p.x else if (p.x > r.r) p.x - r.r else 0f
        val dy = if (p.y < r.t) r.t - p.y else if (p.y > r.b) p.y - r.b else 0f
        dy * 4 + dx
    }
    val i = nearest(a); val j = nearest(b)
    val sel = chars.subList(minOf(i, j), maxOf(i, j) + 1)
    val out = ArrayList<NRect>()
    for (r in sel) {
        val last = out.lastOrNull()
        if (last != null && abs(last.t - r.t) < (r.b - r.t) * 0.6f && r.l <= last.r + 0.03f && r.l >= last.l - 0.01f) out[out.lastIndex] = NRect(minOf(last.l, r.l), minOf(last.t, r.t), maxOf(last.r, r.r), maxOf(last.b, r.b))
        else out += r
    }
    return out
}

/** Drops points closer than 1.5px to keep ink light. */
private fun simplify(pts: List<Offset>): List<Offset> {
    val out = ArrayList<Offset>()
    for (p in pts) if (out.isEmpty() || (p - out.last()).getDistance() > 1.5f) out += p
    return out
}

@Suppress("unused") private fun keep() = Alignment.Center
