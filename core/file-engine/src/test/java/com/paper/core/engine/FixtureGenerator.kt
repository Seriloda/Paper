package com.paper.core.engine

import com.paper.core.common.DocFormat
import com.paper.core.engine.archive.ArchiveEngine
import com.paper.core.engine.sheet.CellRange
import com.paper.core.engine.sheet.SheetDoc
import org.apache.poi.util.Units
import org.apache.poi.xslf.usermodel.XSLFTextShape
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assume
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes device-test fixtures into the folder named by the PAPER_FIXTURES environment variable.
 * Skipped in normal test runs.
 */
class FixtureGenerator {

    /** Minimal PNG encoder (android.jar has no java.awt): solid background with a lighter inset block. */
    private fun png(w: Int, h: Int, @Suppress("UNUSED_PARAMETER") label: String, bg: Int): ByteArray {
        val raw = ByteArrayOutputStream()
        for (y in 0 until h) {
            raw.write(0)
            for (x in 0 until w) {
                val inset = x in w / 8 until w * 7 / 8 && y in h / 3 until h * 2 / 3
                val c = if (inset) 0xFFFFFF else bg
                raw.write(c shr 16 and 0xFF); raw.write(c shr 8 and 0xFF); raw.write(c and 0xFF)
            }
        }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            val d = java.io.DataOutputStream(out)
            d.writeInt(data.size); val tb = type.toByteArray(Charsets.US_ASCII); d.write(tb); d.write(data)
            val crc = java.util.zip.CRC32(); crc.update(tb); crc.update(data); d.writeInt(crc.value.toInt())
        }
        val ihdr = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(2).put(0).put(0).put(0).array()
        chunk("IHDR", ihdr)
        val z = ByteArrayOutputStream(); java.util.zip.DeflaterOutputStream(z).use { it.write(raw.toByteArray()) }
        chunk("IDAT", z.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    @Test fun generate() {
        val dirName = System.getenv("PAPER_FIXTURES")
        Assume.assumeTrue(dirName != null)
        val dir = File(dirName!!).also { it.deleteRecursively(); it.mkdirs() }

        // ---- Word
        XWPFDocument().use { d ->
            d.createHeaderFooterPolicy().createHeader(org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy.DEFAULT).createParagraph().createRun().setText("Paper 测试页眉")
            d.createParagraph().apply { style = "Heading1"; createRun().apply { setText("季度工作报告"); isBold = true; fontSize = 22 } }
            d.createParagraph().apply {
                createRun().apply { setText("本报告用于测试 Paper 的 Word 编辑保真度。"); fontSize = 12 }
                createRun().apply { setText("加粗蓝色"); isBold = true; color = "1F4E79" }
                createRun().apply { setText("、"); }
                createRun().apply { setText("斜体下划线"); isItalic = true; underline = org.apache.poi.xwpf.usermodel.UnderlinePatterns.SINGLE }
                createRun().apply { setText("、"); }
                createRun().apply { setText("删除线"); isStrikeThrough = true }
                createRun().apply { setText("。") }
            }
            d.createParagraph().apply { alignment = ParagraphAlignment.CENTER; createRun().apply { setText("这是居中的段落"); fontFamily = "黑体"; fontSize = 14 } }
            d.createParagraph().apply { spacingAfter = 240; indentationFirstLine = 480; createRun().setText("这是一个首行缩进两个字符、段后 12 磅的正文段落。它包含足够多的文字，以便在手机屏幕上自动换行，检查行距与缩进的显示效果是否正确。") }
            d.createParagraph().createRun().setText("要修改的段落：请在 Paper 中编辑这一句。")
            val t = d.createTable(4, 3)
            listOf(listOf("项目", "负责人", "进度"), listOf("文档编辑", "张三", "90%"), listOf("表格计算", "李四", "75%"), listOf("PDF 批注", "王五", "60%")).forEachIndexed { r, row ->
                row.forEachIndexed { c, v -> t.getRow(r).getCell(c).text = v }
            }
            d.createParagraph().apply { alignment = ParagraphAlignment.CENTER; createRun().addPicture(ByteArrayInputStream(png(600, 300, "Paper", 0x0071E3)), XWPFDocument.PICTURE_TYPE_PNG, "chart.png", Units.toEMU(300.0), Units.toEMU(150.0)) }
            d.createParagraph().apply {
                createRun().setText("书签与超链接保留测试。")
                ctp.addNewBookmarkStart().apply { name = "Keep_Me"; id = java.math.BigInteger.ONE }
                ctp.addNewBookmarkEnd().apply { id = java.math.BigInteger.ONE }
            }
            d.createParagraph().createRun().apply { addBreak(org.apache.poi.xwpf.usermodel.BreakType.PAGE) }
            d.createParagraph().createRun().setText("第二页内容。")
            File(dir, "报告.docx").outputStream().use { d.write(it) }
        }
        File(dir, "笔记.txt").writeText("Paper 文本测试\n第二行：中文 English 123\n", Charsets.UTF_8)
        File(dir, "格式.rtf").writeText("{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Arial;}}\\f0\\fs24 Hello {\\b bold} {\\i italic} RTF\\par Second line\\par}", Charsets.US_ASCII)

        // ---- Spreadsheet
        val s = SheetDoc.blank()
        val rows = listOf(listOf("产品", "类别", "单价", "数量", "金额"), listOf("铅笔", "文具", "2", "120", ""), listOf("笔记本", "文具", "8.5", "60", ""), listOf("台灯", "电器", "89", "5", ""), listOf("耳机", "电器", "199", "3", ""), listOf("橡皮", "文具", "1", "200", ""))
        rows.forEachIndexed { r, row -> row.forEachIndexed { c, v -> if (v.isNotEmpty()) s.setInput(0, r, c, v) } }
        for (r in 1..5) s.setInput(0, r, 4, "=C${r + 1}*D${r + 1}")
        s.setInput(0, 7, 0, "合计"); s.setInput(0, 7, 4, "=SUM(E2:E6)")
        s.setInput(0, 8, 0, "平均单价"); s.setInput(0, 8, 2, "=AVERAGE(C2:C6)")
        s.setInput(0, 9, 0, "文具金额"); s.setInput(0, 9, 4, "=SUMIF(B2:B6,\"文具\",E2:E6)")
        s.setInput(0, 10, 0, "电器个数"); s.setInput(0, 10, 1, "=COUNTIF(B2:B6,\"电器\")")
        s.setInput(0, 11, 0, "台灯单价"); s.setInput(0, 11, 2, "=VLOOKUP(\"台灯\",A2:C6,3,FALSE)")
        s.setInput(0, 12, 0, "最高/最低"); s.setInput(0, 12, 2, "=MAX(C2:C6)"); s.setInput(0, 12, 3, "=MIN(C2:C6)")
        s.setInput(0, 13, 0, "评价"); s.setInput(0, 13, 4, "=IF(E8>1000,\"达标\",\"未达标\")")
        s.setInput(0, 15, 0, "季度销售汇总（合并单元格）"); s.merge(0, CellRange(15, 0, 15, 4))
        s.setFreeze(0, 1, 1)
        s.addSheet("日期与百分比")
        s.setInput(1, 0, 0, "2026-12-19"); s.setInput(1, 1, 0, "45%"); s.setInput(1, 2, 0, "1234567.891")
        File(dir, "销售.xlsx").outputStream().use { s.write(it, DocFormat.XLSX) }
        File(dir, "名单.csv").writeText("﻿姓名,城市,分数\n张三,\"北京,朝阳\",90\n李四,上海,85\n王五,广州,77\n", Charsets.UTF_8)
        org.apache.poi.hssf.usermodel.HSSFWorkbook().use { wb ->
            val sh = wb.createSheet("旧格式")
            sh.createRow(0).apply { createCell(0).setCellValue("数值"); createCell(1).setCellValue("两倍") }
            for (i in 1..5) sh.createRow(i).apply { createCell(0).setCellValue(i * 10.0); createCell(1).cellFormula = "A${i + 1}*2" }
            File(dir, "旧表格.xls").outputStream().use { wb.write(it) }
        }

        // ---- Slides
        com.paper.core.engine.slides.PptxDoc.blank().let { p ->
            val s0 = p.slide(0)
            (s0.placeholders[0] as XSLFTextShape).text = "Paper 演示测试"
            (s0.placeholders.getOrNull(1) as? XSLFTextShape)?.text = "纯本地 · 离线 · 保真"
            val s1 = p.addSlide(0)
            p.slide(s1).placeholders.getOrNull(0)?.let { (it as XSLFTextShape).text = "要点" }
            p.slide(s1).placeholders.getOrNull(1)?.let { (it as XSLFTextShape).text = "第一条要点\n第二条要点\n第三条要点" }
            val s2 = p.addSlide(s1, org.apache.poi.xslf.usermodel.SlideLayout.BLANK)
            p.addPicture(s2, png(800, 450, "Slide 3", 0x34C759), "image/png", 800, 450)
            p.addTextBox(s2, "图片幻灯片", com.paper.core.engine.slides.Box(457200L, 228600L, 6096000L, 609600L), 28f)
            p.addShape(s2, "ellipse", com.paper.core.engine.slides.Box(9144000L, 4572000L, 1828800L, 1828800L), 0xFF0071E3.toInt())
            File(dir, "演示.pptx").outputStream().use { o -> p.write(o) }
        }
        AnimatedDeck.build().first.let { p -> File(dir, "动画.pptx").outputStream().use { o -> p.write(o) } }
        // ---- PDF (hand-built: 3 pages, outline, form field)
        File(dir, "手册.pdf").writeBytes(buildPdf())

        // ---- Archives
        val src = File(dir.parentFile, "fixture-src").also { it.deleteRecursively(); it.mkdirs() }
        File(src, "压缩测试").mkdirs()
        File(src, "压缩测试/说明.txt").writeText("ZIP 中文文件名测试")
        File(src, "压缩测试/子目录").mkdirs(); File(src, "压缩测试/子目录/数据.csv").writeText("a,b\n1,2\n")
        File(src, "压缩测试/报告.docx").writeBytes(File(dir, "报告.docx").readBytes())
        ArchiveEngine.createZip(File(dir, "中文.zip"), listOf(File(src, "压缩测试")))
        ArchiveEngine.createZip(File(dir, "加密.zip"), listOf(File(src, "压缩测试/说明.txt")), password = "paper123")
        org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(
            org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream(File(dir, "归档.tar.gz").outputStream()),
        ).use { t ->
            t.setLongFileMode(org.apache.commons.compress.archivers.tar.TarArchiveOutputStream.LONGFILE_POSIX)
            val data = "TAR 内容".toByteArray()
            t.putArchiveEntry(org.apache.commons.compress.archivers.tar.TarArchiveEntry("资料/文件.txt").apply { size = data.size.toLong() })
            t.write(data); t.closeArchiveEntry()
        }
        ZipOutputStream(File(dir, "穿越.zip").outputStream()).use { z ->
            z.putNextEntry(ZipEntry("../../evil.txt")); z.write("x".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("正常.txt")); z.write("ok".toByteArray()); z.closeEntry()
        }
        // Zip bomb: 1 GB of zeros
        ZipOutputStream(File(dir, "炸弹.zip").outputStream()).use { z ->
            z.setLevel(9)
            z.putNextEntry(ZipEntry("zeros.bin"))
            val buf = ByteArray(1 shl 20)
            repeat(1024) { z.write(buf) }
            z.closeEntry()
        }

        // ---- Bad inputs
        File(dir, "损坏.docx").writeBytes(ByteArray(4096) { (it * 31 % 251).toByte() })
        File(dir, "空.pdf").writeBytes(ByteArray(0))
        File(dir, "伪装.bin").writeBytes(File(dir, "报告.docx").readBytes())
        File(dir, "图片.png").writeBytes(png(800, 600, "PNG", 0xFF9500))
    }

    private fun buildPdf(): ByteArray {
        val objs = ArrayList<String>()
        fun add(s: String): Int { objs += s; return objs.size }
        // 1 catalog, 2 pages, 3 font, 4 outlines, 5..7 pages, 8..10 contents, 11..13 outline items, 14 field, 15 acroform
        val pages = listOf(5, 6, 7)
        val lines = listOf(
            listOf("Paper PDF Test Manual", "Chapter 1: Reading", "Search keyword: offline"),
            listOf("Chapter 2: Annotations", "Highlight this sentence please.", "Underline this line."),
            listOf("Chapter 3: Forms", "Name:", "Search keyword: offline again"),
        )
        add("<< /Type /Catalog /Pages 2 0 R /Outlines 4 0 R /PageMode /UseOutlines /AcroForm 15 0 R >>")
        add("<< /Type /Pages /Kids [${pages.joinToString(" ") { "$it 0 R" }}] /Count 3 >>")
        add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        add("<< /Type /Outlines /First 11 0 R /Last 13 0 R /Count 3 >>")
        for (i in 0..2) {
            val annots = if (i == 2) "/Annots [14 0 R]" else ""
            add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> /Contents ${8 + i} 0 R $annots >>")
        }
        for (i in 0..2) {
            val sb = StringBuilder("BT /F1 28 Tf 60 760 Td (${lines[i][0]}) Tj ET\n")
            lines[i].drop(1).forEachIndexed { k, l -> sb.append("BT /F1 16 Tf 60 ${700 - k * 40} Td ($l) Tj ET\n") }
            repeat(12) { k -> sb.append("BT /F1 11 Tf 60 ${560 - k * 22} Td (Body text line ${k + 1} on page ${i + 1}. Paper renders this offline.) Tj ET\n") }
            add("<< /Length ${sb.length} >>\nstream\n$sb\nendstream")
        }
        val titles = listOf("Chapter 1: Reading", "Chapter 2: Annotations", "Chapter 3: Forms")
        for (i in 0..2) {
            val prev = if (i > 0) "/Prev ${11 + i - 1} 0 R" else ""
            val next = if (i < 2) "/Next ${11 + i + 1} 0 R" else ""
            add("<< /Title (${titles[i]}) /Parent 4 0 R $prev $next /Dest [${pages[i]} 0 R /XYZ 0 842 0] >>")
        }
        add("<< /Type /Annot /Subtype /Widget /FT /Tx /T (name) /V () /Rect [120 650 400 680] /P 7 0 R /F 4 /DA (/Helv 12 Tf 0 g) /MK << /BC [0 0 0] >> >>")
        add("<< /Fields [14 0 R] /DA (/Helv 12 Tf 0 g) /DR << /Font << /Helv 3 0 R >> >> /NeedAppearances true >>")
        val out = StringBuilder("%PDF-1.4\n%âãÏÓ\n")
        val offs = IntArray(objs.size)
        objs.forEachIndexed { i, o -> offs[i] = out.length; out.append("${i + 1} 0 obj\n$o\nendobj\n") }
        val xref = out.length
        out.append("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n")
        offs.forEach { out.append(String.format("%010d 00000 n \n", it)) }
        out.append("trailer\n<< /Size ${objs.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }
}
