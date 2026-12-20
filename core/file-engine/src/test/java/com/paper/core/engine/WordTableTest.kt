package com.paper.core.engine

import com.paper.core.engine.word.Block
import com.paper.core.engine.word.DocxCodec
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Tables as Word writes them: a grid, merged cells, shading, styles, content controls. */
class WordTableTest {
    @get:Rule val tmp = TemporaryFolder()

    private val w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    private fun p(text: String, extra: String = "", rpr: String = "") =
        "<w:p>$extra<w:r>${if (rpr.isNotEmpty()) "<w:rPr>$rpr</w:rPr>" else ""}<w:t xml:space=\"preserve\">$text</w:t></w:r></w:p>"

    private fun tc(width: Int, body: String, pr: String = "") = "<w:tc><w:tcPr><w:tcW w:w=\"$width\" w:type=\"dxa\"/>$pr</w:tcPr>$body</w:tc>"

    /** A Word-style document: one table of three grid columns with every kind of merge, then a paragraph. */
    private fun wordDocx(): File {
        val table = """
            <w:tbl>
              <w:tblPr><w:tblStyle w:val="TableGrid"/><w:tblW w:w="0" w:type="auto"/><w:tblLook w:val="04A0"/></w:tblPr>
              <w:tblGrid><w:gridCol w:w="2000"/><w:gridCol w:w="3000"/><w:gridCol w:w="4000"/></w:tblGrid>
              <w:tr><w:trPr><w:tblHeader/></w:trPr>
                ${tc(5000, p("合并标题", "<w:pPr><w:jc w:val=\"center\"/></w:pPr>", "<w:b/>"), "<w:gridSpan w:val=\"2\"/><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"D9E2F3\"/>")}
                ${tc(4000, p("备注"))}
              </w:tr>
              <w:tr>
                ${tc(2000, p("纵向合并"), "<w:vMerge w:val=\"restart\"/><w:vAlign w:val=\"center\"/>")}
                ${tc(3000, p("第一行") + p("第二行"))}
                ${tc(4000, "<w:sdt><w:sdtPr/><w:sdtContent>${p("内容控件")}</w:sdtContent></w:sdt>")}
              </w:tr>
              <w:tr>
                ${tc(2000, "<w:p/>", "<w:vMerge/>")}
                ${tc(3000, p("B3", rpr = "<w:color w:val=\"C00000\"/>"))}
                ${tc(4000, p("C3"))}
              </w:tr>
            </w:tbl>"""
        val doc = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="$w"><w:body>$table${p("表后段落")}<w:sectPr><w:pgSz w:w="11906" w:h="16838"/></w:sectPr></w:body></w:document>"""
        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="$w">
              <w:style w:type="table" w:styleId="TableGrid"><w:name w:val="Table Grid"/>
                <w:tblPr><w:tblBorders>
                  <w:top w:val="single" w:sz="4" w:space="0" w:color="auto"/><w:left w:val="single" w:sz="4" w:space="0" w:color="auto"/>
                  <w:bottom w:val="single" w:sz="4" w:space="0" w:color="auto"/><w:right w:val="single" w:sz="4" w:space="0" w:color="auto"/>
                  <w:insideH w:val="single" w:sz="4" w:space="0" w:color="auto"/><w:insideV w:val="single" w:sz="4" w:space="0" w:color="auto"/>
                </w:tblBorders></w:tblPr></w:style>
            </w:styles>"""
        val f = tmp.newFile("word-table.docx")
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.trimIndent().toByteArray()); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
                </Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                </Relationships>""")
            put("word/_rels/document.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                </Relationships>""")
            put("word/document.xml", doc)
            put("word/styles.xml", styles)
        }
        return f
    }

    @Test fun word_table_is_read_with_its_layout() {
        val model = DocxCodec.read(wordDocx())
        val t = model.blocks.filterIsInstance<Block.Table>().single()
        assertEquals(listOf("合并标题", "备注"), t.rows[0])
        assertEquals(listOf("纵向合并", "第一行\n第二行", "内容控件"), t.rows[1])
        assertEquals(listOf("", "B3", "C3"), t.rows[2])
        assertTrue("header row", t.headerRow)
        val lay = assertNotNullLayout(t)
        assertEquals(listOf(100f, 150f, 200f), lay.colWidthsPt)
        assertTrue("borders from the table style", lay.borders)
        val head = lay.cells[0][0]
        assertEquals(2, head.span); assertEquals(0xFFD9E2F3.toInt(), head.fill); assertTrue(head.bold); assertEquals(1, head.align)
        assertEquals(Block.VMerge.RESTART, lay.cells[1][0].vMerge); assertEquals(1, lay.cells[1][0].vAlign)
        assertEquals(Block.VMerge.CONTINUE, lay.cells[2][0].vMerge)
        assertEquals(0xFFC00000.toInt(), lay.cells[2][1].color)
        assertTrue(t.merged)
        // The content control makes it read-only: it is kept exactly as it is.
        assertFalse(t.editable)
        assertTrue(model.blocks.any { it is Block.Paragraph && it.text == "表后段落" })
    }

    private fun assertNotNullLayout(t: Block.Table): Block.TableLayout { assertNotNull(t.layout); return t.layout!! }

    @Test fun merged_table_cell_edit_keeps_the_merges() {
        // Same table without the content control, so it can be edited.
        val src = wordDocx()
        val xml = java.util.zip.ZipFile(src).use { z -> z.getInputStream(z.getEntry("word/document.xml")).readBytes().toString(Charsets.UTF_8) }
        val plain = xml.replace("<w:sdt><w:sdtPr/><w:sdtContent>", "").replace("</w:sdtContent></w:sdt>", "")
        val f = tmp.newFile("plain.docx")
        ZipOutputStream(f.outputStream()).use { out ->
            java.util.zip.ZipFile(src).use { z ->
                for (e in z.entries()) {
                    out.putNextEntry(ZipEntry(e.name))
                    out.write(if (e.name == "word/document.xml") plain.toByteArray() else z.getInputStream(e).readBytes())
                    out.closeEntry()
                }
            }
        }
        val model = DocxCodec.read(f)
        val ti = model.blocks.indexOfFirst { it is Block.Table }
        val t = model.blocks[ti] as Block.Table
        assertTrue(t.editable); assertTrue(t.merged)
        val rows = t.rows.map { it.toMutableList() }.toMutableList(); rows[2][2] = "改过"
        val edited = model.copy(blocks = model.blocks.toMutableList().apply { set(ti, t.copy(rows = rows)) })
        val out = tmp.newFile("plain-out.docx")
        out.outputStream().use { DocxCodec.write(edited, f, it) }
        val b = FileInputStream(out).use { XWPFDocument(it) }
        val tb = b.tables.single()
        assertEquals(2, tb.getRow(0).tableCells.size)
        assertEquals("改过", tb.getRow(2).getCell(2).text)
        assertEquals("合并标题", tb.getRow(0).getCell(0).text)
        val back = DocxCodec.read(out).blocks.filterIsInstance<Block.Table>().single()
        assertEquals(2, back.layout!!.cells[0][0].span)
        assertEquals(Block.VMerge.CONTINUE, back.layout!!.cells[2][0].vMerge)
    }
}
