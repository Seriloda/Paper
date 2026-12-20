package com.paper.feature.spreadsheet

import com.paper.core.common.tr
import androidx.compose.ui.draw.clipToBounds

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.paper.core.engine.sheet.CellRange
import com.paper.core.engine.sheet.HAlign
import com.paper.core.engine.sheet.Merged
import com.paper.core.engine.sheet.SheetDoc
import com.paper.core.engine.sheet.VAlign
import com.paper.core.engine.word.PFont
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

const val MAX_ROWS = 1_048_576
const val MAX_COLS = 16_384

/** Column/row positions at zoom 1 (device px). Positions scale with [zoom] at use time. */
class GridGeometry(
    private val colLeft: FloatArray,
    private val rowTop: FloatArray,
    val headerW: Float,
    val headerH: Float,
    val frozenRows: Int,
    val frozenCols: Int,
    val zoom: Float,
) {
    val nCols get() = colLeft.size - 1
    val nRows get() = rowTop.size - 1
    fun left(c: Int) = colLeft[c.coerceIn(0, nCols)] * zoom
    fun top(r: Int) = rowTop[r.coerceIn(0, nRows)] * zoom
    val totalW get() = colLeft[nCols] * zoom
    val totalH get() = rowTop[nRows] * zoom
    val frozenW get() = left(frozenCols)
    val frozenH get() = top(frozenRows)

    private fun search(a: FloatArray, v: Float): Int {
        var lo = 0; var hi = a.size - 2
        while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (a[mid] <= v) lo = mid else hi = mid - 1 }
        return lo
    }
    fun colAt(x: Float) = search(colLeft, x / zoom)
    fun rowAt(y: Float) = search(rowTop, y / zoom)

    fun screenX(c: Int, scrollX: Float) = headerW + left(c) - if (c < frozenCols) 0f else scrollX
    fun screenY(r: Int, scrollY: Float) = headerH + top(r) - if (r < frozenRows) 0f else scrollY

    /** Cell under a screen point (outside headers). */
    fun cellAt(x: Float, y: Float, scrollX: Float, scrollY: Float): Pair<Int, Int> {
        val lx = x - headerW; val ly = y - headerH
        val c = if (lx < frozenW) colAt(lx) else colAt(lx + scrollX)
        val r = if (ly < frozenH) rowAt(ly) else rowAt(ly + scrollY)
        return r to c
    }

    companion object {
        fun build(doc: SheetDoc, s: Int, density: Float, zoom: Float, extraRows: Int, extraCols: Int, headerW: Float, headerH: Float, useFreeze: Boolean = true): GridGeometry {
            val (fr, fc) = if (useFreeze) runCatching { doc.freeze(s) }.getOrDefault(0 to 0) else 0 to 0
            val nRows = min(MAX_ROWS, max(doc.lastRow(s) + 1, 0) + extraRows)
            val nCols = min(MAX_COLS, max(doc.lastCol(s) + 1, 0) + extraCols)
            val cl = FloatArray(nCols + 1)
            for (c in 0 until nCols) cl[c + 1] = cl[c] + if (doc.isColHidden(s, c)) 0f else doc.colWidthPx(s, c) * density
            val rt = FloatArray(nRows + 1)
            val defH = doc.sheet(s).defaultRowHeightInPoints
            val sheet = doc.sheet(s)
            for (r in 0 until nRows) {
                val row = sheet.getRow(r)
                val h = when { row == null -> defH; row.zeroHeight -> 0f; else -> row.heightInPoints }
                rt[r + 1] = rt[r] + h * 1.3333f * density
            }
            return GridGeometry(cl, rt, headerW, headerH, min(fr, nRows), min(fc, nCols), zoom)
        }
    }
}

@Stable
class GridState {
    var scrollX by mutableFloatStateOf(0f)
    var scrollY by mutableFloatStateOf(0f)
    var zoom by mutableFloatStateOf(1f)
    var extraRows by mutableIntStateOf(120)
    var extraCols by mutableIntStateOf(26)
    var width by mutableFloatStateOf(0f)
    var height by mutableFloatStateOf(0f)
    var geo: GridGeometry? = null

    fun clamp() {
        val g = geo ?: return
        val maxX = max(0f, g.totalW - (width - g.headerW))
        val maxY = max(0f, g.totalH - (height - g.headerH))
        scrollX = scrollX.coerceIn(0f, maxX)
        scrollY = scrollY.coerceIn(0f, maxY)
        // Grow the virtual sheet as the user approaches its edge.
        if (scrollY > maxY - height && g.nRows < MAX_ROWS) extraRows += 200
        if (scrollX > maxX - width && g.nCols < MAX_COLS) extraCols += 13
    }

    /** Scrolls so cell (r, c) is fully visible. */
    fun reveal(r: Int, c: Int, bottomPadding: Float = 0f) {
        val g = geo ?: return
        val vw = width - g.headerW; val vh = height - g.headerH - bottomPadding
        if (c >= g.frozenCols) {
            val l = g.left(c) - g.frozenW; val rr = g.left(c + 1)
            if (l < scrollX) scrollX = l
            else if (rr - scrollX > vw) scrollX = rr - vw
        }
        if (r >= g.frozenRows) {
            val t = g.top(r) - g.frozenH; val b = g.top(r + 1)
            if (t < scrollY) scrollY = t
            else if (b - scrollY > vh) scrollY = b - vh
        }
        clamp()
    }
}

internal class Paints(density: Float) {
    val fill = Paint()
    val grid = Paint().apply { color = 0xFFE1E1E6.toInt(); strokeWidth = 1f }
    val border = Paint().apply { color = 0xFF1D1D1F.toInt(); strokeWidth = max(1f, density * 0.8f) }
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    val header = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * density; textAlign = Paint.Align.CENTER }
    val sel = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 2f * density; isAntiAlias = true }
    val selFill = Paint()
    val handle = Paint(Paint.ANTI_ALIAS_FLAG)
    private val faces = HashMap<String, Typeface>()
    fun face(name: String?, bold: Boolean, italic: Boolean): Typeface {
        val style = (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0)
        val fam = name?.let { PFont.systemFamily(it) } ?: "sans-serif"
        return faces.getOrPut("$fam|$style") { Typeface.create(fam, style) }
    }
}

data class GridColors(val accent: Int, val header: Int, val headerText: Int, val headerSel: Int, val headerLine: Int, val bg: Int)

/**
 * Spreadsheet canvas: frozen panes, merged cells, fills, borders, text alignment/overflow/wrap,
 * selection with drag handle, header resizing, pinch zoom and fling scrolling.
 */
@Composable
fun SheetGrid(
    vm: SheetViewModel,
    state: GridState,
    colors: GridColors,
    editingCell: Pair<Int, Int>?,
    modifier: Modifier = Modifier,
    onTap: (Int, Int) -> Unit,
    onDoubleTap: (Int, Int) -> Unit,
    onLongPress: (Int, Int) -> Unit,
    onColumnHeader: (Int) -> Unit,
    onRowHeader: (Int) -> Unit,
    onResized: () -> Unit,
) {
    val density = LocalDensity.current.density
    val paints = remember { Paints(density) }
    val scope = rememberCoroutineScope()
    var fling by remember { mutableStateOf<Job?>(null) }
    val headerW = 42f * density
    val headerH = 26f * density
    val doc = vm.doc ?: return

    // Geometry depends on content version, sheet, zoom and virtual extent.
    val geo = remember(vm.version, vm.sheetIndex, state.zoom, state.extraRows, state.extraCols) {
        GridGeometry.build(doc, vm.sheetIndex, density, state.zoom, state.extraRows, state.extraCols, headerW, headerH)
    }
    state.geo = geo

    ComposeCanvas(
        modifier
            // Cells scrolled above the grid must not paint over the formula bar.
            .clipToBounds()
            .onSizeChanged { state.width = it.width.toFloat(); state.height = it.height.toFloat(); state.clamp() }
            .pointerInput(geo) {
                detectTapGestures(
                    onTap = { p -> fling?.cancel(); hit(geo, state, p)?.let { (r, c) -> if (r < 0) onColumnHeader(c) else if (c < 0) onRowHeader(r) else onTap(r, c) } },
                    onDoubleTap = { p -> hit(geo, state, p)?.let { (r, c) -> if (r >= 0 && c >= 0) onDoubleTap(r, c) } },
                    onLongPress = { p -> hit(geo, state, p)?.let { (r, c) -> if (r >= 0 && c >= 0) onLongPress(r, c) } },
                )
            }
            .pointerInput(geo) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fling?.cancel()
                    val p = down.position
                    val sel = vm.selection
                    // 1) selection handle
                    val hx = geo.screenX(sel.c2 + 1, state.scrollX); val hy = geo.screenY(sel.r2 + 1, state.scrollY)
                    val onHandle = abs(p.x - hx) < 22 * density && abs(p.y - hy) < 22 * density && p.x > headerW && p.y > headerH
                    // 2) header boundary resize
                    val resizeCol = if (p.y < headerH && p.x > headerW) boundaryCol(geo, state, p.x, 10 * density) else -1
                    val resizeRow = if (p.x < headerW && p.y > headerH) boundaryRow(geo, state, p.y, 8 * density) else -1
                    when {
                        onHandle -> {
                            down.consume()
                            val (ar, ac) = sel.r1 to sel.c1
                            do {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.first()
                                if (ch.positionChanged()) {
                                    val (r, c) = geo.cellAt(ch.position.x.coerceAtLeast(headerW + 1), ch.position.y.coerceAtLeast(headerH + 1), state.scrollX, state.scrollY)
                                    vm.selection = CellRange(min(ar, r), min(ac, c), max(ar, r), max(ac, c))
                                    // edge auto-scroll
                                    if (ch.position.y > state.height - 40 * density) state.scrollY += 18 * density
                                    if (ch.position.x > state.width - 30 * density) state.scrollX += 18 * density
                                    state.clamp()
                                    ch.consume()
                                }
                            } while (ev.changes.any { it.pressed })
                        }
                        resizeCol >= 0 || resizeRow >= 0 -> {
                            down.consume()
                            var last = p
                            var total = 0f
                            do {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.first()
                                if (ch.positionChanged()) {
                                    total += if (resizeCol >= 0) ch.position.x - last.x else ch.position.y - last.y
                                    last = ch.position
                                    ch.consume()
                                    resizePreview = Triple(resizeCol, resizeRow, total)
                                }
                            } while (ev.changes.any { it.pressed })
                            resizePreview = null
                            if (abs(total) > 2) {
                                vm.edit { d, s ->
                                    if (resizeCol >= 0) d.setColWidthPx(s, resizeCol, max(8f, (geo.left(resizeCol + 1) - geo.left(resizeCol) + total) / geo.zoom / density))
                                    else d.setRowHeightPt(s, resizeRow, max(4f, (geo.top(resizeRow + 1) - geo.top(resizeRow) + total) / geo.zoom / density / 1.3333f))
                                }
                                onResized()
                            }
                        }
                        else -> {
                            val tracker = VelocityTracker()
                            tracker.addPosition(down.uptimeMillis, down.position)
                            var moved = 0f
                            var panning = false
                            do {
                                val ev = awaitPointerEvent()
                                val pointers = ev.changes.count { it.pressed }
                                val pan = ev.calculatePan()
                                val zoomCh = ev.calculateZoom()
                                if (!panning) {
                                    moved += pan.getDistance()
                                    if (moved > slop || pointers > 1) panning = true
                                }
                                if (panning) {
                                    if (pointers > 1 && zoomCh != 1f) {
                                        val cen = ev.calculateCentroid()
                                        val old = state.zoom
                                        val nz = (old * zoomCh).coerceIn(0.4f, 3f)
                                        val cx = cen.x - headerW; val cy = cen.y - headerH
                                        state.scrollX = (state.scrollX + cx) / old * nz - cx
                                        state.scrollY = (state.scrollY + cy) / old * nz - cy
                                        state.zoom = nz
                                    }
                                    state.scrollX -= pan.x; state.scrollY -= pan.y
                                    state.clamp()
                                    ev.changes.forEach { it.consume() }
                                }
                                ev.changes.firstOrNull()?.let { if (pointers == 1) tracker.addPosition(it.uptimeMillis, it.position) }
                            } while (ev.changes.any { it.pressed })
                            if (panning) {
                                val v = tracker.calculateVelocity()
                                fling = scope.launch {
                                    var lastX = 0f; var lastY = 0f
                                    val sx = AnimationState(0f, -v.x); val sy = AnimationState(0f, -v.y)
                                    launch { sx.animateDecay(exponentialDecay(frictionMultiplier = 1.6f)) { state.scrollX += value - lastX; lastX = value; state.clamp() } }
                                    launch { sy.animateDecay(exponentialDecay(frictionMultiplier = 1.6f)) { state.scrollY += value - lastY; lastY = value; state.clamp() } }
                                }
                            }
                        }
                    }
                }
            },
    ) {
        @Suppress("UNUSED_VARIABLE") val v = vm.version
        val sx = state.scrollX; val sy = state.scrollY
        val sel = vm.selection
        val preview = resizePreview
        drawIntoCanvas { cv -> render(cv.nativeCanvas, vm, geo, paints, colors, size.width, size.height, sx, sy, sel, editingCell, density, preview) }
    }
}

/** Live preview while dragging a header boundary: (col, row, delta px). */
private var resizePreview by mutableStateOf<Triple<Int, Int, Float>?>(null)

/** (-1, c) = column header, (r, -1) = row header, (r, c) = cell. */
private fun hit(g: GridGeometry, s: GridState, p: Offset): Pair<Int, Int>? {
    if (p.x < g.headerW && p.y < g.headerH) return null
    val (r, c) = g.cellAt(max(p.x, g.headerW + 1), max(p.y, g.headerH + 1), s.scrollX, s.scrollY)
    return when {
        p.y < g.headerH -> -1 to c
        p.x < g.headerW -> r to -1
        else -> r to c
    }
}

private fun boundaryCol(g: GridGeometry, s: GridState, x: Float, tol: Float): Int {
    val c = g.cellAt(x, g.headerH + 1, s.scrollX, s.scrollY).second
    for (cand in listOf(c, c - 1)) if (cand >= 0 && abs(g.screenX(cand + 1, s.scrollX) - x) < tol) return cand
    return -1
}

private fun boundaryRow(g: GridGeometry, s: GridState, y: Float, tol: Float): Int {
    val r = g.cellAt(g.headerW + 1, y, s.scrollX, s.scrollY).first
    for (cand in listOf(r, r - 1)) if (cand >= 0 && abs(g.screenY(cand + 1, s.scrollY) - y) < tol) return cand
    return -1
}

private fun render(
    nc: Canvas, vm: SheetViewModel, g: GridGeometry, p: Paints, col: GridColors, w: Float, h: Float,
    sx: Float, sy: Float, sel: CellRange, editing: Pair<Int, Int>?, density: Float, preview: Triple<Int, Int, Float>?,
) {
    nc.drawColor(0xFFFFFFFF.toInt())
    val fr = g.frozenRows; val fc = g.frozenCols
    // visible index ranges
    val mainR1 = max(fr, g.rowAt(sy + g.frozenH)); val mainR2 = min(g.nRows - 1, g.rowAt(sy + h - g.headerH))
    val mainC1 = max(fc, g.colAt(sx + g.frozenW)); val mainC2 = min(g.nCols - 1, g.colAt(sx + w - g.headerW))
    val rowParts = buildList { if (fr > 0) add(0 until fr); if (mainR1 <= mainR2) add(mainR1..mainR2) }
    val colParts = buildList { if (fc > 0) add(0 until fc); if (mainC1 <= mainC2) add(mainC1..mainC2) }
    val merged = vm.mergedRegions()

    for (rows in rowParts) for (cols in colParts) {
        if (rows.isEmpty() || cols.isEmpty()) continue
        val frozenR = rows.first < fr; val frozenC = cols.first < fc
        val clipL = g.headerW + if (frozenC) 0f else g.frozenW
        val clipT = g.headerH + if (frozenR) 0f else g.frozenH
        val clipR = if (frozenC) g.headerW + g.frozenW else w
        val clipB = if (frozenR) g.headerH + g.frozenH else h
        nc.save()
        nc.clipRect(clipL, clipT, clipR, clipB)
        drawRegion(nc, vm, g, p, rows, cols, sx, sy, merged, density)
        nc.restore()
    }

    // frozen pane separators
    if (fr > 0) { p.fill.color = 0xFFB0B0B8.toInt(); nc.drawRect(0f, g.headerH + g.frozenH - density * 0.5f, w, g.headerH + g.frozenH + density * 0.5f, p.fill) }
    if (fc > 0) { p.fill.color = 0xFFB0B0B8.toInt(); nc.drawRect(g.headerW + g.frozenW - density * 0.5f, 0f, g.headerW + g.frozenW + density * 0.5f, h, p.fill) }

    // selection
    nc.save()
    nc.clipRect(g.headerW, g.headerH, w, h)
    val selExpanded = expandToMerged(sel, merged)
    val l = g.screenX(selExpanded.c1, sx); val t = g.screenY(selExpanded.r1, sy)
    val r = g.screenX(selExpanded.c2 + 1, sx); val b = g.screenY(selExpanded.r2 + 1, sy)
    if (selExpanded.rows > 1 || selExpanded.cols > 1) {
        p.selFill.color = (col.accent and 0x00FFFFFF) or 0x1F000000
        nc.drawRect(l, t, r, b, p.selFill)
        // active cell stays clear
    }
    p.sel.color = col.accent
    nc.drawRect(l, t, r, b, p.sel)
    if (editing == null) {
        p.handle.color = 0xFFFFFFFF.toInt(); nc.drawCircle(r, b, 6.5f * density, p.handle)
        p.handle.color = col.accent; nc.drawCircle(r, b, 4.5f * density, p.handle)
    } else {
        val (er, ec) = editing
        val em = expandToMerged(CellRange.single(er, ec), merged)
        p.sel.strokeWidth = 3f * density
        nc.drawRect(g.screenX(em.c1, sx), g.screenY(em.r1, sy), g.screenX(em.c2 + 1, sx), g.screenY(em.r2 + 1, sy), p.sel)
        p.sel.strokeWidth = 2f * density
    }
    nc.restore()

    // headers
    p.fill.color = col.header
    nc.drawRect(0f, 0f, w, g.headerH, p.fill)
    nc.drawRect(0f, 0f, g.headerW, h, p.fill)
    p.header.color = col.headerText
    val hLine = Paint().apply { color = col.headerLine; strokeWidth = 1f }
    for (cols in colParts) {
        nc.save(); nc.clipRect(g.headerW + if (cols.first < fc) 0f else g.frozenW, 0f, if (cols.first < fc) g.headerW + g.frozenW else w, g.headerH)
        for (c in cols) {
            val x1 = g.screenX(c, sx); val x2 = g.screenX(c + 1, sx)
            if (x2 - x1 < 1f) continue
            if (c in sel.c1..sel.c2) { p.fill.color = col.headerSel; nc.drawRect(x1, 0f, x2, g.headerH, p.fill) }
            nc.drawLine(x2, 0f, x2, g.headerH, hLine)
            if (x2 - x1 > 14 * density) nc.drawText(SheetDoc.colName(c), (x1 + x2) / 2, g.headerH / 2 + p.header.textSize / 3, p.header)
        }
        nc.restore()
    }
    for (rows in rowParts) {
        nc.save(); nc.clipRect(0f, g.headerH + if (rows.first < fr) 0f else g.frozenH, g.headerW, if (rows.first < fr) g.headerH + g.frozenH else h)
        for (rr in rows) {
            val y1 = g.screenY(rr, sy); val y2 = g.screenY(rr + 1, sy)
            if (y2 - y1 < 1f) continue
            if (rr in sel.r1..sel.r2) { p.fill.color = col.headerSel; nc.drawRect(0f, y1, g.headerW, y2, p.fill) }
            nc.drawLine(0f, y2, g.headerW, y2, hLine)
            if (y2 - y1 > 9 * density) nc.drawText((rr + 1).toString(), g.headerW / 2, (y1 + y2) / 2 + p.header.textSize / 3, p.header)
        }
        nc.restore()
    }
    p.fill.color = col.header; nc.drawRect(0f, 0f, g.headerW, g.headerH, p.fill)
    nc.drawLine(0f, g.headerH, w, g.headerH, hLine)
    nc.drawLine(g.headerW, 0f, g.headerW, h, hLine)

    // resize preview line
    if (preview != null) {
        p.fill.color = col.accent
        if (preview.first >= 0) { val x = g.screenX(preview.first + 1, sx) + preview.third; nc.drawRect(x - density, 0f, x + density, h, p.fill) }
        else { val y = g.screenY(preview.second + 1, sy) + preview.third; nc.drawRect(0f, y - density, w, y + density, p.fill) }
    }
}

private fun expandToMerged(r: CellRange, merged: List<Merged>): CellRange {
    var cur = r
    var changed = true
    var guard = 0
    while (changed && guard++ < 8) {
        changed = false
        for (m in merged) {
            val inter = m.r1 <= cur.r2 && m.r2 >= cur.r1 && m.c1 <= cur.c2 && m.c2 >= cur.c1
            if (inter && (m.r1 < cur.r1 || m.c1 < cur.c1 || m.r2 > cur.r2 || m.c2 > cur.c2)) {
                cur = CellRange(min(cur.r1, m.r1), min(cur.c1, m.c1), max(cur.r2, m.r2), max(cur.c2, m.c2)); changed = true
            }
        }
    }
    return cur
}

internal fun drawRegion(nc: Canvas, vm: CellSource, g: GridGeometry, p: Paints, rows: IntRange, cols: IntRange, sx: Float, sy: Float, merged: List<Merged>, density: Float) {
    // merged regions touching this region
    val visMerged = merged.filter { it.r1 <= rows.last && it.r2 >= rows.first && it.c1 <= cols.last && it.c2 >= cols.first }
    val covered = HashSet<Long>()
    for (m in visMerged) for (r in max(m.r1, rows.first)..min(m.r2, rows.last)) for (c in max(m.c1, cols.first)..min(m.c2, cols.last)) covered += key(r, c)

    // 1) fills
    for (r in rows) {
        val y1 = g.screenY(r, sy); val y2 = g.screenY(r + 1, sy)
        if (y2 - y1 < 0.5f) continue
        for (c in cols) {
            if (key(r, c) in covered) continue
            val fill = vm.cell(r, c).look?.fill ?: continue
            p.fill.color = fill
            nc.drawRect(g.screenX(c, sx), y1, g.screenX(c + 1, sx), y2, p.fill)
        }
    }
    // 2) grid lines
    val top = g.screenY(rows.first, sy); val bottom = g.screenY(rows.last + 1, sy)
    val left = g.screenX(cols.first, sx); val right = g.screenX(cols.last + 1, sx)
    for (c in cols) { val x = g.screenX(c + 1, sx); nc.drawLine(x, top, x, bottom, p.grid) }
    for (r in rows) { val y = g.screenY(r + 1, sy); nc.drawLine(left, y, right, y, p.grid) }
    // 3) merged areas (cover inner grid lines)
    for (m in visMerged) {
        val rect = RectF(g.screenX(m.c1, sx), g.screenY(m.r1, sy), g.screenX(m.c2 + 1, sx), g.screenY(m.r2 + 1, sy))
        p.fill.color = vm.cell(m.r1, m.c1).look?.fill ?: 0xFFFFFFFF.toInt()
        nc.drawRect(rect.left + 0.5f, rect.top + 0.5f, rect.right - 0.5f, rect.bottom - 0.5f, p.fill)
        nc.drawRect(rect.left, rect.top, rect.right, rect.bottom, Paint().apply { style = Paint.Style.STROKE; color = 0xFFE1E1E6.toInt(); strokeWidth = 1f })
    }
    // 4) text
    for (r in rows) {
        val y1 = g.screenY(r, sy); val y2 = g.screenY(r + 1, sy)
        if (y2 - y1 < 2f) continue
        for (c in cols) {
            if (key(r, c) in covered) continue
            val cv = vm.cell(r, c)
            if (cv.text.isEmpty()) continue
            val x1 = g.screenX(c, sx); val x2 = g.screenX(c + 1, sx)
            if (x2 - x1 < 2f) continue
            // overflow into empty neighbours for unwrapped, left-aligned text
            var overflowRight = x2
            val look = cv.look
            val alignLeft = !cv.numeric && (look?.hAlign ?: HAlign.GENERAL).let { it == HAlign.GENERAL || it == HAlign.LEFT }
            if (alignLeft && look?.wrap != true) {
                p.text.textSize = (look?.fontSize ?: 11f) * 1.3333f * density * g.zoom
                val need = p.text.measureText(cv.text) + 6 * density
                var k = c + 1
                while (overflowRight - x1 < need && k < g.nCols && k <= cols.last + 10 && vm.cell(r, k).text.isEmpty() && key(r, k) !in covered) { overflowRight = g.screenX(k + 1, sx); k++ }
            }
            drawCellText(nc, p, cv, RectF(x1, y1, x2, y2), overflowRight, density, g.zoom)
        }
    }
    for (m in visMerged) {
        val cv = vm.cell(m.r1, m.c1)
        if (cv.text.isNotEmpty()) {
            val rect = RectF(g.screenX(m.c1, sx), g.screenY(m.r1, sy), g.screenX(m.c2 + 1, sx), g.screenY(m.r2 + 1, sy))
            drawCellText(nc, p, cv, rect, rect.right, density, g.zoom)
        }
    }
    // 5) borders
    for (r in rows) {
        val y1 = g.screenY(r, sy); val y2 = g.screenY(r + 1, sy)
        for (c in cols) {
            val look = vm.cell(r, c).look ?: continue
            if (!(look.borderTop || look.borderBottom || look.borderLeft || look.borderRight)) continue
            val x1 = g.screenX(c, sx); val x2 = g.screenX(c + 1, sx)
            if (look.borderTop) nc.drawLine(x1, y1, x2, y1, p.border)
            if (look.borderBottom) nc.drawLine(x1, y2, x2, y2, p.border)
            if (look.borderLeft) nc.drawLine(x1, y1, x1, y2, p.border)
            if (look.borderRight) nc.drawLine(x2, y1, x2, y2, p.border)
        }
    }
}

private fun key(r: Int, c: Int) = (r.toLong() shl 20) or c.toLong()

private fun drawCellText(nc: Canvas, p: Paints, cv: CellView, rect: RectF, overflowRight: Float, density: Float, zoom: Float) {
    val look = cv.look
    val tp = p.text
    tp.typeface = p.face(look?.fontName, look?.bold == true, look?.italic == true)
    tp.textSize = (look?.fontSize ?: 11f) * 1.3333f * density * zoom
    tp.color = look?.color ?: 0xFF000000.toInt()
    tp.isUnderlineText = look?.underline == true
    tp.isStrikeThruText = look?.strike == true
    val pad = 3f * density * zoom
    val align = when (look?.hAlign ?: HAlign.GENERAL) { HAlign.GENERAL -> if (cv.numeric) HAlign.RIGHT else HAlign.LEFT; else -> look!!.hAlign }
    nc.save()
    nc.clipRect(rect.left, rect.top, max(rect.right, overflowRight), rect.bottom)
    val fm = tp.fontMetrics
    val lineH = fm.descent - fm.ascent
    var lines: List<String> = if (look?.wrap == true) wrap(cv.text, tp, rect.width() - 2 * pad) else listOf(cv.text.replace('\n', ' '))
    // A number that does not fit is shown as ### (as Excel does): a cut-off number would read as a different value.
    if (cv.numeric && lines.size == 1 && tp.measureText(lines[0]) > rect.width() - 2 * pad) {
        val hashW = tp.measureText("#").coerceAtLeast(1f)
        lines = listOf("#".repeat(((rect.width() - 2 * pad) / hashW).toInt().coerceAtLeast(1)))
    }
    val blockH = lineH * lines.size
    var y = when (look?.vAlign ?: VAlign.BOTTOM) {
        VAlign.TOP -> rect.top + pad - fm.ascent
        VAlign.CENTER -> rect.centerY() - blockH / 2 - fm.ascent
        VAlign.BOTTOM -> rect.bottom - pad - blockH - fm.ascent + lineH * 0f
    }
    for (line in lines) {
        val tw = tp.measureText(line)
        val x = when (align) {
            HAlign.RIGHT -> rect.right - pad - tw
            HAlign.CENTER -> rect.centerX() - tw / 2
            else -> rect.left + pad
        }
        nc.drawText(line, x, y, tp)
        y += lineH
    }
    nc.restore()
}

private fun wrap(text: String, tp: TextPaint, width: Float): List<String> {
    if (width <= 4) return listOf(text)
    val out = ArrayList<String>()
    for (para in text.split('\n')) {
        var rest = para
        if (rest.isEmpty()) { out += ""; continue }
        while (rest.isNotEmpty()) {
            var n = tp.breakText(rest, true, width, null).coerceAtLeast(1)
            if (n < rest.length) {
                val space = rest.lastIndexOf(' ', n)
                if (space > 0) n = space + 1
            }
            out += rest.substring(0, n).trimEnd()
            rest = rest.substring(n)
        }
    }
    return out
}

@Suppress("unused") private fun keepPic(c: PointerInputChange) = c

/** What the renderer needs from a workbook. */
interface CellSource {
    fun cell(r: Int, c: Int): CellView
    fun mergedRegions(): List<Merged>
}

/**
 * Exports one worksheet's used range as paginated A4-landscape PDF pages, using the same
 * renderer as the screen (fills, borders, merged cells, alignment, number formats).
 * Runs on any thread: [doc] must be a private copy.
 */
fun exportSheetPdf(doc: SheetDoc, s: Int, title: String, out: java.io.OutputStream, onProgress: (Float) -> Unit) {
    val cache = HashMap<Long, CellView>()
    val merged = runCatching { doc.merged(s) }.getOrDefault(emptyList())
    val src = object : CellSource {
        override fun cell(r: Int, c: Int) = cache.getOrPut(key(r, c)) { val t = doc.display(s, r, c); CellView(t, doc.look(s, r, c), t.isNotEmpty() && doc.isNumeric(s, r, c)) }
        override fun mergedRegions() = merged
    }
    val lastRow = maxOf(0, doc.lastRow(s)); val lastCol = maxOf(0, doc.lastCol(s))
    val g = GridGeometry.build(doc, s, 0.75f, 1f, 1, 1, 0f, 0f, useFreeze = false)
    val pageW = 842; val pageH = 595; val margin = 30f
    val cw = pageW - 2 * margin; val ch = pageH - 2 * margin - 14f
    val usedW = g.left(lastCol + 1)
    val scale = if (usedW <= cw) 1f else maxOf(0.55f, cw / usedW)
    fun groups(n: Int, size: (Int) -> Float, limit: Float): List<IntRange> {
        val out2 = ArrayList<IntRange>(); var start = 0; var acc = 0f
        for (i in 0..n) {
            val sz = size(i) * scale
            if (acc + sz > limit && i > start) { out2 += start until i; start = i; acc = 0f }
            acc += sz
        }
        out2 += start..n
        return out2
    }
    val colGroups = groups(lastCol, { g.left(it + 1) - g.left(it) }, cw)
    val rowGroups = groups(lastRow, { g.top(it + 1) - g.top(it) }, ch)
    val total = (colGroups.size * rowGroups.size).coerceAtMost(1000)
    val pdf = android.graphics.pdf.PdfDocument()
    val paints = Paints(0.75f)
    val footer = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = 0xFF8E8E93.toInt() }
    var n = 0
    try {
        outer@ for (cg in colGroups) for (rg in rowGroups) {
            if (n >= total) break@outer
            val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(pageW, pageH, n + 1).create())
            val nc = page.canvas
            nc.save()
            nc.translate(margin, margin)
            nc.scale(scale, scale)
            nc.translate(-g.left(cg.first), -g.top(rg.first))
            nc.clipRect(g.left(cg.first), g.top(rg.first), g.left(cg.last + 1), g.top(rg.last + 1))
            drawRegion(nc, src, g, paints, rg, cg, 0f, 0f, merged, 0.75f)
            nc.restore()
            nc.drawText(tr("%s · 第 %s 页", title, n + 1), margin, pageH - margin + 6f, footer)
            pdf.finishPage(page)
            n++
            onProgress(n.toFloat() / total)
        }
        pdf.writeTo(out)
    } finally { pdf.close() }
}