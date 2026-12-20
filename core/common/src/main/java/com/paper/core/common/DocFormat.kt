package com.paper.core.common

import com.paper.core.common.tr

/** Broad category used for icons, grouping and the file-manager sidebar. */
enum class FileKind { FOLDER, WORD, SPREADSHEET, PRESENTATION, PDF, ARCHIVE, IMAGE, AUDIO, VIDEO, TEXT, OTHER }

/**
 * Concrete file format Paper knows about. Detection never trusts a single signal:
 * see [com.paper.core.engine.detect.FormatDetector] which combines name, MIME and magic bytes.
 */
enum class DocFormat(val kind: FileKind, val extensions: List<String>, val mime: String, val label: String) {
    DOCX(FileKind.WORD, listOf("docx", "docm", "dotx"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Word"),
    DOC(FileKind.WORD, listOf("doc", "dot"), "application/msword", "Word 97-2003"),
    ODT(FileKind.WORD, listOf("odt"), "application/vnd.oasis.opendocument.text", tr("OpenDocument 文本")),
    RTF(FileKind.WORD, listOf("rtf"), "application/rtf", "RTF"),
    TXT(FileKind.TEXT, listOf("txt", "text", "log", "md", "ini", "json", "xml", "java", "kt", "py", "js", "html", "htm", "css", "yaml", "yml"), "text/plain", tr("文本")),
    XLSX(FileKind.SPREADSHEET, listOf("xlsx", "xlsm", "xltx"), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Excel"),
    XLS(FileKind.SPREADSHEET, listOf("xls", "xlt"), "application/vnd.ms-excel", "Excel 97-2003"),
    CSV(FileKind.SPREADSHEET, listOf("csv", "tsv"), "text/csv", "CSV"),
    ODS(FileKind.SPREADSHEET, listOf("ods"), "application/vnd.oasis.opendocument.spreadsheet", tr("OpenDocument 表格")),
    PPTX(FileKind.PRESENTATION, listOf("pptx", "pptm", "potx", "ppsx"), "application/vnd.openxmlformats-officedocument.presentationml.presentation", "PowerPoint"),
    PPT(FileKind.PRESENTATION, listOf("ppt", "pps", "pot"), "application/vnd.ms-powerpoint", "PowerPoint 97-2003"),
    PDF(FileKind.PDF, listOf("pdf"), "application/pdf", "PDF"),
    ZIP(FileKind.ARCHIVE, listOf("zip", "jar", "apk"), "application/zip", "ZIP"),
    RAR(FileKind.ARCHIVE, listOf("rar"), "application/vnd.rar", "RAR"),
    SEVEN_Z(FileKind.ARCHIVE, listOf("7z"), "application/x-7z-compressed", "7Z"),
    TAR(FileKind.ARCHIVE, listOf("tar"), "application/x-tar", "TAR"),
    TAR_GZ(FileKind.ARCHIVE, listOf("tgz", "tar.gz"), "application/gzip", "TAR.GZ"),
    TAR_BZ2(FileKind.ARCHIVE, listOf("tbz2", "tar.bz2"), "application/x-bzip2", "TAR.BZ2"),
    TAR_XZ(FileKind.ARCHIVE, listOf("txz", "tar.xz"), "application/x-xz", "TAR.XZ"),
    GZ(FileKind.ARCHIVE, listOf("gz"), "application/gzip", "GZ"),
    BZ2(FileKind.ARCHIVE, listOf("bz2"), "application/x-bzip2", "BZ2"),
    XZ(FileKind.ARCHIVE, listOf("xz"), "application/x-xz", "XZ"),
    JPEG(FileKind.IMAGE, listOf("jpg", "jpeg"), "image/jpeg", "JPEG"),
    PNG(FileKind.IMAGE, listOf("png"), "image/png", "PNG"),
    GIF(FileKind.IMAGE, listOf("gif"), "image/gif", "GIF"),
    WEBP(FileKind.IMAGE, listOf("webp"), "image/webp", "WebP"),
    BMP(FileKind.IMAGE, listOf("bmp"), "image/bmp", "BMP"),
    HEIC(FileKind.IMAGE, listOf("heic", "heif"), "image/heic", "HEIC"),
    AUDIO(FileKind.AUDIO, listOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr", "wma"), "audio/*", tr("音频")),
    VIDEO(FileKind.VIDEO, listOf("mp4", "mkv", "mov", "3gp", "webm", "avi", "m4v", "flv", "wmv"), "video/*", tr("视频")),
    UNKNOWN(FileKind.OTHER, emptyList(), "application/octet-stream", tr("文件"));

    val isArchive get() = kind == FileKind.ARCHIVE
    val canCreateArchive get() = this == ZIP

    companion object {
        /** Match by file name. Handles double extensions such as `.tar.gz`. */
        fun fromName(name: String?): DocFormat {
            if (name.isNullOrBlank()) return UNKNOWN
            val lower = name.lowercase()
            listOf(TAR_GZ, TAR_BZ2, TAR_XZ).forEach { f ->
                if (f.extensions.any { lower.endsWith(".$it") }) return f
            }
            val ext = lower.substringAfterLast('.', "")
            if (ext.isEmpty()) return UNKNOWN
            return entries.firstOrNull { ext in it.extensions } ?: UNKNOWN
        }

        fun fromMime(mime: String?): DocFormat {
            if (mime.isNullOrBlank()) return UNKNOWN
            val m = mime.lowercase().substringBefore(';').trim()
            return when (m) {
                "application/x-rar-compressed", "application/x-rar", "application/vnd.rar" -> RAR
                "application/x-zip-compressed", "application/zip" -> ZIP
                "text/comma-separated-values", "text/csv", "text/tab-separated-values" -> CSV
                "text/rtf", "application/rtf", "application/x-rtf" -> RTF
                "application/x-gzip", "application/gzip" -> GZ
                "image/jpg" -> JPEG
                else -> entries.firstOrNull { it.mime == m }
                    ?: when {
                        m.startsWith("image/") -> imageFallback(m)
                        m.startsWith("audio/") -> AUDIO
                        m.startsWith("video/") -> VIDEO
                        m.startsWith("text/") -> TXT
                        else -> UNKNOWN
                    }
            }
        }

        private fun imageFallback(m: String): DocFormat = when (m) {
            "image/png" -> PNG
            "image/gif" -> GIF
            "image/webp" -> WEBP
            "image/bmp", "image/x-ms-bmp" -> BMP
            "image/heif", "image/heic" -> HEIC
            else -> JPEG
        }
    }
}

fun FileKind.displayName(): String = when (this) {
    FileKind.FOLDER -> tr("文件夹")
    FileKind.WORD -> tr("文档")
    FileKind.SPREADSHEET -> tr("表格")
    FileKind.PRESENTATION -> tr("演示文稿")
    FileKind.PDF -> "PDF"
    FileKind.ARCHIVE -> tr("压缩包")
    FileKind.IMAGE -> tr("图片")
    FileKind.AUDIO -> tr("音频")
    FileKind.VIDEO -> tr("视频")
    FileKind.TEXT -> tr("文本")
    FileKind.OTHER -> tr("其他")
}
