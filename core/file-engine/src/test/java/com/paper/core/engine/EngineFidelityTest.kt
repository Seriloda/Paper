package com.paper.core.engine

import com.paper.core.common.DocFormat
import com.paper.core.engine.archive.ArchiveEngine
import com.paper.core.engine.archive.ArchivePasswordException
import com.paper.core.engine.archive.Collision
import com.paper.core.engine.detect.FormatDetector
import com.paper.core.engine.sheet.CellRange
import com.paper.core.engine.sheet.CsvCodec
import com.paper.core.engine.sheet.SheetDoc
import com.paper.core.engine.slides.Box
import com.paper.core.engine.slides.PptxDoc
import com.paper.core.engine.word.Block
import com.paper.core.engine.word.DocxCodec
import com.paper.core.engine.word.TextRun
import org.apache.poi.util.Units
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Fidelity and safety tests for the on-device engines. They run on the JVM (no device needed)
 * against files generated here, so they are reproducible on any machine.
 */
class EngineFidelityTest {
    @get:Rule val tmp = TemporaryFolder()

    // ---------------------------------------------------------------- Word

    /** A tiny valid PNG (1x1 red pixel). */
    private val png = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 0x49, 0x48, 0x44, 0x52, 0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0,
        0x90.toByte(), 0x77, 0x53, 0xDE.toByte(), 0, 0, 0, 0x0C, 0x49, 0x44, 0x41, 0x54, 0x08, 0xD7.toByte(), 0x63, 0xF8.toByte(), 0xCF.toByte(), 0xC0.toByte(), 0, 0, 0x03, 0x01, 0x01, 0x00,
        0x18, 0xDD.toByte(), 0x8D.toByte(), 0xB0.toByte(), 0, 0, 0, 0, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
    )

    private fun sampleDocx(): File {
        val f = tmp.newFile("sample.docx")
        XWPFDocument().use { d ->
            d.createParagraph().apply { style = "Heading1"; createRun().setText("第一章 标题") }
            d.createParagraph().apply {
                createRun().apply { setText("粗体文字"); isBold = true; fontSize = 14 }
                createRun().apply { setText(" 普通文字 "); }
                createRun().apply { setText("红色斜体"); isItalic = true; color = "FF0000" }
            }
            d.createParagraph().createRun().setText("需要修改的段落")
            val t = d.createTable(2, 3)
            t.getRow(0).getCell(0).text = "表头A"; t.getRow(0).getCell(1).text = "表头B"; t.getRow(1).getCell(2).text = "数据"
            d.createParagraph().createRun().addPicture(ByteArrayInputStream(png), XWPFDocument.PICTURE_TYPE_PNG, "a.png", Units.toEMU(50.0), Units.toEMU(50.0))
            d.createParagraph().apply {
                createRun().setText("带书签的段落")
                // Custom markup Paper does not model: must survive untouched.
                ctp.addNewBookmarkStart().apply { name = "PaperKeep"; id = java.math.BigInteger.ONE }
                ctp.addNewBookmarkEnd().apply { id = java.math.BigInteger.ONE }
            }
            f.outputStream().use { d.write(it) }
        }
        return f
    }

    private fun bodyXml(f: File): String = ZipFile(f).use { z -> z.getInputStream(z.getEntry("word/document.xml")).readBytes().toString(Charsets.UTF_8) }

    @Test fun docx_unchanged_roundtrip_preserves_content() {
        val src = sampleDocx()
        val model = DocxCodec.read(src)
        val out = tmp.newFile("same.docx")
        out.outputStream().use { DocxCodec.write(model, src, it) }
        val a = FileInputStream(src).use { XWPFDocument(it) }
        val b = FileInputStream(out).use { XWPFDocument(it) }
        assertEquals(a.paragraphs.map { it.text }, b.paragraphs.map { it.text })
        assertEquals(1, b.tables.size)
        assertEquals("表头A", b.tables[0].getRow(0).getCell(0).text)
        assertEquals(1, b.allPictures.size)
        assertTrue(b.allPictures[0].data.contentEquals(png))
        assertTrue("bookmark kept", bodyXml(out).contains("PaperKeep"))
        assertEquals("no page setup invented", bodyXml(src).contains("w:pgSz"), bodyXml(out).contains("w:pgSz"))
        assertEquals("Heading1", b.paragraphs[0].style)
    }

    @Test fun docx_edit_one_paragraph_keeps_everything_else() {
        val src = sampleDocx()
        val model = DocxCodec.read(src)
        val idx = model.blocks.indexOfFirst { it is Block.Paragraph && it.text == "需要修改的段落" }
        assertTrue(idx >= 0)
        val p = model.blocks[idx] as Block.Paragraph
        val edited = model.copy(blocks = model.blocks.toMutableList().apply { set(idx, p.copy(runs = listOf(TextRun("已经修改的段落")))) })
        val out = tmp.newFile("edited.docx")
        out.outputStream().use { DocxCodec.write(edited, src, it) }
        val b = FileInputStream(out).use { XWPFDocument(it) }
        val texts = b.paragraphs.map { it.text }
        assertTrue(texts.contains("已经修改的段落"))
        assertFalse(texts.contains("需要修改的段落"))
        // formatting of untouched paragraph
        val runs = b.paragraphs.first { it.text.startsWith("粗体文字") }.runs
        assertTrue(runs[0].isBold); assertEquals(14.0, runs[0].fontSizeAsDouble ?: 0.0, 0.01)
        assertTrue(runs.first { it.text().contains("红色") }.isItalic)
        assertEquals("FF0000", runs.first { it.text().contains("红色") }.color)
        assertEquals(1, b.tables.size); assertEquals(1, b.allPictures.size)
        assertTrue(bodyXml(out).contains("PaperKeep"))
        assertEquals("Heading1", b.paragraphs[0].style)
    }

    @Test fun docx_table_cell_edit_is_written() {
        val src = sampleDocx()
        val model = DocxCodec.read(src)
        val ti = model.blocks.indexOfFirst { it is Block.Table }
        val t = model.blocks[ti] as Block.Table
        if (!t.editable) return
        val rows = t.rows.map { it.toMutableList() }.toMutableList(); rows[1][0] = "新值"
        val edited = model.copy(blocks = model.blocks.toMutableList().apply { set(ti, t.copy(rows = rows)) })
        val out = tmp.newFile("table.docx")
        out.outputStream().use { DocxCodec.write(edited, src, it) }
        val b = FileInputStream(out).use { XWPFDocument(it) }
        assertEquals("新值", b.tables[0].getRow(1).getCell(0).text)
        assertEquals("表头B", b.tables[0].getRow(0).getCell(1).text)
    }

    @Test fun docx_new_lists_and_heading_are_written() {
        // A blank document, as Paper creates it, then new heading / body / list paragraphs.
        val src = tmp.newFile("blank.docx")
        XWPFDocument().use { d -> d.createParagraph(); src.outputStream().use { d.write(it) } }
        val model = DocxCodec.read(src)
        fun para(text: String, style: com.paper.core.engine.word.ParaStyle) = Block.Paragraph(listOf(TextRun(text)), style)
        val base = com.paper.core.engine.word.ParaStyle()
        val blocks = listOf(
            para("Project Plan", base.copy(heading = 1, baseSizePt = 20f, baseBold = true)),
            para("Body", base),
            para("Bullet one", base.copy(list = com.paper.core.engine.word.ListType.BULLET)),
            para("Bullet two", base.copy(list = com.paper.core.engine.word.ListType.BULLET)),
            para("Step one", base.copy(list = com.paper.core.engine.word.ListType.NUMBER)),
        )
        val out = tmp.newFile("lists.docx")
        out.outputStream().use { DocxCodec.write(model.copy(blocks = blocks), src, it) }
        val b = FileInputStream(out).use { XWPFDocument(it) }
        assertEquals(listOf("Project Plan", "Body", "Bullet one", "Bullet two", "Step one"), b.paragraphs.map { it.text })
        val bullets = b.paragraphs.filter { it.text.startsWith("Bullet") }
        assertNotNull(bullets[0].numID)
        assertEquals(bullets[0].numID, bullets[1].numID)
        assertEquals("bullet", bullets[0].numFmt)
        val step = b.paragraphs.first { it.text == "Step one" }
        assertNotNull(step.numID)
        assertEquals("decimal", step.numFmt)
        assertTrue(b.paragraphs[0].style?.isNotEmpty() == true)
        // Reading back gives the same list kinds.
        val again = DocxCodec.read(out).blocks.filterIsInstance<Block.Paragraph>()
        assertEquals(com.paper.core.engine.word.ListType.BULLET, again.first { it.text == "Bullet one" }.style.list)
        assertEquals(com.paper.core.engine.word.ListType.NUMBER, again.first { it.text == "Step one" }.style.list)
        assertEquals(1, again.first { it.text == "Project Plan" }.style.heading)
    }

    // ---------------------------------------------------------------- Spreadsheet

    @Test fun xlsx_formulas_evaluate() {
        val d = SheetDoc.blank()
        val vals = listOf("10", "20", "30", "40")
        vals.forEachIndexed { i, v -> d.setInput(0, i, 0, v) }
        listOf("苹果", "香蕉", "苹果", "梨").forEachIndexed { i, v -> d.setInput(0, i, 1, v) }
        val formulas = mapOf(
            "=SUM(A1:A4)" to "100", "=AVERAGE(A1:A4)" to "25", "=COUNT(A1:A4)" to "4", "=MAX(A1:A4)" to "40", "=MIN(A1:A4)" to "10",
            "=IF(A1>5,\"大\",\"小\")" to "大", "=SUMIF(B1:B4,\"苹果\",A1:A4)" to "40", "=COUNTIF(B1:B4,\"苹果\")" to "2",
            "=VLOOKUP(\"梨\",B1:C4,1,FALSE)" to "梨",
        )
        var r = 6
        for ((f, expect) in formulas) {
            assertEquals(null, d.setInput(0, r, 0, f))
            assertEquals("formula $f", expect, d.display(0, r, 0))
            r++
        }
        // recalculation after input change
        d.setInput(0, 0, 0, "110")
        assertEquals("200", d.display(0, 6, 0))
    }

    @Test fun xlsx_roundtrip_keeps_formulas_merge_and_sheets() {
        val d = SheetDoc.blank()
        d.setInput(0, 0, 0, "1"); d.setInput(0, 1, 0, "2"); d.setInput(0, 2, 0, "=A1+A2")
        d.setInput(0, 0, 2, "合并标题")
        assertEquals(null, d.merge(0, CellRange(0, 2, 0, 4)))
        d.addSheet("数据2")
        val f = tmp.newFile("t.xlsx")
        f.outputStream().use { d.write(it, DocFormat.XLSX) }
        val e = SheetDoc.load(f, DocFormat.XLSX)
        assertEquals("=A1+A2", e.input(0, 2, 0))
        assertEquals("3", e.display(0, 2, 0))
        assertEquals(2, e.sheetCount)
        assertEquals("数据2", e.sheetName(1))
        assertTrue(e.merged(0).any { it.r1 == 0 && it.c1 == 2 && it.c2 == 4 })
        // XLS (BIFF8) source → edit → XLS keeps formulas
        val x = tmp.newFile("t.xls")
        org.apache.poi.hssf.usermodel.HSSFWorkbook().use { wb -> wb.createSheet("S").createRow(0).createCell(0).setCellValue(5.0); x.outputStream().use { wb.write(it) } }
        val h = SheetDoc.load(x, DocFormat.XLS)
        h.setInput(0, 1, 0, "=A1*2")
        val x2 = tmp.newFile("t2.xls")
        x2.outputStream().use { h.write(it, DocFormat.XLS) }
        val g = SheetDoc.load(x2, DocFormat.XLS)
        assertEquals("=A1*2", g.input(0, 1, 0))
        assertEquals("10", g.display(0, 1, 0))
    }

    @Test fun csv_chinese_roundtrip() {
        val f = tmp.newFile("c.csv")
        f.writeText("姓名,城市\n张三,\"北京,朝阳\"\n李四,上海\n", Charsets.UTF_8)
        val d = SheetDoc.load(f, DocFormat.CSV)
        assertEquals("北京,朝阳", d.display(0, 1, 1))
        d.setInput(0, 2, 1, "广州")
        val o = tmp.newFile("o.csv")
        o.outputStream().use { CsvCodec.write(d, 0, it) }
        val text = o.readText(Charsets.UTF_8).removePrefix("﻿")
        assertTrue(text.contains("\"北京,朝阳\""))
        assertTrue(text.contains("李四,广州"))
    }

    @Test fun csv_keeps_encoding_line_endings_and_delimiter() {
        val gbk = java.nio.charset.Charset.forName("GBK")
        val src = "姓名;城市;分数\r\n张三;北京;90\r\n李四;上海;85\r\n"
        val f = tmp.newFile("gbk.csv"); f.writeBytes(src.toByteArray(gbk))
        val d = SheetDoc.load(f, DocFormat.CSV)
        assertEquals("北京", d.display(0, 1, 1))
        val same = tmp.newFile("same.csv"); same.outputStream().use { CsvCodec.write(d, 0, it) }
        assertTrue("unchanged CSV is byte-identical", same.readBytes().contentEquals(f.readBytes()))
        d.setInput(0, 2, 1, "广州")
        val o = tmp.newFile("gbk-out.csv"); o.outputStream().use { CsvCodec.write(d, 0, it) }
        assertEquals("姓名;城市;分数\r\n张三;北京;90\r\n李四;广州;85\r\n", String(o.readBytes(), gbk))
    }

    @Test fun txt_keeps_gbk_and_crlf() {
        val gbk = java.nio.charset.Charset.forName("GBK")
        val f = tmp.newFile("gbk.txt"); f.writeBytes("第一行\r\n第二行\r\n".toByteArray(gbk))
        val model = com.paper.core.engine.word.TxtCodec.read(f)
        val o = tmp.newFile("gbk-out.txt"); o.outputStream().use { com.paper.core.engine.word.TxtCodec.write(model, it) }
        assertTrue(o.readBytes().contentEquals(f.readBytes()))
        // A character GBK cannot hold falls back to UTF-8 (with BOM) instead of being lost.
        val emoji = model.copy(blocks = listOf(Block.Paragraph(listOf(TextRun("笑脸 😀")))))
        val o2 = tmp.newFile("emoji.txt"); o2.outputStream().use { com.paper.core.engine.word.TxtCodec.write(emoji, it) }
        assertEquals("笑脸 😀", String(o2.readBytes(), Charsets.UTF_8).removePrefix("﻿"))
    }

    @Test fun xlsx_sort_and_replace() {
        val d = SheetDoc.blank()
        listOf("名称" to "数量", "b" to "3", "a" to "1", "c" to "2").forEachIndexed { i, (a, b) -> d.setInput(0, i, 0, a); d.setInput(0, i, 1, b) }
        d.sort(0, CellRange(0, 0, 3, 1), 1, true, true)
        assertEquals(listOf("名称", "a", "c", "b"), (0..3).map { d.display(0, it, 0) })
        assertEquals(1, d.replaceAll("名称", "商品", false, 0))
        assertEquals("商品", d.display(0, 0, 0))
    }

    // ---------------------------------------------------------------- Slides

    @Test fun docx_header_and_footer_are_announced_and_kept() {
        val src = org.apache.poi.xwpf.usermodel.XWPFDocument()
        src.createParagraph().createRun().setText("正文")
        val pol = src.createHeaderFooterPolicy()
        pol.createHeader(org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy.DEFAULT)
            .createParagraph().createRun().setText("公司机密")
        val bytes = java.io.ByteArrayOutputStream().also { src.write(it) }.toByteArray()
        val f = File.createTempFile("hdr", ".docx").apply { writeBytes(bytes); deleteOnExit() }
        val model = com.paper.core.engine.word.DocxCodec.read(f)
        assertTrue("note: ${model.notes}", model.notes.any { "页眉" in it })
        val out = File.createTempFile("hdr-out", ".docx").apply { deleteOnExit() }
        out.outputStream().use { com.paper.core.engine.word.DocxCodec.write(model, f, it) }
        val back = org.apache.poi.xwpf.usermodel.XWPFDocument(out.inputStream())
        assertTrue(back.headerList.any { "公司机密" in it.text })
    }

    @Test fun pptx_structure_edits_roundtrip() {
        val d = PptxDoc.blank()
        val first = d.slideCount
        val s = d.addSlide(first - 1)
        // New slides start with empty placeholders (the layout prompts are hints, not content).
        val promptText = d.slide(s).shapes.mapNotNull { (it as? org.apache.poi.xslf.usermodel.XSLFTextShape)?.takeIf { t -> t.placeholder != null }?.text }
        assertTrue("placeholders exist", promptText.isNotEmpty())
        assertTrue("no prompt text copied: $promptText", promptText.all { it.isBlank() })
        val id = d.addTextBox(s, "你好 Paper", Box(914400L, 914400L, 4572000L, 914400L))
        d.setText(s, id, listOf("第一行", "第二行"))
        val dup = d.duplicateSlide(s)
        d.moveSlide(dup, 0)
        val bytes = d.snapshot()
        val e = PptxDoc.fromBytes(bytes, DocFormat.PPTX)
        assertEquals(first + 2, e.slideCount)
        val allText = (0 until e.slideCount).joinToString("|") { i -> e.slide(i).shapes.joinToString(" ") { (it as? org.apache.poi.xslf.usermodel.XSLFTextShape)?.text ?: "" } }
        assertTrue(allText.contains("第一行"))
        assertEquals(null, e.deleteSlide(0))
        assertEquals(first + 1, e.slideCount)
    }

    // ---------------------------------------------------------------- Archives

    @Test fun zip_create_list_extract_chinese_names() {
        val srcDir = tmp.newFolder("src")
        File(srcDir, "中文文件.txt").writeText("内容一")
        File(srcDir, "子目录").mkdirs(); File(srcDir, "子目录/报告.txt").writeText("内容二")
        val zip = File(tmp.root, "测试.zip")
        ArchiveEngine.createZip(zip, listOf(srcDir))
        val info = ArchiveEngine.list(zip, DocFormat.ZIP)
        val names = info.entries.filter { !it.isDirectory }.map { it.path }.sorted()
        assertEquals(listOf("src/中文文件.txt", "src/子目录/报告.txt"), names)
        val dest = tmp.newFolder("out")
        val r = ArchiveEngine.extract(zip, info, emptySet(), dest, null)
        assertEquals(2, r.extracted)
        assertEquals("内容二", File(dest, "src/子目录/报告.txt").readText())
        // no silent overwrite: second extraction renames
        val r2 = ArchiveEngine.extract(zip, info, emptySet(), dest, null, Collision.RENAME)
        assertEquals(2, r2.extracted)
        assertEquals("内容一", File(dest, "src/中文文件.txt").readText())
        assertTrue(r2.files.none { it.name == "中文文件.txt" })
    }

    @Test fun zip_add_and_delete_entries() {
        val a = tmp.newFile("a.txt").apply { writeText("A") }
        val b = tmp.newFile("b.txt").apply { writeText("B") }
        val zip = File(tmp.root, "m.zip")
        ArchiveEngine.createZip(zip, listOf(a))
        ArchiveEngine.zipAdd(zip, listOf(b), "folder")
        assertTrue(ArchiveEngine.list(zip, DocFormat.ZIP).entries.any { it.path == "folder/b.txt" })
        ArchiveEngine.zipDelete(zip, listOf("a.txt"))
        val left = ArchiveEngine.list(zip, DocFormat.ZIP).entries.filter { !it.isDirectory }.map { it.path }
        assertEquals(listOf("folder/b.txt"), left)
    }

    @Test fun zip_path_traversal_is_blocked() {
        val zip = File(tmp.root, "evil.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("../../evil.txt")); z.write("x".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("ok.txt")); z.write("ok".toByteArray()); z.closeEntry()
        }
        val dest = tmp.newFolder("safe")
        val info = ArchiveEngine.list(zip, DocFormat.ZIP)
        val r = ArchiveEngine.extract(zip, info, emptySet(), dest, null)
        assertEquals(1, r.extracted)
        assertTrue(r.skipped.any { it.contains("越界") })
        assertFalse(File(tmp.root, "evil.txt").exists())
        assertFalse(File(tmp.root.parentFile, "evil.txt").exists())
    }

    @Test fun zip_password_required_and_checked() {
        val a = tmp.newFile("secret.txt").apply { writeText("机密") }
        val zip = File(tmp.root, "pw.zip")
        ArchiveEngine.createZip(zip, listOf(a), password = "paper123")
        val info = ArchiveEngine.list(zip, DocFormat.ZIP)
        assertTrue(info.encrypted)
        try { ArchiveEngine.extract(zip, info, emptySet(), tmp.newFolder("x1"), null); fail("should need a password") } catch (_: ArchivePasswordException) {}
        try { ArchiveEngine.extract(zip, info, emptySet(), tmp.newFolder("x2"), "wrong"); fail("wrong password must fail") } catch (_: ArchivePasswordException) {}
        val dest = tmp.newFolder("x3")
        ArchiveEngine.extract(zip, info, emptySet(), dest, "paper123")
        assertEquals("机密", File(dest, "secret.txt").readText())
        assertFalse("no partial files", tmp.root.walkTopDown().any { it.name.endsWith(".paper-part") })
    }

    @Test fun tar_gz_list_and_extract() {
        val f = File(tmp.root, "t.tar.gz")
        org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(
            org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream(f.outputStream()),
        ).use { t ->
            t.setLongFileMode(org.apache.commons.compress.archivers.tar.TarArchiveOutputStream.LONGFILE_POSIX)
            val data = "tar 内容".toByteArray()
            t.putArchiveEntry(org.apache.commons.compress.archivers.tar.TarArchiveEntry("目录/文件.txt").apply { size = data.size.toLong() })
            t.write(data); t.closeArchiveEntry()
        }
        val info = ArchiveEngine.list(f, DocFormat.TAR_GZ)
        assertTrue(info.entries.any { it.path == "目录/文件.txt" })
        val dest = tmp.newFolder("tg")
        ArchiveEngine.extract(f, info, emptySet(), dest, null)
        assertEquals("tar 内容", File(dest, "目录/文件.txt").readText())
    }

    // ---------------------------------------------------------------- Detection

    @Test fun detection_ignores_wrong_name_and_mime() {
        val docx = sampleDocx()
        val renamed = File(tmp.root, "download.bin"); docx.copyTo(renamed)
        assertEquals(DocFormat.DOCX, FormatDetector.detect(renamed, "download.bin", "application/octet-stream").format)
        val pdf = tmp.newFile("x.dat").apply { writeBytes("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1)) }
        assertEquals(DocFormat.PDF, FormatDetector.detect(pdf, "x.dat", null).format)
        val zip = File(tmp.root, "q.zip"); ArchiveEngine.createZip(zip, listOf(tmp.newFile("z.txt")))
        assertEquals(DocFormat.ZIP, FormatDetector.detect(zip, "文件", "application/x-zip-compressed").format)
        val x = tmp.newFile("s.xlsx"); x.outputStream().use { SheetDoc.blank().write(it, DocFormat.XLSX) }
        assertEquals(DocFormat.XLSX, FormatDetector.detect(x, "s", "application/zip").format)
        val p = tmp.newFile("s.pptx"); p.outputStream().use { PptxDoc.blank().write(it) }
        assertEquals(DocFormat.PPTX, FormatDetector.detect(p, null, null).format)
        assertNotNull(FormatDetector.detect(tmp.newFile("empty.docx"), "empty.docx", null))
    }
}

