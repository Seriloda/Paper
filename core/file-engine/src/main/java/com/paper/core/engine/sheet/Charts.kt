package com.paper.core.engine.sheet

import com.paper.core.common.tr
import com.paper.core.engine.textOf

import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.ss.util.CellReference
import org.apache.poi.xddf.usermodel.chart.AxisPosition
import org.apache.poi.xddf.usermodel.chart.BarDirection
import org.apache.poi.xddf.usermodel.chart.ChartTypes
import org.apache.poi.xddf.usermodel.chart.LegendPosition
import org.apache.poi.xddf.usermodel.chart.XDDFBarChartData
import org.apache.poi.xddf.usermodel.chart.XDDFChartData
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory
import org.apache.poi.xddf.usermodel.chart.XDDFLineChartData
import org.apache.poi.xddf.usermodel.chart.XDDFPieChartData
import org.apache.poi.xssf.usermodel.XSSFDrawing
import org.apache.poi.xssf.usermodel.XSSFSheet

enum class ChartKind(val label: String) { BAR(tr("柱状图")), LINE(tr("折线图")), PIE(tr("饼图")) }

data class ChartSeries(val name: String, val values: List<Double>)
data class ChartInfo(val title: String, val kind: ChartKind, val categories: List<String>, val series: List<ChartSeries>, val anchor: String)

/** Reads existing XLSX charts (values resolved through the formula evaluator) and creates new ones. */
object Charts {

    fun read(doc: SheetDoc, s: Int): List<ChartInfo> {
        val sheet = doc.sheet(s) as? XSSFSheet ?: return emptyList()
        val drawing = sheet.drawingPatriarch ?: return emptyList()
        return drawing.charts.mapNotNull { chart ->
            runCatching {
                val title = runCatching { chart.title?.body?.paragraphs?.joinToString("") { p -> p.text } }.getOrNull().orEmpty()
                val datas: List<XDDFChartData> = chart.chartSeries
                val first = datas.firstOrNull() ?: return@runCatching null
                val kind = when (first) { is XDDFPieChartData -> ChartKind.PIE; is XDDFLineChartData -> ChartKind.LINE; else -> ChartKind.BAR }
                var cats: List<String> = emptyList()
                val series = ArrayList<ChartSeries>()
                for (d in datas) for (i in 0 until d.seriesCount) {
                    val ser = d.getSeries(i)
                    val catRef = runCatching { ser.categoryData?.dataRangeReference }.getOrNull()
                    val valRef = runCatching { ser.valuesData?.dataRangeReference }.getOrNull()
                    if (cats.isEmpty()) cats = catRef?.let { readRange(doc, it).map { (t, _) -> t } } ?: (0 until (ser.valuesData?.pointCount ?: 0)).map { (it + 1).toString() }
                    val values = valRef?.let { readRange(doc, it).map { (_, v) -> v ?: 0.0 } }
                        ?: (0 until (ser.valuesData?.pointCount ?: 0)).map { k -> (ser.valuesData?.getPointAt(k) as? Number)?.toDouble() ?: 0.0 }
                    val name = seriesName(doc, ser) ?: tr("系列%s", series.size + 1)
                    series += ChartSeries(name, values)
                }
                val a = chart.graphicFrame?.anchor as? org.apache.poi.xssf.usermodel.XSSFClientAnchor
                val anchor = a?.let { CellReference(it.row1, it.col1.toInt()).formatAsString() } ?: ""
                ChartInfo(title.ifBlank { kind.label }, kind, cats, series, anchor)
            }.getOrNull()
        }
    }

    /** Series name from c:tx (string reference resolved against the sheet, or literal). */
    private fun seriesName(doc: SheetDoc, ser: XDDFChartData.Series): String? = runCatching {
        val xml = ser.javaClass.getMethod("getXmlObject").invoke(ser) as org.apache.xmlbeans.XmlObject
        val tx = xml.domNode.kids().firstOrNull { it.localName == "tx" } ?: return@runCatching null
        val strRef = tx.kids().firstOrNull { it.localName == "strRef" }
        val f = strRef?.kids()?.firstOrNull { it.localName == "f" }?.textOf()
        if (f != null) readRange(doc, f).firstOrNull()?.first
        else tx.kids().firstOrNull { it.localName == "v" }?.textOf()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun org.w3c.dom.Node.kids(): List<org.w3c.dom.Node> { val o = ArrayList<org.w3c.dom.Node>(); var k = firstChild; while (k != null) { if (k is org.w3c.dom.Element) o += k; k = k.nextSibling }; return o }

    /** Resolves "Sheet1!$A$2:$A$6" to (display text, numeric value) pairs. */
    private fun readRange(doc: SheetDoc, ref: String): List<Pair<String, Double?>> {
        val sheetName = if (ref.contains('!')) ref.substringBefore('!').trim('\'') else null
        val s = sheetName?.let { n -> (0 until doc.sheetCount).firstOrNull { doc.sheetName(it) == n } } ?: doc.activeSheet
        val area = CellRangeAddress.valueOf(ref.substringAfter('!').replace("$", ""))
        val out = ArrayList<Pair<String, Double?>>()
        for (r in area.firstRow..area.lastRow) for (c in area.firstColumn..area.lastColumn) out += doc.display(s, r, c) to doc.numericValue(s, r, c)
        return out
    }

    /**
     * Creates a native Excel chart from [range]: first column = categories, first row = series
     * names, remaining columns = values. Anchored to the right of the data.
     */
    fun create(doc: SheetDoc, s: Int, range: CellRange, kind: ChartKind, title: String): String? {
        val sheet = doc.sheet(s) as? XSSFSheet ?: return tr("仅 XLSX 支持图表")
        if (range.cols < 2 || range.rows < 2) return tr("请选择至少 2 行 2 列的数据（首列为分类，首行为系列名）")
        val drawing: XSSFDrawing = sheet.createDrawingPatriarch()
        val anchor = drawing.createAnchor(0, 0, 0, 0, range.c2 + 2, range.r1, range.c2 + 10, range.r1 + 16)
        val chart = drawing.createChart(anchor)
        chart.setTitleText(title)
        chart.setTitleOverlay(false)
        chart.orAddLegend.position = LegendPosition.BOTTOM
        val cats = XDDFDataSourcesFactory.fromStringCellRange(sheet, CellRangeAddress(range.r1 + 1, range.r2, range.c1, range.c1))
        val data: XDDFChartData = if (kind == ChartKind.PIE) {
            chart.createData(ChartTypes.PIE, null, null)
        } else {
            val bottom = chart.createCategoryAxis(AxisPosition.BOTTOM)
            val left = chart.createValueAxis(AxisPosition.LEFT)
            chart.createData(if (kind == ChartKind.LINE) ChartTypes.LINE else ChartTypes.BAR, bottom, left)
        }
        val lastCol = if (kind == ChartKind.PIE) range.c1 + 1 else range.c2
        for (c in range.c1 + 1..lastCol) {
            val vals = XDDFDataSourcesFactory.fromNumericCellRange(sheet, CellRangeAddress(range.r1 + 1, range.r2, c, c))
            val ser = data.addSeries(cats, vals)
            ser.setTitle(doc.display(s, range.r1, c), CellReference(sheet.sheetName, range.r1, c, true, true))
        }
        if (data is XDDFBarChartData) { data.barDirection = BarDirection.COL; data.setVaryColors(false) }
        if (data is XDDFPieChartData) data.setVaryColors(true)
        chart.plot(data)
        return null
    }
}
