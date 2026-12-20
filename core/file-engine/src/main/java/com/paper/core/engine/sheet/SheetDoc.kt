package com.paper.core.engine.sheet

import com.paper.core.common.tr
import com.paper.core.common.DocFormat
import org.apache.poi.hssf.usermodel.HSSFCellStyle
import org.apache.poi.hssf.usermodel.HSSFFont
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.ss.formula.FormulaParseException
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellStyle
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.FormulaEvaluator
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.Row
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.ss.util.CellReference
import org.apache.poi.xssf.usermodel.XSSFCellStyle
import org.apache.poi.xssf.usermodel.XSSFColor
import org.apache.poi.xssf.usermodel.XSSFFont
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale

/** Visual description of a cell used by the grid renderer (all colours ARGB). */
data class CellLook(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val fontSize: Float = 11f,
    val fontName: String? = null,
    val color: Int? = null,
    val fill: Int? = null,
    val hAlign: HAlign = HAlign.GENERAL,
    val vAlign: VAlign = VAlign.BOTTOM,
    val wrap: Boolean = false,
    val borderTop: Boolean = false,
    val borderBottom: Boolean = false,
    val borderLeft: Boolean = false,
    val borderRight: Boolean = false,
    val dataFormat: String = "General",
)

enum class HAlign { GENERAL, LEFT, CENTER, RIGHT }
enum class VAlign { TOP, CENTER, BOTTOM }

/** A style change applied to a range; null fields are left unchanged. */
data class StyleChange(
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strike: Boolean? = null,
    val fontSize: Float? = null,
    val fontName: String? = null,
    val color: Int? = null,
    val clearColor: Boolean = false,
    val fill: Int? = null,
    val clearFill: Boolean = false,
    val hAlign: HAlign? = null,
    val vAlign: VAlign? = null,
    val wrap: Boolean? = null,
    val borders: BorderMode? = null,
    val dataFormat: String? = null,
)

enum class BorderMode { NONE, ALL, OUTER, BOTTOM }

data class CellRange(val r1: Int, val c1: Int, val r2: Int, val c2: Int) {
    val rows get() = r2 - r1 + 1
    val cols get() = c2 - c1 + 1
    fun contains(r: Int, c: Int) = r in r1..r2 && c in c1..c2
    fun ref(): String = if (r1 == r2 && c1 == c2) CellReference(r1, c1).formatAsString() else
        CellReference(r1, c1).formatAsString() + ":" + CellReference(r2, c2).formatAsString()
    companion object { fun single(r: Int, c: Int) = CellRange(r, c, r, c) }
}

data class Merged(val r1: Int, val c1: Int, val r2: Int, val c2: Int)

/**
 * A spreadsheet open for editing. Wraps an Apache POI workbook (XSSF for .xlsx, HSSF for .xls);
 * CSV and ODS are imported into XSSF. Not thread-safe: callers serialise access on one thread.
 */
class SheetDoc private constructor(var wb: Workbook, val sourceFormat: DocFormat, val notes: List<String>) {

    var evaluator: FormulaEvaluator = wb.creationHelper.createFormulaEvaluator(); private set
    private val formatter = DataFormatter(Locale.getDefault()).apply { setUseCachedValuesForFormulaCells(false) }
    private val styleCache = HashMap<String, CellStyle>()

    val isXssf get() = wb is XSSFWorkbook
    val sheetCount get() = wb.numberOfSheets
    fun sheetName(i: Int): String = wb.getSheetName(i)
    fun sheet(i: Int): Sheet = wb.getSheetAt(i)
    var activeSheet: Int
        get() = wb.activeSheetIndex.coerceIn(0, maxOf(0, wb.numberOfSheets - 1))
        set(v) { wb.setActiveSheet(v); wb.setSelectedTab(v) }

    // ---------------- reading ----------------

    fun lastRow(s: Int) = sheet(s).lastRowNum
    fun lastCol(s: Int): Int { var m = 0; for (r in sheet(s)) m = maxOf(m, r.lastCellNum.toInt()); return m - 1 }

    private fun cell(s: Int, r: Int, c: Int): Cell? = sheet(s).getRow(r)?.getCell(c)

    /** Displayed text, formulas evaluated, number formats applied (as Excel shows it). */
    fun display(s: Int, r: Int, c: Int): String {
        val cell = cell(s, r, c) ?: return ""
        return try {
            formatter.formatCellValue(cell, evaluator)
        } catch (e: Exception) {
            if (e is org.apache.poi.ss.formula.eval.NotImplementedException || e.cause is org.apache.poi.ss.formula.eval.NotImplementedException) "#NAME?" else "#ERR!"
        } catch (e: StackOverflowError) { "#REF!" }
    }

    /** Raw edit text: formula with leading '=', or the underlying value. */
    fun input(s: Int, r: Int, c: Int): String {
        val cell = cell(s, r, c) ?: return ""
        return when (cell.cellType) {
            CellType.FORMULA -> "=" + cell.cellFormula
            CellType.NUMERIC -> if (DateUtil.isCellDateFormatted(cell)) SimpleDateFormat(if (hasTime(cell.numericCellValue)) "yyyy-MM-dd HH:mm" else "yyyy-MM-dd", Locale.US).format(cell.dateCellValue)
            else {
                val fmt = cell.cellStyle.dataFormatString ?: ""
                val v = cell.numericCellValue
                if (fmt.contains('%')) trimNum(v * 100) + "%" else trimNum(v)
            }
            CellType.BOOLEAN -> if (cell.booleanCellValue) "TRUE" else "FALSE"
            CellType.STRING -> cell.stringCellValue
            CellType.ERROR -> display(s, r, c)
            else -> ""
        }
    }

    private fun hasTime(d: Double) = (d - Math.floor(d)) > 1e-9
    private fun trimNum(v: Double): String = if (v == Math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toBigDecimal().stripTrailingZeros().toPlainString()

    fun isNumeric(s: Int, r: Int, c: Int): Boolean {
        val cell = cell(s, r, c) ?: return false
        return when (cell.cellType) {
            CellType.NUMERIC -> true
            CellType.FORMULA -> runCatching { evaluator.evaluate(cell)?.cellType == CellType.NUMERIC }.getOrDefault(false)
            else -> false
        }
    }

    fun numericValue(s: Int, r: Int, c: Int): Double? {
        val cell = cell(s, r, c) ?: return null
        return runCatching {
            when (cell.cellType) {
                CellType.NUMERIC -> cell.numericCellValue
                CellType.FORMULA -> evaluator.evaluate(cell)?.takeIf { it.cellType == CellType.NUMERIC }?.numberValue
                CellType.STRING -> cell.stringCellValue.trim().toDoubleOrNull()
                else -> null
            }
        }.getOrNull()
    }

    fun look(s: Int, r: Int, c: Int): CellLook? {
        val st = cell(s, r, c)?.cellStyle ?: sheet(s).getRow(r)?.rowStyle ?: sheet(s).getColumnStyle(c) ?: return null
        return lookOf(st)
    }

    private val lookCache = HashMap<Int, CellLook>()
    fun lookOf(st: CellStyle): CellLook = lookCache.getOrPut(st.index.toInt()) {
        val font = wb.getFontAt(st.fontIndex)
        CellLook(
            bold = font.bold, italic = font.italic, underline = font.underline.toInt() != 0, strike = font.strikeout,
            fontSize = font.fontHeightInPoints.toFloat(), fontName = font.fontName,
            color = fontColor(font), fill = fillColor(st),
            hAlign = when (st.alignment) { HorizontalAlignment.LEFT -> HAlign.LEFT; HorizontalAlignment.CENTER, HorizontalAlignment.CENTER_SELECTION -> HAlign.CENTER; HorizontalAlignment.RIGHT -> HAlign.RIGHT; else -> HAlign.GENERAL },
            vAlign = when (st.verticalAlignment) { VerticalAlignment.TOP -> VAlign.TOP; VerticalAlignment.CENTER -> VAlign.CENTER; else -> VAlign.BOTTOM },
            wrap = st.wrapText,
            borderTop = st.borderTop != BorderStyle.NONE, borderBottom = st.borderBottom != BorderStyle.NONE,
            borderLeft = st.borderLeft != BorderStyle.NONE, borderRight = st.borderRight != BorderStyle.NONE,
            dataFormat = st.dataFormatString ?: "General",
        )
    }

    private fun fontColor(f: org.apache.poi.ss.usermodel.Font): Int? = runCatching {
        when (f) {
            is XSSFFont -> f.xssfColor?.let { rgbOf(it) }
            is HSSFFont -> (wb as HSSFWorkbook).customPalette.getColor(f.color)?.triplet?.let { t -> if (t[0] == 0.toShort() && t[1] == 0.toShort() && t[2] == 0.toShort()) null else argb(t[0].toInt(), t[1].toInt(), t[2].toInt()) }
            else -> null
        }
    }.getOrNull()

    private fun fillColor(st: CellStyle): Int? = runCatching {
        if (st.fillPattern == FillPatternType.NO_FILL) return@runCatching null
        when (st) {
            is XSSFCellStyle -> st.fillForegroundXSSFColor?.let { rgbOf(it) }
            is HSSFCellStyle -> (wb as HSSFWorkbook).customPalette.getColor(st.fillForegroundColor)?.triplet?.let { t -> argb(t[0].toInt(), t[1].toInt(), t[2].toInt()) }
            else -> null
        }
    }.getOrNull()

    private fun rgbOf(c: XSSFColor): Int? {
        val b = c.rgbWithTint ?: c.rgb ?: return null
        val off = if (b.size == 4) 1 else 0
        return argb(b[off].toInt() and 0xFF, b[off + 1].toInt() and 0xFF, b[off + 2].toInt() and 0xFF)
    }

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** Column width in "Excel pixels" at 100% zoom. */
    fun colWidthPx(s: Int, c: Int): Float = sheet(s).getColumnWidthInPixels(c).takeIf { it > 0 } ?: 64f
    fun isColHidden(s: Int, c: Int) = sheet(s).isColumnHidden(c)
    fun rowHeightPt(s: Int, r: Int): Float {
        val row = sheet(s).getRow(r)
        if (row?.zeroHeight == true) return 0f
        return row?.heightInPoints ?: sheet(s).defaultRowHeightInPoints
    }

    fun merged(s: Int): List<Merged> = sheet(s).mergedRegions.map { Merged(it.firstRow, it.firstColumn, it.lastRow, it.lastColumn) }

    fun freeze(s: Int): Pair<Int, Int> {
        val p = sheet(s).paneInformation ?: return 0 to 0
        return if (p.isFreezePane) p.horizontalSplitTopRow.toInt() to p.verticalSplitLeftColumn.toInt() else 0 to 0
    }

    // ---------------- editing ----------------

    private fun rowOf(s: Int, r: Int): Row = sheet(s).getRow(r) ?: sheet(s).createRow(r)
    private fun cellOf(s: Int, r: Int, c: Int): Cell = rowOf(s, r).getCell(c) ?: rowOf(s, r).createCell(c)

    /**
     * Sets a cell from typed text: `=…` formula (validated by POI's parser), numbers, percentages,
     * dates (yyyy-mm-dd / yyyy/m/d), TRUE/FALSE, otherwise text. Returns an error message or null.
     */
    fun setInput(s: Int, r: Int, c: Int, text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) {
            sheet(s).getRow(r)?.getCell(c)?.let { rowOf(s, r).removeCell(it) }
            evaluator.clearAllCachedResultValues()
            return null
        }
        val cell = cellOf(s, r, c)
        when {
            t.startsWith("=") && t.length > 1 -> {
                val f = t.substring(1).replace('，', ',').replace('（', '(').replace('）', ')')
                try {
                    cell.cellFormula = f
                } catch (e: FormulaParseException) {
                    return tr("公式有误：%s", e.message?.substringBefore('\n')?.take(80))
                } catch (e: Exception) {
                    return tr("公式有误：%s", e.message?.take(80))
                }
            }
            t.endsWith("%") && t.dropLast(1).replace(",", "").toDoubleOrNull() != null -> {
                cell.setCellValue(t.dropLast(1).replace(",", "").toDouble() / 100)
                if (!(cell.cellStyle.dataFormatString ?: "").contains('%')) applyStyle(s, CellRange.single(r, c), StyleChange(dataFormat = "0.00%"))
            }
            t.replace(",", "").toDoubleOrNull() != null && !t.startsWith("0") || t == "0" || Regex("^-?0\\.\\d+$").matches(t) -> cell.setCellValue(t.replace(",", "").toDouble())
            parseDate(t) != null -> {
                cell.setCellValue(parseDate(t)!!)
                if (!DateUtil.isCellDateFormatted(cell)) applyStyle(s, CellRange.single(r, c), StyleChange(dataFormat = if (t.contains(':')) "yyyy-mm-dd hh:mm" else "yyyy-mm-dd"))
            }
            t.equals("TRUE", true) || t.equals("FALSE", true) -> cell.setCellValue(t.equals("TRUE", true))
            else -> cell.setCellValue(text)
        }
        evaluator.clearAllCachedResultValues()
        return null
    }

    private fun parseDate(t: String): java.util.Date? {
        val patterns = listOf("yyyy-MM-dd HH:mm", "yyyy/M/d HH:mm", "yyyy-MM-dd", "yyyy/M/d", "yyyy.M.d", "yyyy年M月d日") // i18n:keep
        for (p in patterns) {
            val f = SimpleDateFormat(p, Locale.US).apply { isLenient = false }
            val d = runCatching { f.parse(t) }.getOrNull()
            if (d != null && f.format(d).length >= t.length - 2) return d
        }
        return null
    }

    fun clear(s: Int, range: CellRange) {
        for (r in range.r1..range.r2) { val row = sheet(s).getRow(r) ?: continue; for (c in range.c1..range.c2) row.getCell(c)?.let { row.removeCell(it) } }
        evaluator.clearAllCachedResultValues()
    }

    fun applyStyle(s: Int, range: CellRange, ch: StyleChange) {
        for (r in range.r1..range.r2) for (c in range.c1..range.c2) {
            val cell = cellOf(s, r, c)
            cell.cellStyle = derivedStyle(cell.cellStyle, ch, borderSidesFor(ch.borders, range, r, c))
        }
        lookCache.clear()
    }

    private fun borderSidesFor(mode: BorderMode?, rg: CellRange, r: Int, c: Int): BooleanArray? = when (mode) {
        null -> null
        BorderMode.NONE -> booleanArrayOf(false, false, false, false)
        BorderMode.ALL -> booleanArrayOf(true, true, true, true)
        BorderMode.OUTER -> booleanArrayOf(r == rg.r1, r == rg.r2, c == rg.c1, c == rg.c2)
        BorderMode.BOTTOM -> booleanArrayOf(false, r == rg.r2, false, false)
    }

    /** Clone-on-write style with a cache so repeated formatting never explodes the style table. */
    private fun derivedStyle(base: CellStyle, ch: StyleChange, borders: BooleanArray?): CellStyle {
        val key = "${base.index}|$ch|${borders?.joinToString()}"
        styleCache[key]?.let { return it }
        val st = wb.createCellStyle()
        st.cloneStyleFrom(base)
        val oldFont = wb.getFontAt(base.fontIndex)
        if (listOf(ch.bold, ch.italic, ch.underline, ch.strike, ch.fontSize, ch.fontName, ch.color).any { it != null } || ch.clearColor) {
            val f = wb.createFont()
            f.bold = ch.bold ?: oldFont.bold
            f.italic = ch.italic ?: oldFont.italic
            f.underline = if (ch.underline ?: (oldFont.underline.toInt() != 0)) org.apache.poi.ss.usermodel.Font.U_SINGLE else org.apache.poi.ss.usermodel.Font.U_NONE
            f.strikeout = ch.strike ?: oldFont.strikeout
            f.fontHeightInPoints = (ch.fontSize ?: oldFont.fontHeightInPoints.toFloat()).toInt().toShort()
            f.fontName = ch.fontName ?: oldFont.fontName
            val color = if (ch.clearColor) null else ch.color ?: fontColor(oldFont)
            if (color != null) setFontColor(f, color)
            st.setFont(f)
        }
        if (ch.clearFill) st.fillPattern = FillPatternType.NO_FILL
        ch.fill?.let { setFill(st, it) }
        ch.hAlign?.let { st.alignment = when (it) { HAlign.LEFT -> HorizontalAlignment.LEFT; HAlign.CENTER -> HorizontalAlignment.CENTER; HAlign.RIGHT -> HorizontalAlignment.RIGHT; else -> HorizontalAlignment.GENERAL } }
        ch.vAlign?.let { st.verticalAlignment = when (it) { VAlign.TOP -> VerticalAlignment.TOP; VAlign.CENTER -> VerticalAlignment.CENTER; else -> VerticalAlignment.BOTTOM } }
        ch.wrap?.let { st.wrapText = it }
        ch.dataFormat?.let { st.dataFormat = wb.createDataFormat().getFormat(it) }
        if (borders != null) {
            fun b(on: Boolean) = if (on) BorderStyle.THIN else BorderStyle.NONE
            st.borderTop = b(borders[0]); st.borderBottom = b(borders[1]); st.borderLeft = b(borders[2]); st.borderRight = b(borders[3])
        }
        styleCache[key] = st
        return st
    }

    private fun setFontColor(f: org.apache.poi.ss.usermodel.Font, argb: Int) {
        when (f) {
            is XSSFFont -> f.setColor(XSSFColor(byteArrayOf((argb shr 16).toByte(), (argb shr 8).toByte(), argb.toByte()), null))
            is HSSFFont -> f.color = (wb as HSSFWorkbook).customPalette.findSimilarColor((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF).index
        }
    }

    private fun setFill(st: CellStyle, argb: Int) {
        st.fillPattern = FillPatternType.SOLID_FOREGROUND
        when (st) {
            is XSSFCellStyle -> st.setFillForegroundColor(XSSFColor(byteArrayOf((argb shr 16).toByte(), (argb shr 8).toByte(), argb.toByte()), null))
            is HSSFCellStyle -> st.fillForegroundColor = (wb as HSSFWorkbook).customPalette.findSimilarColor((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF).index
        }
    }

    fun merge(s: Int, range: CellRange): String? {
        if (range.rows * range.cols < 2) return tr("请选择至少两个单元格")
        val sh = sheet(s)
        // Remove overlapping merges first.
        for (i in sh.numMergedRegions - 1 downTo 0) {
            val m = sh.getMergedRegion(i)
            if (m.intersects(CellRangeAddress(range.r1, range.r2, range.c1, range.c2))) sh.removeMergedRegion(i)
        }
        sh.addMergedRegion(CellRangeAddress(range.r1, range.r2, range.c1, range.c2))
        return null
    }

    fun unmerge(s: Int, range: CellRange) {
        val sh = sheet(s)
        for (i in sh.numMergedRegions - 1 downTo 0) {
            if (sh.getMergedRegion(i).intersects(CellRangeAddress(range.r1, range.r2, range.c1, range.c2))) sh.removeMergedRegion(i)
        }
    }

    fun insertRows(s: Int, at: Int, count: Int = 1) {
        val sh = sheet(s)
        if (at <= sh.lastRowNum) sh.shiftRows(at, sh.lastRowNum, count, true, false)
        evaluator.clearAllCachedResultValues()
    }

    fun deleteRows(s: Int, from: Int, count: Int = 1) {
        val sh = sheet(s)
        for (r in from until from + count) sh.getRow(r)?.let { sh.removeRow(it) }
        val start = from + count
        if (start <= sh.lastRowNum) sh.shiftRows(start, sh.lastRowNum, -count, true, false)
        evaluator.clearAllCachedResultValues()
    }

    fun insertCols(s: Int, at: Int, count: Int = 1) {
        val sh = sheet(s)
        val last = lastCol(s)
        if (at <= last) sh.shiftColumns(at, last, count)
        evaluator.clearAllCachedResultValues()
    }

    fun deleteCols(s: Int, from: Int, count: Int = 1) {
        val sh = sheet(s)
        for (row in sh) for (c in from until from + count) row.getCell(c)?.let { row.removeCell(it) }
        val last = lastCol(s)
        if (from + count <= last) sh.shiftColumns(from + count, last, -count)
        evaluator.clearAllCachedResultValues()
    }

    fun setColWidthPx(s: Int, c: Int, px: Float) {
        // Excel width unit = 1/256 of a character (7px default font).
        sheet(s).setColumnWidth(c, (px / 7f * 256f).toInt().coerceIn(256, 255 * 256))
    }

    fun setRowHeightPt(s: Int, r: Int, pt: Float) { rowOf(s, r).heightInPoints = pt.coerceIn(4f, 409f) }

    fun setFreeze(s: Int, rows: Int, cols: Int) {
        if (rows == 0 && cols == 0) sheet(s).createFreezePane(0, 0) else sheet(s).createFreezePane(cols, rows)
    }

    fun addSheet(name: String): Int { wb.createSheet(uniqueSheetName(name)); return wb.numberOfSheets - 1 }

    fun renameSheet(i: Int, name: String): String? {
        val n = name.trim()
        if (n.isEmpty() || n.length > 31 || n.any { it in "\\/?*[]:" }) return tr("名称无效（不超过 31 个字符，且不含 \\ / ? * [ ] :）")
        if ((0 until wb.numberOfSheets).any { it != i && wb.getSheetName(it).equals(n, true) }) return tr("已存在同名工作表")
        wb.setSheetName(i, n)
        return null
    }

    fun deleteSheet(i: Int): String? {
        if (wb.numberOfSheets <= 1) return tr("工作簿至少需要保留一个工作表")
        wb.removeSheetAt(i)
        if (activeSheet >= wb.numberOfSheets) activeSheet = wb.numberOfSheets - 1
        evaluator.clearAllCachedResultValues()
        return null
    }

    fun uniqueSheetName(base: String): String {
        var n = base; var i = 2
        while ((0 until wb.numberOfSheets).any { wb.getSheetName(it).equals(n, true) }) n = "$base$i".also { i++ }
        return n
    }

    /**
     * Sorts the rows of [range] by column [byCol]. Cell values, formulas and styles move with
     * their row. Numbers sort before text (Excel order); empty cells always last.
     */
    fun sort(s: Int, range: CellRange, byCol: Int, ascending: Boolean, hasHeader: Boolean) {
        val first = if (hasHeader) range.r1 + 1 else range.r1
        if (first >= range.r2) return
        data class Snap(val type: CellType?, val num: Double, val str: String?, val bool: Boolean, val formula: String?, val style: CellStyle?)
        val rows = (first..range.r2).map { r ->
            (range.c1..range.c2).map { c ->
                val cell = cell(s, r, c)
                if (cell == null) Snap(null, 0.0, null, false, null, null) else when (cell.cellType) {
                    CellType.NUMERIC -> Snap(CellType.NUMERIC, cell.numericCellValue, null, false, null, cell.cellStyle)
                    CellType.STRING -> Snap(CellType.STRING, 0.0, cell.stringCellValue, false, null, cell.cellStyle)
                    CellType.BOOLEAN -> Snap(CellType.BOOLEAN, 0.0, null, cell.booleanCellValue, null, cell.cellStyle)
                    CellType.FORMULA -> Snap(CellType.FORMULA, 0.0, null, false, cell.cellFormula, cell.cellStyle)
                    else -> Snap(CellType.BLANK, 0.0, null, false, null, cell.cellStyle)
                }
            } to (first + 0)
        }.mapIndexed { i, p -> p.first to (first + i) }
        val keyIdx = byCol - range.c1
        val collator = java.text.Collator.getInstance(Locale.CHINA)
        val sorted = rows.sortedWith { a, b ->
            val ka = numericValue(s, a.second, byCol); val kb = numericValue(s, b.second, byCol)
            val ta = display(s, a.second, byCol); val tb = display(s, b.second, byCol)
            val emptyA = ta.isEmpty(); val emptyB = tb.isEmpty()
            when {
                emptyA && emptyB -> 0
                emptyA -> 1
                emptyB -> -1
                else -> {
                    val c = when {
                        ka != null && kb != null -> ka.compareTo(kb)
                        ka != null -> -1
                        kb != null -> 1
                        else -> collator.compare(ta, tb)
                    }
                    if (ascending) c else -c
                }
            }
        }
        if (keyIdx < 0) return
        sorted.forEachIndexed { i, (snaps, _) ->
            val r = first + i
            snaps.forEachIndexed { j, sn ->
                val c = range.c1 + j
                if (sn.type == null) { sheet(s).getRow(r)?.getCell(c)?.let { rowOf(s, r).removeCell(it) }; return@forEachIndexed }
                val cell = cellOf(s, r, c)
                when (sn.type) {
                    CellType.NUMERIC -> cell.setCellValue(sn.num)
                    CellType.STRING -> cell.setCellValue(sn.str)
                    CellType.BOOLEAN -> cell.setCellValue(sn.bool)
                    CellType.FORMULA -> runCatching { cell.cellFormula = sn.formula } .onFailure { cell.setCellValue("=" + sn.formula) }
                    else -> cell.setBlank()
                }
                sn.style?.let { cell.cellStyle = it }
            }
        }
        evaluator.clearAllCachedResultValues()
    }

    /** Distinct display values in a column (for the filter picker). */
    fun distinctValues(s: Int, col: Int, fromRow: Int, toRow: Int): List<String> =
        (fromRow..toRow).map { display(s, it, col) }.distinct().sortedWith(java.text.Collator.getInstance(Locale.CHINA))

    /** Hides rows whose value in [col] is not in [keep]; writes an AutoFilter range to the file. */
    fun applyFilter(s: Int, headerRow: Int, lastRow: Int, col: Int, keep: Set<String>, c1: Int, c2: Int) {
        for (r in headerRow + 1..lastRow) {
            val show = display(s, r, col) in keep
            rowOf(s, r).zeroHeight = !show
        }
        runCatching { sheet(s).setAutoFilter(CellRangeAddress(headerRow, lastRow, c1, c2)) }
    }

    fun clearFilter(s: Int) {
        for (row in sheet(s)) if (row.zeroHeight) row.zeroHeight = false
    }

    data class Hit(val sheet: Int, val row: Int, val col: Int)

    fun find(query: String, matchCase: Boolean, allSheets: Boolean, from: Int): List<Hit> {
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<Hit>()
        val sheets = if (allSheets) (0 until sheetCount).toList() else listOf(from)
        for (s in sheets) for (row in sheet(s)) for (cell in row) {
            val v = display(s, cell.rowIndex, cell.columnIndex)
            if (v.contains(query, ignoreCase = !matchCase)) out += Hit(s, cell.rowIndex, cell.columnIndex)
        }
        return out
    }

    /** Replaces text inside non-formula string cells. Returns the number of replacements. */
    fun replaceAll(query: String, replacement: String, matchCase: Boolean, s: Int): Int {
        var n = 0
        for (row in sheet(s)) for (cell in row) if (cell.cellType == CellType.STRING) {
            val v = cell.stringCellValue
            if (v.contains(query, !matchCase)) { cell.setCellValue(v.replace(query, replacement, !matchCase)); n++ }
        }
        evaluator.clearAllCachedResultValues()
        return n
    }

    // ---------------- persistence ----------------

    /** CSV source encoding / delimiter / line endings, reused on save. */
    @Volatile var textDialect: com.paper.core.engine.word.TextDialect? = null

    fun write(out: OutputStream, format: DocFormat) {
        when (format) {
            DocFormat.CSV -> CsvCodec.write(this, activeSheet, out)
            DocFormat.XLSX, DocFormat.XLS -> {
                runCatching { evaluator.evaluateAll() } // refresh cached formula results so other apps show values
                wb.write(out)
            }
            else -> error(tr("不支持写入 %s", format.label))
        }
    }

    /** Full snapshot used for undo of structural operations. */
    fun snapshot(): ByteArray = ByteArrayOutputStream().also { wb.write(it) }.toByteArray()

    fun restore(bytes: ByteArray) {
        val active = activeSheet
        wb = if (isXssf) XSSFWorkbook(ByteArrayInputStream(bytes)) else HSSFWorkbook(ByteArrayInputStream(bytes))
        evaluator = wb.creationHelper.createFormulaEvaluator()
        styleCache.clear(); lookCache.clear()
        if (active < wb.numberOfSheets) activeSheet = active
    }

    fun close() = runCatching { wb.close() }

    /** Approximate memory weight — large workbooks skip full-snapshot undo. */
    fun approxCells(): Long { var n = 0L; for (i in 0 until sheetCount) for (r in sheet(i)) n += r.physicalNumberOfCells; return n }

    companion object {
        fun load(file: File, format: DocFormat): SheetDoc = when (format) {
            DocFormat.XLSX -> SheetDoc(FileInputStream(file).use { XSSFWorkbook(it) }, format, emptyList())
            DocFormat.XLS -> SheetDoc(FileInputStream(file).use { HSSFWorkbook(it) }, format, emptyList())
            DocFormat.CSV -> SheetDoc(CsvCodec.read(file), format, listOf(tr("CSV 仅保存单元格内容；格式与多工作表需另存为 XLSX")))
                .also { it.textDialect = com.paper.core.engine.word.TextDialect.detect(file.readBytes()) }
            DocFormat.ODS -> SheetDoc(OdsCodec.read(file), format, listOf(tr("ODS 文件已导入，保存时将另存为 XLSX")))
            else -> error(tr("不是表格文件"))
        }

        fun blank(): SheetDoc {
            val wb = XSSFWorkbook()
            wb.createSheet("Sheet1")
            return SheetDoc(wb, DocFormat.XLSX, emptyList())
        }

        /** Re-opens a [snapshot] as an independent document (used to serialise off the UI thread). */
        fun fromBytes(bytes: ByteArray, xssf: Boolean, format: DocFormat): SheetDoc =
            SheetDoc(if (xssf) XSSFWorkbook(ByteArrayInputStream(bytes)) else HSSFWorkbook(ByteArrayInputStream(bytes)), format, emptyList())

        fun colName(c: Int): String = CellReference.convertNumToColString(c)
    }
}
