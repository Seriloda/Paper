package com.paper.feature.spreadsheet

import com.paper.core.common.tr
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LabeledField
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.PaperSwitch
import com.paper.core.design.component.SegmentedControl
import com.paper.core.design.component.SheetAction
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.sheet.BorderMode
import com.paper.core.engine.sheet.CellLook
import com.paper.core.engine.sheet.ChartInfo
import com.paper.core.engine.sheet.ChartKind
import com.paper.core.engine.sheet.HAlign
import com.paper.core.engine.sheet.StyleChange
import com.paper.core.engine.sheet.VAlign

private val FontColors = listOf(0xFF000000, 0xFF595959, 0xFFC00000, 0xFFFF0000, 0xFFFFC000, 0xFF00B050, 0xFF0070C0, 0xFF002060, 0xFF7030A0).map { it.toInt() }
private val FillColors = listOf(0xFFFFFF00, 0xFFFFF2CC, 0xFFE2EFDA, 0xFFDDEBF7, 0xFFFCE4D6, 0xFFEDEDED, 0xFFD9D9D9, 0xFF9BC2E6, 0xFFA9D08E, 0xFFFF9999).map { it.toInt() }
val NumberFormats = listOf(
    "General" to tr("常规"), "0" to tr("整数"), "0.00" to tr("两位小数"), "#,##0.00" to tr("千分位"), "0%" to tr("百分比"), "0.00%" to tr("百分比 0.00"),
    "¥#,##0.00" to tr("人民币"), "\$#,##0.00" to tr("美元"), "yyyy-mm-dd" to tr("日期"), tr("yyyy\"年\"m\"月\"d\"日\"") to tr("中文日期"), "hh:mm" to tr("时间"), "0.00E+00" to tr("科学计数"), "@" to tr("文本"),
)
private val FontSizes = listOf(8f, 9f, 10f, 11f, 12f, 14f, 16f, 18f, 20f, 24f, 28f, 36f)

@Composable
fun SChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Paper.colors
    Text(
        text, style = PaperType.subhead.copy(fontWeight = if (selected) FontWeight.SemiBold else null), color = if (selected) c.accentLink else c.text,
        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(if (selected) c.accentSoft else c.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

@Composable
private fun Label(t: String) = Text(t, style = PaperType.caption, color = Paper.colors.text3, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp))

@Composable
private fun Swatch(color: Int?, selected: Boolean, onClick: () -> Unit) {
    val c = Paper.colors
    Box(
        Modifier.padding(end = 10.dp).size(32.dp).clip(CircleShape).background(color?.let { Color(it) } ?: c.surface)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) c.accent else c.hairline, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { if (color == null) Icon(PaperIcons.Close, tr("无"), tint = c.text3, modifier = Modifier.size(14.dp)) }
}

private fun trim(f: Float) = if (f % 1f == 0f) f.toInt().toString() else f.toString()

@Composable
fun CellFormatSheet(look: CellLook, merged: Boolean, onStyle: (StyleChange) -> Unit, onMerge: () -> Unit, onDismiss: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    PaperSheet(onDismiss = onDismiss, title = tr("单元格格式")) {
        SegmentedControl(listOf(0 to tr("文字"), 1 to tr("单元格"), 2 to tr("数字")), tab, { tab = it }, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
        when (tab) {
            0 -> {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    IconAction(PaperIcons.Bold, tr("加粗"), { onStyle(StyleChange(bold = !look.bold)) }, active = look.bold)
                    IconAction(PaperIcons.Italic, tr("倾斜"), { onStyle(StyleChange(italic = !look.italic)) }, active = look.italic)
                    IconAction(PaperIcons.Underline, tr("下划线"), { onStyle(StyleChange(underline = !look.underline)) }, active = look.underline)
                    IconAction(PaperIcons.Strike, tr("删除线"), { onStyle(StyleChange(strike = !look.strike)) }, active = look.strike)
                }
                Label(tr("字号"))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp)) { FontSizes.forEach { s -> SChip(trim(s), look.fontSize == s) { onStyle(StyleChange(fontSize = s)) } } }
                Label(tr("字体"))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                    listOf("等线", "宋体", "微软雅黑", "黑体", "Calibri", "Arial", "Times New Roman").forEach { f -> SChip(f, look.fontName == f) { onStyle(StyleChange(fontName = f)) } }
                }
                Label(tr("文字颜色"))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                    Swatch(null, look.color == null) { onStyle(StyleChange(clearColor = true)) }
                    FontColors.forEach { col -> Swatch(col, look.color == col) { onStyle(StyleChange(color = col)) } }
                }
            }
            1 -> {
                Label(tr("填充颜色"))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                    Swatch(null, look.fill == null) { onStyle(StyleChange(clearFill = true)) }
                    FillColors.forEach { col -> Swatch(col, look.fill == col) { onStyle(StyleChange(fill = col)) } }
                }
                Label(tr("水平对齐"))
                SegmentedControl(listOf(HAlign.GENERAL to tr("常规"), HAlign.LEFT to tr("左"), HAlign.CENTER to tr("中"), HAlign.RIGHT to tr("右")), look.hAlign, { onStyle(StyleChange(hAlign = it)) }, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
                Label(tr("垂直对齐"))
                SegmentedControl(listOf(VAlign.TOP to tr("顶端"), VAlign.CENTER to tr("居中"), VAlign.BOTTOM to tr("底端")), look.vAlign, { onStyle(StyleChange(vAlign = it)) }, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
                Label(tr("边框"))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                    SChip(tr("全部"), false) { onStyle(StyleChange(borders = BorderMode.ALL)) }
                    SChip(tr("外框"), false) { onStyle(StyleChange(borders = BorderMode.OUTER)) }
                    SChip(tr("下框线"), false) { onStyle(StyleChange(borders = BorderMode.BOTTOM)) }
                    SChip(tr("无边框"), false) { onStyle(StyleChange(borders = BorderMode.NONE)) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("自动换行"), style = PaperType.body, color = Paper.colors.text, modifier = Modifier.weight(1f))
                    PaperSwitch(look.wrap, { onStyle(StyleChange(wrap = it)) })
                }
                SheetAction(if (merged) tr("取消合并单元格") else tr("合并单元格"), PaperIcons.MergeCells, onClick = onMerge)
            }
            else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(NumberFormats) { (fmt, name) ->
                    SheetAction(name, if (look.dataFormat == fmt) PaperIcons.Check else null, detail = sample(fmt)) { onStyle(StyleChange(dataFormat = fmt)) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

private fun sample(fmt: String) = when (fmt) {
    "General" -> "1234.5"; "0" -> "1235"; "0.00" -> "1234.50"; "#,##0.00" -> "1,234.50"; "0%" -> "12%"; "0.00%" -> "12.34%"
    "¥#,##0.00" -> "¥1,234.50"; "\$#,##0.00" -> "\$1,234.50"; "yyyy-mm-dd" -> "2026-12-19"; "hh:mm" -> "14:30"; "0.00E+00" -> "1.23E+03"; "@" -> tr("原样文本")
    else -> tr("2026年12月19日")
}

@Composable
fun RowColSheet(
    onInsertRowAbove: () -> Unit, onInsertRowBelow: () -> Unit, onDeleteRows: () -> Unit,
    onInsertColLeft: () -> Unit, onInsertColRight: () -> Unit, onDeleteCols: () -> Unit,
    onColWidth: (Float) -> Unit, onRowHeight: (Float) -> Unit, onHideRows: () -> Unit, onHideCols: () -> Unit, onUnhideAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    PaperSheet(onDismiss = onDismiss, title = tr("行和列")) {
        SheetAction(tr("在上方插入行"), PaperIcons.Plus, onClick = onInsertRowAbove)
        SheetAction(tr("在下方插入行"), PaperIcons.Plus, onClick = onInsertRowBelow)
        SheetAction(tr("删除所选行"), PaperIcons.Trash, destructive = true, onClick = onDeleteRows)
        Hairline(startIndent = 20.dp)
        SheetAction(tr("在左侧插入列"), PaperIcons.Plus, onClick = onInsertColLeft)
        SheetAction(tr("在右侧插入列"), PaperIcons.Plus, onClick = onInsertColRight)
        SheetAction(tr("删除所选列"), PaperIcons.Trash, destructive = true, onClick = onDeleteCols)
        Hairline(startIndent = 20.dp)
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("列宽"), style = PaperType.body, color = Paper.colors.text, modifier = Modifier.weight(1f))
            IconAction(PaperIcons.Minus, tr("减小列宽"), { onColWidth(0.8f) }); IconAction(PaperIcons.Plus, tr("增大列宽"), { onColWidth(1.25f) })
        }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("行高"), style = PaperType.body, color = Paper.colors.text, modifier = Modifier.weight(1f))
            IconAction(PaperIcons.Minus, tr("减小行高"), { onRowHeight(0.8f) }); IconAction(PaperIcons.Plus, tr("增大行高"), { onRowHeight(1.25f) })
        }
        Text(tr("也可以直接拖动行号或列标的边线调整大小。"), style = PaperType.caption, color = Paper.colors.text3, modifier = Modifier.padding(horizontal = 20.dp))
        Hairline(startIndent = 20.dp, modifier = Modifier.padding(top = 8.dp))
        SheetAction(tr("隐藏所选行"), PaperIcons.Eye, onClick = onHideRows)
        SheetAction(tr("隐藏所选列"), PaperIcons.Eye, onClick = onHideCols)
        SheetAction(tr("取消隐藏全部行列"), PaperIcons.Eye, onClick = onUnhideAll)
    }
}

@Composable
fun DataSheet(
    rangeLabel: String, guessHeader: Boolean,
    onSort: (Boolean, Boolean) -> Unit, onFilter: () -> Unit, onClearFilter: () -> Unit,
    onFreezeHere: () -> Unit, onFreezeRow: () -> Unit, onFreezeCol: () -> Unit, onUnfreeze: () -> Unit, frozen: Boolean,
    onCharts: () -> Unit, onFind: () -> Unit, onDismiss: () -> Unit,
) {
    var header by remember { mutableStateOf(guessHeader) }
    PaperSheet(onDismiss = onDismiss, title = tr("数据")) {
        Text(tr("排序范围：%s", rangeLabel), style = PaperType.caption, color = Paper.colors.text3, modifier = Modifier.padding(horizontal = 20.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("首行是标题"), style = PaperType.body, color = Paper.colors.text, modifier = Modifier.weight(1f))
            PaperSwitch(header, { header = it })
        }
        SheetAction(tr("按所选列升序排序"), PaperIcons.ArrowUp) { onSort(true, header) }
        SheetAction(tr("按所选列降序排序"), PaperIcons.ArrowDown) { onSort(false, header) }
        Hairline(startIndent = 20.dp)
        SheetAction(tr("筛选所选列…"), PaperIcons.Filter, onClick = onFilter)
        SheetAction(tr("清除筛选（显示全部行）"), PaperIcons.Close, onClick = onClearFilter)
        Hairline(startIndent = 20.dp)
        SheetAction(tr("冻结至当前单元格"), PaperIcons.Snowflake, detail = tr("上方行与左侧列"), onClick = onFreezeHere)
        SheetAction(tr("冻结首行"), PaperIcons.Snowflake, onClick = onFreezeRow)
        SheetAction(tr("冻结首列"), PaperIcons.Snowflake, onClick = onFreezeCol)
        if (frozen) SheetAction(tr("取消冻结"), PaperIcons.Close, onClick = onUnfreeze)
        Hairline(startIndent = 20.dp)
        SheetAction(tr("图表"), PaperIcons.Chart, onClick = onCharts)
        SheetAction(tr("查找与替换"), PaperIcons.Search, onClick = onFind)
    }
}

@Composable
fun FilterSheet(column: String, values: List<String>, onApply: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    val c = Paper.colors
    var keep by remember { mutableStateOf(values.toSet()) }
    PaperSheet(onDismiss = onDismiss, title = tr("筛选 · %s 列", column)) {
        Row(Modifier.padding(horizontal = 20.dp)) {
            SChip(tr("全选"), keep.size == values.size) { keep = values.toSet() }
            SChip(tr("全不选"), keep.isEmpty()) { keep = emptySet() }
        }
        LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 6.dp)) {
            items(values) { v ->
                Row(Modifier.fillMaxWidth().clickable { keep = if (v in keep) keep - v else keep + v }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(if (v in keep) c.accent else Color.Transparent).border(1.5.dp, if (v in keep) c.accent else c.text4, CircleShape), contentAlignment = Alignment.Center) {
                        if (v in keep) Icon(PaperIcons.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                    Text(v.ifEmpty { tr("（空白）") }, style = PaperType.body, color = c.text, modifier = Modifier.padding(start = 12.dp), maxLines = 1)
                }
            }
        }
        if (values.size >= 1000) Text(tr("仅列出前 1000 个不同的值"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp))
        Box(Modifier.padding(16.dp)) { PaperButton(tr("应用筛选"), { onApply(keep) }, fill = true, enabled = keep.isNotEmpty()) }
    }
}

@Composable
fun ChartsSheet(charts: List<ChartInfo>, canCreate: Boolean, selectionLabel: String, onCreate: (ChartKind, String) -> Unit, onDismiss: () -> Unit) {
    val c = Paper.colors
    var creating by remember { mutableStateOf(charts.isEmpty() && canCreate) }
    var kind by remember { mutableStateOf(ChartKind.BAR) }
    var title by remember { mutableStateOf("") }
    PaperSheet(onDismiss = onDismiss, title = tr("图表")) {
        if (!creating) {
            if (charts.isEmpty()) Text(tr("此工作表没有图表。"), style = PaperType.body, color = c.text2, modifier = Modifier.padding(20.dp))
            Column(Modifier.heightIn(max = 520.dp)) {
                LazyColumn {
                    items(charts) { ch ->
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(c.surface2).padding(12.dp)) {
                            Text(ch.title.ifEmpty { ch.kind.label }, style = PaperType.headline, color = c.text)
                            Text(tr("%s · %s 个系列", ch.kind.label, ch.series.size) + if (ch.anchor.isNotEmpty()) tr(" · 位于 %s", ch.anchor) else "", style = PaperType.caption, color = c.text3)
                            ChartView(ch, Modifier.fillMaxWidth().height(200.dp).padding(top = 8.dp))
                        }
                    }
                }
            }
            if (canCreate) Box(Modifier.padding(16.dp)) { PaperButton(tr("从所选区域新建图表"), { creating = true }, fill = true, icon = PaperIcons.Plus) }
            else Text(tr("当前文件格式不支持保存图表，请另存为 XLSX 后再创建。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(20.dp))
        } else {
            Text(tr("数据区域：%s（首行为系列名，首列为分类）", selectionLabel), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp))
            Label(tr("类型"))
            SegmentedControl(ChartKind.entries.map { it to it.label }, kind, { kind = it }, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            LabeledField(tr("标题"), title, { title = it }, Modifier.padding(horizontal = 20.dp), placeholder = tr("图表标题（可选）"))
            Text(tr("图表以 Excel 原生图表写入文件，可在其他表格软件中继续编辑。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (charts.isNotEmpty()) PaperButton(tr("返回"), { creating = false }, Modifier.weight(1f), style = com.paper.core.design.component.ButtonStyle.Secondary)
                PaperButton(tr("插入图表"), { onCreate(kind, title.trim()) }, Modifier.weight(1f))
            }
        }
    }
}

private val SeriesColors = listOf(0xFF4472C4, 0xFFED7D31, 0xFFA5A5A5, 0xFFFFC000, 0xFF5B9BD5, 0xFF70AD47, 0xFF264478, 0xFF9E480E).map { Color(it) }

/** Lightweight renderer for charts read from the workbook. */
@Composable
fun ChartView(ch: ChartInfo, modifier: Modifier) {
    val textColor = Paper.colors.text3
    Canvas(modifier) {
        val series = ch.series.filter { it.values.isNotEmpty() }
        if (series.isEmpty()) return@Canvas
        val n = series.maxOf { it.values.size }
        val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.dp.toPx(); color = android.graphics.Color.argb((textColor.alpha * 255).toInt(), (textColor.red * 255).toInt(), (textColor.green * 255).toInt(), (textColor.blue * 255).toInt()) }
        if (ch.kind == ChartKind.PIE) {
            val vals = series.first().values.map { maxOf(0.0, it) }
            val total = vals.sum().takeIf { it > 0 } ?: return@Canvas
            val d = minOf(size.width * 0.55f, size.height)
            var start = -90f
            vals.forEachIndexed { i, v ->
                val sweep = (v / total * 360).toFloat()
                drawArc(SeriesColors[i % SeriesColors.size], start, sweep, true, topLeft = Offset(0f, (size.height - d) / 2), size = Size(d, d))
                start += sweep
            }
            drawIntoCanvas { cv ->
                vals.take(8).forEachIndexed { i, v ->
                    val y = 14.dp.toPx() + i * 16.dp.toPx()
                    val p = android.graphics.Paint().apply { color = android.graphics.Color.argb(255, (SeriesColors[i % 8].red * 255).toInt(), (SeriesColors[i % 8].green * 255).toInt(), (SeriesColors[i % 8].blue * 255).toInt()) }
                    cv.nativeCanvas.drawRect(d + 12.dp.toPx(), y - 9.dp.toPx(), d + 21.dp.toPx(), y, p)
                    val label = ch.categories.getOrNull(i) ?: "${i + 1}"
                    cv.nativeCanvas.drawText("$label  ${"%.1f".format(v / total * 100)}%", d + 26.dp.toPx(), y, labelPaint)
                }
            }
            return@Canvas
        }
        val all = series.flatMap { it.values }
        val maxV = maxOf(0.0, all.max()); val minV = minOf(0.0, all.min())
        val span = (maxV - minV).takeIf { it > 0 } ?: 1.0
        val left = 34.dp.toPx(); val bottom = size.height - 18.dp.toPx(); val top = 6.dp.toPx()
        val plotW = size.width - left; val plotH = bottom - top
        fun y(v: Double) = (bottom - (v - minV) / span * plotH).toFloat()
        drawLine(Color.Gray.copy(alpha = 0.4f), Offset(left, y(0.0)), Offset(size.width, y(0.0)))
        drawIntoCanvas { cv ->
            cv.nativeCanvas.drawText(fmtAxis(maxV), 0f, top + 10.dp.toPx(), labelPaint)
            cv.nativeCanvas.drawText(fmtAxis(minV), 0f, bottom, labelPaint)
            val step = maxOf(1, n / 6)
            for (i in 0 until n step step) {
                val x = left + plotW * (i + 0.5f) / n
                val label = (ch.categories.getOrNull(i) ?: "${i + 1}").take(6)
                cv.nativeCanvas.drawText(label, x - labelPaint.measureText(label) / 2, size.height - 4.dp.toPx(), labelPaint)
            }
        }
        val groupW = plotW / n
        series.forEachIndexed { si, s ->
            val color = SeriesColors[si % SeriesColors.size]
            if (ch.kind == ChartKind.BAR) {
                val barW = groupW * 0.7f / series.size
                s.values.forEachIndexed { i, v ->
                    val x = left + groupW * i + groupW * 0.15f + barW * si
                    val y0 = y(0.0); val y1 = y(v)
                    drawRect(color, Offset(x, minOf(y0, y1)), Size(barW * 0.92f, kotlin.math.abs(y1 - y0)))
                }
            } else {
                val path = Path()
                s.values.forEachIndexed { i, v -> val x = left + groupW * (i + 0.5f); if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v)) }
                drawPath(path, color, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

private fun fmtAxis(v: Double) = when {
    kotlin.math.abs(v) >= 1e6 -> "%.1fM".format(v / 1e6)
    kotlin.math.abs(v) >= 1e4 -> "%.0fK".format(v / 1e3)
    v == Math.floor(v) -> v.toLong().toString()
    else -> "%.1f".format(v)
}

@Suppress("unused") private fun keepW() = Modifier.width(0.dp)
