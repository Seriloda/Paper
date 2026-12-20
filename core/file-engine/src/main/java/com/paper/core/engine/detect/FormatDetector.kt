package com.paper.core.engine.detect

import com.paper.core.common.DocFormat
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/**
 * Reliable format detection: the content (magic bytes / container structure) wins over the file
 * name, and the name wins over the MIME type. Apps such as WeChat frequently send
 * `application/octet-stream` or a wrong MIME, and sometimes strip extensions.
 */
object FormatDetector {

    data class Result(val format: DocFormat, val encrypted: Boolean = false, val reason: String = "")

    fun detect(file: File, nameHint: String? = null, mimeHint: String? = null): Result {
        val byName = DocFormat.fromName(nameHint ?: file.name)
        val byMime = DocFormat.fromMime(mimeHint)
        val head = readHead(file, 600)
        val sniffed = sniff(file, head, byName)
        val format = when {
            sniffed != null -> sniffed
            byName != DocFormat.UNKNOWN -> byName
            byMime != DocFormat.UNKNOWN -> byMime
            looksLikeText(head) -> DocFormat.TXT
            else -> DocFormat.UNKNOWN
        }
        val encrypted = format in setOf(DocFormat.DOCX, DocFormat.XLSX, DocFormat.PPTX) && isOle2(head)
        return Result(format, encrypted, if (sniffed != null) "content" else if (byName != DocFormat.UNKNOWN) "name" else "mime")
    }

    private fun readHead(file: File, n: Int): ByteArray = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val len = minOf(n.toLong(), raf.length()).toInt()
            ByteArray(len).also { raf.readFully(it) }
        }
    }.getOrDefault(ByteArray(0))

    private fun startsWith(b: ByteArray, vararg sig: Int, offset: Int = 0): Boolean {
        if (b.size < offset + sig.size) return false
        return sig.indices.all { (b[offset + it].toInt() and 0xFF) == sig[it] }
    }

    fun isOle2(b: ByteArray) = startsWith(b, 0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)

    private fun sniff(file: File, b: ByteArray, byName: DocFormat): DocFormat? {
        if (b.isEmpty()) return null
        return when {
            startsWith(b, 0x25, 0x50, 0x44, 0x46) -> DocFormat.PDF                     // %PDF
            indexOf(b, "%PDF".toByteArray(), 1024) >= 0 && byName == DocFormat.PDF -> DocFormat.PDF
            startsWith(b, 0x50, 0x4B, 0x03, 0x04) || startsWith(b, 0x50, 0x4B, 0x05, 0x06) -> zipFlavor(file, byName)
            startsWith(b, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) -> DocFormat.RAR          // Rar!\x1A\x07 (v4: 00, v5: 01 00)
            startsWith(b, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> DocFormat.SEVEN_Z
            startsWith(b, 0x1F, 0x8B) -> if (byName == DocFormat.TAR_GZ) DocFormat.TAR_GZ else if (byName == DocFormat.GZ || byName == DocFormat.UNKNOWN) gzipFlavor(file) else DocFormat.GZ
            startsWith(b, 0x42, 0x5A, 0x68) -> if (byName == DocFormat.TAR_BZ2) DocFormat.TAR_BZ2 else DocFormat.BZ2
            startsWith(b, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> if (byName == DocFormat.TAR_XZ) DocFormat.TAR_XZ else DocFormat.XZ
            b.size > 262 && String(b, 257, 5, Charsets.US_ASCII) == "ustar" -> DocFormat.TAR
            isOle2(b) -> ole2Flavor(file, byName)
            startsWith(b, 0x7B, 0x5C, 0x72, 0x74, 0x66) -> DocFormat.RTF                // {\rtf
            startsWith(b, 0x89, 0x50, 0x4E, 0x47) -> DocFormat.PNG
            startsWith(b, 0xFF, 0xD8, 0xFF) -> DocFormat.JPEG
            startsWith(b, 0x47, 0x49, 0x46, 0x38) -> DocFormat.GIF
            startsWith(b, 0x42, 0x4D) && byName == DocFormat.BMP -> DocFormat.BMP
            startsWith(b, 0x52, 0x49, 0x46, 0x46) && b.size > 12 && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> DocFormat.WEBP
            b.size > 12 && String(b, 4, 4, Charsets.US_ASCII) == "ftyp" -> {
                val brand = String(b, 8, 4, Charsets.US_ASCII)
                when {
                    brand.startsWith("heic") || brand.startsWith("mif1") || brand.startsWith("heix") -> DocFormat.HEIC
                    brand.startsWith("M4A") -> DocFormat.AUDIO
                    else -> DocFormat.VIDEO
                }
            }
            else -> null
        }
    }

    private fun indexOf(b: ByteArray, needle: ByteArray, limit: Int): Int {
        val max = minOf(b.size, limit) - needle.size
        for (i in 0..max) if (needle.indices.all { b[i + it] == needle[it] }) return i
        return -1
    }

    /** A ZIP may be DOCX/XLSX/PPTX/ODF or a plain archive — look inside. */
    private fun zipFlavor(file: File, byName: DocFormat): DocFormat = runCatching {
        ZipFile(file).use { z ->
            val names = HashSet<String>()
            val it = z.entries()
            var count = 0
            while (it.hasMoreElements() && count < 4000) { names.add(it.nextElement().name); count++ }
            when {
                "word/document.xml" in names || names.any { it.startsWith("word/") && it.endsWith("document.xml") } -> DocFormat.DOCX
                "xl/workbook.xml" in names || names.any { it.startsWith("xl/") && it.endsWith("workbook.xml") } -> DocFormat.XLSX
                "ppt/presentation.xml" in names -> DocFormat.PPTX
                "mimetype" in names -> {
                    val mt = z.getInputStream(z.getEntry("mimetype")).use { s -> s.readBytes().toString(Charsets.US_ASCII).trim() }
                    when {
                        mt.endsWith("opendocument.text") -> DocFormat.ODT
                        mt.endsWith("opendocument.spreadsheet") -> DocFormat.ODS
                        else -> DocFormat.ZIP
                    }
                }
                else -> DocFormat.ZIP
            }
        }
    }.getOrElse {
        // java.util.zip cannot open some valid archives (e.g. GBK names, encrypted). Trust the name.
        if (byName in setOf(DocFormat.DOCX, DocFormat.XLSX, DocFormat.PPTX, DocFormat.ODT, DocFormat.ODS)) byName else DocFormat.ZIP
    }

    private fun ole2Flavor(file: File, byName: DocFormat): DocFormat = runCatching {
        POIFSFileSystem(file, true).use { fs ->
            val root = fs.root
            when {
                root.hasEntry("EncryptedPackage") -> when (byName) {   // password-protected OOXML
                    DocFormat.DOCX, DocFormat.XLSX, DocFormat.PPTX -> byName
                    else -> byName.takeIf { it != DocFormat.UNKNOWN } ?: DocFormat.DOCX
                }
                root.hasEntry("WordDocument") -> DocFormat.DOC
                root.hasEntry("Workbook") || root.hasEntry("Book") -> DocFormat.XLS
                root.hasEntry("PowerPoint Document") -> DocFormat.PPT
                else -> byName
            }
        }
    }.getOrElse { if (byName != DocFormat.UNKNOWN) byName else DocFormat.DOC }

    private fun gzipFlavor(file: File): DocFormat = runCatching {
        java.util.zip.GZIPInputStream(file.inputStream().buffered()).use { gz ->
            val h = ByteArray(263)
            var read = 0
            while (read < h.size) { val n = gz.read(h, read, h.size - read); if (n < 0) break; read += n }
            if (read > 262 && String(h, 257, 5, Charsets.US_ASCII) == "ustar") DocFormat.TAR_GZ else DocFormat.GZ
        }
    }.getOrDefault(DocFormat.GZ)

    private fun looksLikeText(b: ByteArray): Boolean {
        if (b.isEmpty()) return true
        var bad = 0
        for (x in b) { val v = x.toInt() and 0xFF; if (v < 0x09 || (v in 0x0E..0x1F)) bad++ }
        return bad * 20 < b.size
    }
}
