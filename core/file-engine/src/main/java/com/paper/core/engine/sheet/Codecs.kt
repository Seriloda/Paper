package com.paper.core.engine.sheet

import com.paper.core.common.tr
import android.util.Xml
import com.paper.core.engine.word.TxtCodec
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipFile

/** RFC 4180 CSV with delimiter + encoding detection. Numbers become numeric cells. */
object CsvCodec {
    fun read(file: File): Workbook {
        val bytes = file.readBytes()
        val text = TxtCodec.decode(bytes)
        val delim = com.paper.core.engine.word.TextDialect.detect(bytes, text).delimiter
        val wb = XSSFWorkbook()
        val sh = wb.createSheet("Sheet1")
        var r = 0
        parse(text, delim) { fields ->
            val row = sh.createRow(r++)
            fields.forEachIndexed { c, v ->
                if (v.isEmpty()) return@forEachIndexed
                val cell = row.createCell(c)
                val num = v.trim().toDoubleOrNull()
                if (num != null && !(v.length > 1 && v.startsWith("0") && !v.startsWith("0."))) cell.setCellValue(num) else cell.setCellValue(v)
            }
        }
        return wb
    }

    private fun parse(text: String, delim: Char, onRow: (List<String>) -> Unit) {
        val fields = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { sb.append('"'); i++ } else inQuotes = false
                } else sb.append(ch)
            } else when (ch) {
                '"' -> inQuotes = true
                delim -> { fields += sb.toString(); sb.setLength(0) }
                '\r' -> {}
                '\n' -> { fields += sb.toString(); sb.setLength(0); onRow(fields.toList()); fields.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        if (sb.isNotEmpty() || fields.isNotEmpty()) { fields += sb.toString(); onRow(fields.toList()) }
    }

    /** Writes one sheet in [dialect] (the source file's encoding, BOM, line endings and delimiter). */
    fun write(doc: SheetDoc, s: Int, out: OutputStream, dialect: com.paper.core.engine.word.TextDialect = doc.textDialect ?: com.paper.core.engine.word.TextDialect.CSV_DEFAULT) {
        val lastCol = doc.lastCol(s)
        val d = dialect.delimiter
        val sb = StringBuilder()
        for (r in 0..doc.lastRow(s)) {
            val line = (0..maxOf(0, lastCol)).joinToString(d.toString()) { c ->
                val v = doc.display(s, r, c)
                if (v.any { it == d || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
            }
            sb.append(line).append('\n')
        }
        out.write(dialect.encode(sb.toString()))
    }
}

/** OpenDocument spreadsheet import: values, types and simple formulas. */
object OdsCodec {
    private const val TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"
    private const val OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0"

    fun read(file: File): Workbook {
        val wb = XSSFWorkbook()
        ZipFile(file).use { zip ->
            val e = zip.getEntry("content.xml") ?: error(tr("不是有效的 ODS 文件"))
            zip.getInputStream(e).use { input ->
                val p = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true); setInput(input, "UTF-8") }
                var sheet: org.apache.poi.ss.usermodel.Sheet? = null
                var r = 0; var c = 0
                var rowRepeat = 1; var colRepeat = 1
                var type: String? = null; var value: String? = null; var formula: String? = null
                val text = StringBuilder()
                var inCell = false
                val pendingRows = ArrayList<List<Triple<Int, String?, Triple<String?, String?, String>>>>()
                var rowCells = ArrayList<Triple<Int, String?, Triple<String?, String?, String>>>()
                while (p.next() != XmlPullParser.END_DOCUMENT) {
                    when (p.eventType) {
                        XmlPullParser.START_TAG -> when {
                            p.name == "table" && p.namespace == TABLE -> { sheet = wb.createSheet(p.getAttributeValue(TABLE, "name")?.take(31)?.let { n -> if (wb.getSheet(n) != null) "$n${wb.numberOfSheets}" else n } ?: "Sheet${wb.numberOfSheets + 1}"); r = 0 }
                            p.name == "table-row" -> { rowRepeat = (p.getAttributeValue(TABLE, "number-rows-repeated")?.toIntOrNull() ?: 1).coerceAtMost(1000); c = 0; rowCells = ArrayList() }
                            p.name == "table-cell" || p.name == "covered-table-cell" -> {
                                colRepeat = (p.getAttributeValue(TABLE, "number-columns-repeated")?.toIntOrNull() ?: 1).coerceAtMost(256)
                                type = p.getAttributeValue(OFFICE, "value-type")
                                value = p.getAttributeValue(OFFICE, "value") ?: p.getAttributeValue(OFFICE, "date-value") ?: p.getAttributeValue(OFFICE, "boolean-value")
                                formula = p.getAttributeValue(TABLE, "formula")
                                text.setLength(0); inCell = true
                            }
                            p.name == "p" && inCell && text.isNotEmpty() -> text.append('\n')
                            p.name == "s" && inCell -> text.append(' ')
                        }
                        XmlPullParser.TEXT -> if (inCell) text.append(p.text)
                        XmlPullParser.END_TAG -> when {
                            p.name == "table-cell" || p.name == "covered-table-cell" -> {
                                inCell = false
                                val hasContent = type != null || text.isNotEmpty() || formula != null
                                if (hasContent) for (k in 0 until colRepeat) rowCells += Triple(c + k, type, Triple(value, formula, text.toString()))
                                c += colRepeat
                            }
                            p.name == "table-row" -> {
                                val sh = sheet
                                if (sh != null && rowCells.isNotEmpty()) for (k in 0 until rowRepeat) {
                                    val row = sh.createRow(r + k)
                                    for ((col, t, v) in rowCells) {
                                        if (col > 16383) continue
                                        val cell = row.createCell(col)
                                        val (valAttr, f, txt) = v
                                        val excel = f?.let { convertFormula(it) }
                                        if (excel != null && runCatching { cell.cellFormula = excel }.isSuccess) continue
                                        when (t) {
                                            "float", "percentage", "currency" -> valAttr?.toDoubleOrNull()?.let { cell.setCellValue(it) } ?: cell.setCellValue(txt)
                                            "boolean" -> cell.setCellValue(valAttr == "true")
                                            else -> cell.setCellValue(txt)
                                        }
                                    }
                                }
                                r += rowRepeat
                            }
                        }
                    }
                }
                pendingRows.clear()
            }
        }
        if (wb.numberOfSheets == 0) wb.createSheet("Sheet1")
        return wb
    }

    /** "of:=SUM([.A1:.B3];2)" → "SUM(A1:B3,2)". */
    fun convertFormula(f: String): String? {
        var s = f.substringAfter("=", "")
        if (s.isEmpty()) return null
        s = Regex("\\[\\$?([^\\]]*?)\\]").replace(s) { m -> m.groupValues[1].replace(".", "").replace("$", "") }
        s = s.replace(';', ',')
        return s
    }

    @Suppress("unused") private val keep = CellType.BLANK
}
