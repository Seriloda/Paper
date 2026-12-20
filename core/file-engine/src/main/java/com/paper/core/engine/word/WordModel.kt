package com.paper.core.engine.word

/**
 * Paper's editable word-processing model. It is a *view* over the original file, not a
 * replacement: every block remembers which raw body element it came from ([sourceIndex]) and a
 * fingerprint of how it looked when loaded ([sourceSig]). On save, untouched blocks are copied
 * back byte-for-byte from the original XML; only changed blocks are regenerated.
 */

/** Character formatting. Null = not set on this run (inherits paragraph/document style). */
data class RunStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val font: String? = null,
    val sizePt: Float? = null,
    val color: Int? = null,        // ARGB
    val highlight: Int? = null,    // ARGB
    val link: String? = null,
)

data class TextRun(val text: String, val style: RunStyle = RunStyle())

enum class Align { LEFT, CENTER, RIGHT, JUSTIFY }
enum class ListType { NONE, BULLET, NUMBER }

data class ParaStyle(
    val align: Align = Align.LEFT,
    val list: ListType = ListType.NONE,
    val listLevel: Int = 0,
    val lineSpacing: Float = 1.0f,     // multiple of single line
    val spaceBeforePt: Float = 0f,
    val spaceAfterPt: Float = 0f,
    val indentLeftPt: Float = 0f,
    val firstLineIndentPt: Float = 0f,
    val heading: Int = 0,              // 0 = body, 1..3 = heading level (outline level)
    /** Effective (inherited) character defaults of this paragraph — used to render and to diff on save. */
    val baseSizePt: Float = 11f,
    val baseBold: Boolean = false,
    val baseColor: Int? = null,
    val baseFont: String? = null,
)

sealed class Block {
    abstract val sourceIndex: Int?
    abstract val sourceSig: Int?

    data class Paragraph(
        val runs: List<TextRun>,
        val style: ParaStyle = ParaStyle(),
        override val sourceIndex: Int? = null,
        override val sourceSig: Int? = null,
    ) : Block() {
        val text: String get() = runs.joinToString("") { it.text }
        fun signature(): Int = (runs.hashCode() * 31) + style.copy(baseSizePt = 0f, baseBold = false, baseColor = null, baseFont = null).hashCode()
    }

    data class Table(
        val rows: List<List<String>>,
        val editable: Boolean = true,
        val headerRow: Boolean = false,
        override val sourceIndex: Int? = null,
        override val sourceSig: Int? = null,
        /** How the table looks in the file: column widths, merges, shading; null for tables Paper made. */
        val layout: TableLayout? = null,
    ) : Block() {
        val cols: Int get() = rows.maxOfOrNull { it.size } ?: 0
        fun signature(): Int = rows.hashCode()
        /** Merged cells: rows hold different numbers of cells, so rows and columns are not added or removed. */
        val merged: Boolean get() = layout?.merged == true
    }

    /**
     * A table as laid out in the file. [colWidthsPt] is the grid (w:tblGrid); each row lists its
     * cells (w:tc) in order, as [Block.Table.rows] does, with how many grid columns each spans and
     * whether it continues a vertical merge from the row above.
     */
    data class TableLayout(
        val colWidthsPt: List<Float>,
        val cells: List<List<CellLook>>,
        val borders: Boolean,
        val indentPt: Float = 0f,
    ) {
        val merged: Boolean get() = cells.any { r -> r.any { it.span > 1 || it.vMerge != VMerge.NONE } }
    }

    enum class VMerge { NONE, RESTART, CONTINUE }

    data class CellLook(
        val span: Int = 1,
        val vMerge: VMerge = VMerge.NONE,
        /** Shading fill, ARGB. */
        val fill: Int? = null,
        val bold: Boolean = false,
        /** 0 start, 1 centre, 2 end. */
        val align: Int = 0,
        /** 0 top, 1 centre, 2 bottom. */
        val vAlign: Int = 0,
        val color: Int? = null,
        val sizePt: Float? = null,
    )

    data class Image(
        val bytes: ByteArray,
        val mime: String,
        val widthPt: Float,
        val heightPt: Float,
        val align: Align = Align.CENTER,
        override val sourceIndex: Int? = null,
        override val sourceSig: Int? = null,
    ) : Block() {
        fun signature(): Int = (widthPt.hashCode() * 31 + heightPt.hashCode()) * 31 + align.hashCode()
        override fun equals(other: Any?) = other is Image && other.sourceIndex == sourceIndex && other.widthPt == widthPt && other.heightPt == heightPt && other.bytes.contentEquals(bytes) && other.align == align
        override fun hashCode() = signature()
    }

    /** Page break paragraph (w:br type=page). */
    data class PageBreak(override val sourceIndex: Int? = null, override val sourceSig: Int? = null) : Block()

    /**
     * Content Paper cannot safely edit (fields, text boxes, equations, SmartArt, content controls,
     * tracked changes …). Shown as a faithful preview, preserved verbatim, deletable as a whole.
     */
    data class Locked(
        val preview: String,
        val kind: String,
        val images: List<ByteArray> = emptyList(),
        override val sourceIndex: Int? = null,
        override val sourceSig: Int? = null,
    ) : Block()
}

/** Page size and margins in points (1/72 inch). */
data class PageSetup(
    val widthPt: Float = 595.3f,      // A4
    val heightPt: Float = 841.9f,
    val marginTopPt: Float = 72f,
    val marginBottomPt: Float = 72f,
    val marginLeftPt: Float = 90f,
    val marginRightPt: Float = 90f,
) {
    val landscape: Boolean get() = widthPt > heightPt
    fun rotated() = copy(widthPt = heightPt, heightPt = widthPt)

    companion object {
        val A4 = PageSetup()
        val LETTER = PageSetup(widthPt = 612f, heightPt = 792f, marginLeftPt = 72f, marginRightPt = 72f)
        val A5 = PageSetup(widthPt = 419.5f, heightPt = 595.3f, marginTopPt = 54f, marginBottomPt = 54f, marginLeftPt = 54f, marginRightPt = 54f)
    }
}

data class WordDocument(
    val blocks: List<Block>,
    val page: PageSetup = PageSetup(),
    val defaultSizePt: Float = 11f,
    val defaultFont: String? = null,
    /** Notes shown to the user about what was preserved/converted on load. */
    val notes: List<String> = emptyList(),
    /** Plain-text files: encoding, BOM and line endings of the source, reused when saving. */
    val textDialect: TextDialect? = null,
) {
    val plainText: String get() = blocks.joinToString("\n") {
        when (it) {
            is Block.Paragraph -> it.text
            is Block.Table -> it.rows.joinToString("\n") { r -> r.joinToString("\t") }
            is Block.Locked -> it.preview
            else -> ""
        }
    }

    companion object {
        fun blank() = WordDocument(listOf(Block.Paragraph(listOf(TextRun("")), ParaStyle())))
    }
}

/** Common font choices offered in the editor (system fonts on Android + Office names for files). */
val CommonFonts = listOf("宋体", "黑体", "微软雅黑", "楷体", "仿宋", "等线", "Calibri", "Arial", "Times New Roman", "Georgia", "Courier New")
val CommonSizes = listOf(8f, 9f, 10f, 10.5f, 11f, 12f, 14f, 16f, 18f, 20f, 22f, 24f, 28f, 36f, 48f, 72f)
