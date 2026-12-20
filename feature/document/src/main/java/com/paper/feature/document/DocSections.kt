package com.paper.feature.document

import com.paper.core.common.tr
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.Tag
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.word.Align
import com.paper.core.engine.word.Block

/** EditText that reports selection changes and shares its Editable with the view model. */
@SuppressLint("ViewConstructor")
class RichEditText(context: Context, private val onSelection: (RichEditText, Int, Int) -> Unit) : EditText(context) {
    var sectionId: Long = 0
    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        @Suppress("SENSELESS_COMPARISON") if (onSelection != null) onSelection(this, selStart, selEnd)
    }
}

/** Uses the supplied Editable as the EditText buffer (no copy), so the model and view never diverge. */
private object SharedEditableFactory : Editable.Factory() {
    override fun newEditable(source: CharSequence): Editable = source as? Editable ?: super.newEditable(source)
}

fun createEditor(
    context: Context, section: Section.Text, pxPerPt: Float, defaultSize: Float, textColor: Int, highlight: Int, editable: Boolean,
    onSelection: (RichEditText, Int, Int) -> Unit, watcher: TextWatcher,
): RichEditText = RichEditText(context, onSelection).apply {
    sectionId = section.id
    background = null
    setPadding(0, 0, 0, 0)
    setTextColor(textColor)
    setTextSize(TypedValue.COMPLEX_UNIT_PX, defaultSize * pxPerPt)
    gravity = Gravity.TOP or Gravity.START
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    isSingleLine = false
    setHorizontallyScrolling(false)
    highlightColor = highlight
    linksClickable = false
    includeFontPadding = true
    setEditableFactory(SharedEditableFactory)
    setText(section.editable, android.widget.TextView.BufferType.EDITABLE)
    isFocusable = editable; isFocusableInTouchMode = editable; isCursorVisible = editable
    if (editable) addTextChangedListener(watcher)
}

/** A cell placed on the table grid; [rowSpan] grows as vertically merged cells below join it. */
private class GridCell(val r: Int, val ci: Int, val col: Int, val span: Int, val look: Block.CellLook?) { var rowSpan = 1 }

private fun placeCells(cells: List<List<String>>, layout: Block.TableLayout?): Pair<List<GridCell>, Int> {
    val out = ArrayList<GridCell>()
    val open = HashMap<Int, GridCell>()
    var cols = 0
    cells.forEachIndexed { r, row ->
        var col = 0
        row.indices.forEach { ci ->
            val look = layout?.cells?.getOrNull(r)?.getOrNull(ci)
            val span = look?.span ?: 1
            val above = open[col]
            if (look?.vMerge == Block.VMerge.CONTINUE && above != null && above.span == span) {
                above.rowSpan = r - above.r + 1
            } else {
                val g = GridCell(r, ci, col, span, look)
                out += g
                if (look?.vMerge == Block.VMerge.RESTART) open[col] = g else open.remove(col)
            }
            col += span
        }
        cols = maxOf(cols, col)
    }
    return out to cols
}

/** Column widths in px: the file's grid scaled to the page; columns without a width share what is left. */
private fun columnWidths(layout: Block.TableLayout?, cols: Int, pxPerPt: Float, availPx: Float, minPx: Float): FloatArray {
    val g = FloatArray(cols) { i -> (layout?.colWidthsPt?.getOrNull(i) ?: 0f) * pxPerPt }
    val known = g.filter { it > 0f }.sum()
    val unknown = g.count { it <= 0f }
    if (unknown > 0) {
        val each = maxOf(minPx, (availPx - known) / unknown)
        for (i in g.indices) if (g[i] <= 0f) g[i] = each
    }
    return g
}

/** Where the cells ended up, for the fills and lines drawn behind them. */
private class TableGeometry {
    val stamp = mutableIntStateOf(0)
    var rects: List<Pair<Rect, Color?>> = emptyList()
}

@Composable
fun TableSection(
    s: Section.Table, pxPerPt: Float, editable: Boolean, onCell: (Int, Int, String) -> Unit, onFocus: (Int, Int) -> Unit,
    maxWidth: Dp = 0.dp, defaultSizePt: Float = 10.5f,
    /** Width of the page's text column, pt: the file's column widths are laid out against it. */
    textWidthPt: Float = 0f,
) {
    val c = Paper.colors
    val density = LocalDensity.current
    val lay = s.block.layout
    val (cells, cols) = remember(s.id) { placeCells(s.cells, lay) }
    val availPx = with(density) { maxWidth.toPx() }
    val minPx = with(density) { 72.dp.toPx() }
    // Columns keep their share of the text column, as in Word (the page's margins are drawn narrower).
    val gridPx = if (textWidthPt > 0f && availPx > 0f) availPx / textWidthPt else pxPerPt
    val widths = remember(s.id, cols, availPx, gridPx) { columnWidths(lay, cols, gridPx, availPx, minPx) }
    val colX = remember(widths) { FloatArray(widths.size + 1).also { for (i in widths.indices) it[i + 1] = it[i] + widths[i] } }
    val rowsN = s.cells.size
    val line = when {
        lay == null -> Color(0xFFBFBFBF)
        lay.borders -> Color(0xFF3A3A3C)
        else -> Color(0xFFDADADF) // Word's view gridlines: the table itself draws none
    }
    val lineW = maxOf(1f, 0.5f * pxPerPt)
    val padH = with(density) { (5.4f * pxPerPt).toDp() }
    val padV = with(density) { (2f * pxPerPt).toDp() }
    val indent = with(density) { ((lay?.indentPt ?: 0f).coerceAtLeast(0f) * gridPx).toDp() }
    val geo = remember { TableGeometry() }
    val readOnly = !(editable && s.block.editable)
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        if (!s.block.editable) Tag(tr("复杂表格：已原样保留，只读显示"), modifier = Modifier.padding(bottom = 4.dp))
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(start = indent)) {
            Layout(
                content = {
                    cells.forEach { g ->
                        key(g.r, g.ci) {
                            val look = g.look
                            val header = g.r == 0 && s.block.headerRow
                            val size = (look?.sizePt ?: defaultSizePt) * pxPerPt
                            val style = TextStyle(
                                fontSize = with(density) { size.toDp().value }.sp,
                                color = look?.color?.let { Color(it) } ?: Color(0xFF1D1D1F),
                                fontWeight = if (look?.bold == true || header) FontWeight.SemiBold else null,
                                textAlign = when (look?.align) { 1 -> TextAlign.Center; 2 -> TextAlign.End; else -> TextAlign.Start },
                            )
                            var text by remember(s.id, g.r, g.ci) { mutableStateOf(s.cells.getOrNull(g.r)?.getOrNull(g.ci).orEmpty()) }
                            BasicTextField(
                                value = text, readOnly = readOnly,
                                onValueChange = { text = it; onCell(g.r, g.ci, it) },
                                textStyle = style,
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.padding(horizontal = padH, vertical = padV).onFocusChanged { if (it.isFocused) onFocus(g.r, g.ci) },
                            )
                        }
                    }
                },
                modifier = Modifier.drawBehind {
                    geo.stamp.intValue
                    for ((r, fill) in geo.rects) if (fill != null) drawRect(fill, r.topLeft, r.size)
                    for ((r, _) in geo.rects) drawRect(line, r.topLeft, r.size, style = Stroke(lineW))
                },
            ) { ms, _ ->
                val placeables = ms.mapIndexed { i, m ->
                    val g = cells[i]
                    val w = (colX[minOf(cols, g.col + g.span)] - colX[g.col]).toInt().coerceAtLeast(1)
                    m.measure(Constraints(minWidth = w, maxWidth = w))
                }
                val rowH = IntArray(rowsN)
                cells.forEachIndexed { i, g -> if (g.rowSpan == 1) rowH[g.r] = maxOf(rowH[g.r], placeables[i].height) }
                cells.forEachIndexed { i, g ->
                    if (g.rowSpan > 1) {
                        val last = minOf(rowsN - 1, g.r + g.rowSpan - 1)
                        val have = (g.r..last).sumOf { rowH[it] }
                        if (placeables[i].height > have) rowH[last] += placeables[i].height - have
                    }
                }
                val rowY = IntArray(rowsN + 1).also { for (i in 0 until rowsN) it[i + 1] = it[i] + rowH[i] }
                val rects = ArrayList<Pair<Rect, Color?>>(cells.size)
                // Half a line around the grid, so the outer border is not cut off.
                val inset = ceil(lineW / 2f).toInt()
                val width = colX[cols].toInt() + inset * 2
                layout(width, rowY[rowsN] + inset * 2) {
                    cells.forEachIndexed { i, g ->
                        val x = colX[g.col] + inset
                        val y = rowY[g.r] + inset
                        val h = rowY[minOf(rowsN, g.r + g.rowSpan)] + inset - y
                        val w = colX[minOf(cols, g.col + g.span)] + inset - x
                        val p = placeables[i]
                        val dy = when (g.look?.vAlign) { 1 -> (h - p.height) / 2; 2 -> h - p.height; else -> 0 }
                        p.place(x.toInt(), y + dy.coerceAtLeast(0))
                        val fill = g.look?.fill?.let { Color(it) }
                            ?: if (lay == null && g.r == 0 && s.block.headerRow) Color(0xFFF2F2F2) else null
                        rects += Rect(x, y.toFloat(), x + w, (y + h).toFloat()) to fill
                    }
                    geo.rects = rects
                    geo.stamp.intValue++
                }
            }
        }
    }
}
@Composable
fun ImageSection(s: Section.Image, pxPerPt: Float, maxWidth: Dp, selected: Boolean, onClick: () -> Unit) {
    val c = Paper.colors
    val density = LocalDensity.current
    val bmp = remember(s.block) {
        runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(s.block.bytes, 0, s.block.bytes.size, o)
            var sample = 1
            while (o.outWidth / sample > 1600) sample *= 2
            BitmapFactory.decodeByteArray(s.block.bytes, 0, s.block.bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull()
    }
    val wDp = with(density) { (s.block.widthPt * pxPerPt).toDp() }.coerceAtMost(maxWidth)
    val ratio = if (s.block.widthPt > 0) s.block.heightPt / s.block.widthPt else 0.75f
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        contentAlignment = when (s.block.align) { Align.LEFT -> Alignment.CenterStart; Align.RIGHT -> Alignment.CenterEnd; else -> Alignment.Center },
    ) {
        val m = Modifier.width(wDp).height(wDp * ratio).clickable(onClick = onClick)
            .then(if (selected) Modifier.border(2.dp, c.accent) else Modifier)
        if (bmp != null) Image(bmp, tr("图片"), m, contentScale = ContentScale.FillBounds)
        else Box(m.background(Color(0xFFEFEFF4)), contentAlignment = Alignment.Center) { Text(tr("无法显示的图片格式（已保留）"), style = PaperType.caption, color = Color.Gray) }
    }
}

@Composable
fun LockedSection(s: Section.Locked, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF6F7F9))
            .border(1.dp, Color(0xFFD9DCE1), RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(PaperIcons.Lock, null, tint = Color(0xFF6E6E73), modifier = Modifier.size(14.dp))
            Text(tr("受保护的内容 · %s · 已原样保留", s.block.kind), style = PaperType.caption, color = Color(0xFF6E6E73), modifier = Modifier.padding(start = 6.dp))
        }
        if (s.block.preview.isNotBlank()) Text(s.block.preview, style = PaperType.subhead, color = Color(0xFF3A3A3C), maxLines = 8, modifier = Modifier.padding(top = 6.dp))
        if (s.block.images.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            s.block.images.take(3).forEach { b ->
                val bmp = remember(b) { runCatching { BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() }.getOrNull() }
                if (bmp != null) Image(bmp, null, Modifier.size(64.dp), contentScale = ContentScale.Crop)
            }
        }
    }
}

@Composable
fun BreakSection(onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(1.dp).background(Color(0xFFC7C7CC)))
        Text(tr("分页符"), style = PaperType.caption, color = Color(0xFF8E8E93), modifier = Modifier.padding(horizontal = 8.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Color(0xFFC7C7CC)))
    }
}

/** Floating mini toolbar for a selected image / table / block. */
@Composable
fun BlockToolbar(items: List<Triple<androidx.compose.ui.graphics.vector.ImageVector, String, () -> Unit>>) {
    val c = Paper.colors
    Row(
        Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(50)).background(c.surface).border(0.6.dp, c.hairline, RoundedCornerShape(50)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { items.forEach { (i, d, a) -> IconAction(i, d, a, size = 20.dp) } }
}

@Suppress("unused") private fun keepBlock(b: Block) = b
