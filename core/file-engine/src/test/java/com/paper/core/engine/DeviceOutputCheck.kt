package com.paper.core.engine

import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.xslf.usermodel.XMLSlideShow
import org.apache.poi.xslf.usermodel.XSLFPictureShape
import org.apache.poi.xslf.usermodel.XSLFTextShape
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * Describes files pulled back from the device (PAPER_CHECK = folder) into PAPER_CHECK/report.txt,
 * using POI directly — independent of Paper's own reading code.
 */
class DeviceOutputCheck {
    @Test fun describe() {
        val dirName = System.getenv("PAPER_CHECK")
        Assume.assumeTrue(dirName != null)
        val dir = File(dirName!!)
        val sb = StringBuilder()
        dir.listFiles()!!.filter { it.isFile && it.name != "report.txt" }.sortedBy { it.name }.forEach { f ->
            sb.append("===== ${f.name} (${f.length()} bytes)\n")
            runCatching {
                when (f.extension.lowercase()) {
                    "docx" -> docx(f, sb)
                    "xlsx", "xls" -> sheet(f, sb)
                    "pptx" -> pptx(f, sb)
                    "pdf" -> pdf(f, sb)
                    "csv", "txt", "rtf" -> sb.append(f.readText(Charsets.UTF_8)).append('\n')
                    else -> sb.append("(skipped)\n")
                }
            }.onFailure { sb.append("!! CANNOT OPEN: $it\n") }
        }
        File(dir, "report.txt").writeText(sb.toString(), Charsets.UTF_8)
    }

    private fun docx(f: File, sb: StringBuilder) {
        XWPFDocument(f.inputStream()).use { d ->
            d.paragraphs.forEachIndexed { i, p ->
                val runs = p.runs.joinToString(" | ") { r ->
                    val fl = listOfNotNull("B".takeIf { r.isBold }, "I".takeIf { r.isItalic }, "U".takeIf { r.underline != org.apache.poi.xwpf.usermodel.UnderlinePatterns.NONE }, "S".takeIf { r.isStrikeThrough },
                        r.color?.let { "#$it" }, r.fontSizeAsDouble?.let { "${it}pt" }, r.fontFamily)
                    "${r.text()}{${fl.joinToString(",")}}"
                }
                sb.append("P$i style=${p.style} align=${p.alignment} ind1=${p.indentationFirstLine} after=${p.spacingAfter} num=${p.numID}: $runs\n")
            }
            d.tables.forEachIndexed { i, t -> sb.append("T$i: ${t.rows.joinToString(" / ") { r -> r.tableCells.joinToString(",") { it.text } }}\n") }
            sb.append("pictures=${d.allPictures.size} headers=${d.headerList.map { it.text.trim() }}\n")
        }
        ZipFile(f).use { z ->
            val xml = z.getInputStream(z.getEntry("word/document.xml")).readBytes().toString(Charsets.UTF_8)
            sb.append("bookmark Keep_Me=${xml.contains("Keep_Me")} pageBreak=${xml.contains("w:type=\"page\"")} hyperlink=${xml.contains("w:hyperlink")} sectPr=${xml.contains("w:pgSz")}\n")
        }
    }

    private fun sheet(f: File, sb: StringBuilder) {
        WorkbookFactory.create(f, null, true).use { wb ->
            val ev = wb.creationHelper.createFormulaEvaluator()
            for (si in 0 until wb.numberOfSheets) {
                val s = wb.getSheetAt(si)
                sb.append("Sheet '${s.sheetName}' freeze=${s.paneInformation?.let { "${it.horizontalSplitTopRow},${it.verticalSplitLeftColumn}" }} merged=${s.mergedRegions.map { it.formatAsString() }} autofilter=${(s as? org.apache.poi.xssf.usermodel.XSSFSheet)?.ctWorksheet?.isSetAutoFilter}\n")
                for (r in s) {
                    val cells = r.map { c ->
                        val v = when (c.cellType) {
                            CellType.FORMULA -> "=${c.cellFormula} -> ${runCatching { ev.evaluate(c)?.formatAsString() }.getOrNull()}"
                            CellType.NUMERIC -> c.numericCellValue.toString() + (c.cellStyle.dataFormatString.takeIf { it != "General" }?.let { " [$it]" } ?: "")
                            else -> c.toString()
                        }
                        val font = wb.getFontAt(c.cellStyle.fontIndex)
                        val fmt = listOfNotNull("B".takeIf { font.bold }, "I".takeIf { font.italic }, c.cellStyle.fillForegroundColorColor?.let { "fill" }, c.cellStyle.borderBottom.takeIf { it != org.apache.poi.ss.usermodel.BorderStyle.NONE }?.let { "border" })
                        "${c.address}:$v${if (fmt.isEmpty()) "" else fmt.toString()}"
                    }
                    if (cells.isNotEmpty()) sb.append("  ${cells.joinToString("  ")}\n")
                }
                (s as? org.apache.poi.xssf.usermodel.XSSFSheet)?.let { xs -> sb.append("  charts=${xs.drawingPatriarch?.charts?.size ?: 0}\n") }
            }
        }
    }

    private fun pptx(f: File, sb: StringBuilder) {
        XMLSlideShow(f.inputStream()).use { p ->
            sb.append("slides=${p.slides.size}\n")
            p.slides.forEachIndexed { i, s ->
                val shapes = s.shapes.joinToString(" ; ") { sh ->
                    when (sh) {
                        is XSLFTextShape -> "text'${sh.text.replace("\n", "/")}'"
                        is XSLFPictureShape -> "picture"
                        else -> sh.javaClass.simpleName
                    }
                }
                sb.append("S$i layout=${s.slideLayout?.name}: $shapes\n")
            }
        }
    }

    private fun pdf(f: File, sb: StringBuilder) {
        val t = f.readBytes().toString(Charsets.ISO_8859_1)
        fun count(rx: String) = Regex(rx).findAll(t).count()
        sb.append("header=${t.take(8).trim()} pages~=${count("/Type\\s*/Page[^s]")} highlight=${count("/Subtype\\s*/Highlight")} underline=${count("/Subtype\\s*/Underline")} strike=${count("/Subtype\\s*/StrikeOut")} ink=${count("/Subtype\\s*/Ink")} freetext=${count("/Subtype\\s*/FreeText")} images=${count("/Subtype\\s*/Image")} encrypt=${t.contains("/Encrypt")} rotate=${Regex("/Rotate\\s+(\\d+)").findAll(t).map { it.groupValues[1] }.toList()} eof=${t.trimEnd().endsWith("%%EOF")}\n")
    }
}
