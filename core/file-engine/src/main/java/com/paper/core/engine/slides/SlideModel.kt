package com.paper.core.engine.slides

import com.paper.core.common.tr

/** EMU = English Metric Unit: 914400 per inch, 12700 per point. */
const val EMU_PER_PT = 12700f

data class SRun(
    val text: String,
    val sizePt: Float? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strike: Boolean? = null,
    val color: Int? = null,
    val font: String? = null,
)

enum class SAlign { LEFT, CENTER, RIGHT, JUSTIFY }
enum class VAnchor { TOP, MIDDLE, BOTTOM }

data class SParagraph(
    val runs: List<SRun>,
    val align: SAlign? = null,
    val level: Int = 0,
    val bullet: String? = null,     // resolved bullet char, or "1." for auto numbering
    val lineSpacing: Float? = null, // percent/100
) {
    val text get() = runs.joinToString("") { it.text }
}

/** Effective (resolved) text defaults for a shape — from lstStyle, layout, master, theme. */
data class TextDefaults(
    val sizePt: Float = 18f,
    val bold: Boolean = false,
    val color: Int = 0xFF000000.toInt(),
    val font: String? = null,
    val align: SAlign = SAlign.LEFT,
    val bullet: String? = null,
)

data class Box(val x: Long, val y: Long, val w: Long, val h: Long) {
    fun moved(dx: Long, dy: Long) = copy(x = x + dx, y = y + dy)
}

sealed class SlideElement {
    abstract val id: Int
    abstract val box: Box
    abstract val rotation: Float
    abstract val name: String

    data class Shape(
        override val id: Int,
        override val name: String,
        override val box: Box,
        override val rotation: Float,
        val geometry: String,           // prstGeom name ("rect", "ellipse" …)
        val fill: Int?,                 // null = no fill
        val line: Int?,
        val lineWidthPt: Float,
        val paragraphs: List<SParagraph>,
        val defaults: List<TextDefaults>, // per outline level 0..8
        val anchor: VAnchor,
        val insets: FloatArray,         // l, t, r, b in EMU
        val fontScale: Float,
        val placeholder: String?,       // "title", "body", "ctrTitle", "subTitle" … or null
        val flipH: Boolean = false,
        val flipV: Boolean = false,
        val vertical: Boolean = false,
    ) : SlideElement() {
        val hasText get() = paragraphs.any { it.text.isNotBlank() }
        val isTextBox get() = placeholder != null || paragraphs.isNotEmpty()
    }

    data class Picture(
        override val id: Int,
        override val name: String,
        override val box: Box,
        override val rotation: Float,
        val embedId: String,
        val crop: FloatArray?,          // l, t, r, b fractions
    ) : SlideElement()

    data class Table(
        override val id: Int,
        override val name: String,
        override val box: Box,
        override val rotation: Float,
        val rows: List<List<String>>,
        val colWidths: List<Long>,
        val rowHeights: List<Long>,
    ) : SlideElement()

    data class Line(
        override val id: Int,
        override val name: String,
        override val box: Box,
        override val rotation: Float,
        val color: Int,
        val widthPt: Float,
        val flipH: Boolean,
        val flipV: Boolean,
    ) : SlideElement()

    data class Group(
        override val id: Int,
        override val name: String,
        override val box: Box,
        override val rotation: Float,
        val childOffset: Box,
        val children: List<SlideElement>,
    ) : SlideElement()

    /** Charts, SmartArt, media, OLE: preserved in the file, drawn as a labelled frame. */
    data class Unsupported(
        override val id: Int,
        override val name: String,
        override val box: Box,
        override val rotation: Float,
        val label: String,
    ) : SlideElement()
}

data class Background(val color: Int?, val imageEmbedId: String?, val fromSlide: Boolean)

data class SlideData(
    val index: Int,
    val background: Background,
    val elements: List<SlideElement>,
    val layoutName: String,
    val hidden: Boolean,
)

/** A presentation-wide colour theme Paper can apply (background + text colours + font). */
data class SlideTheme(val name: String, val background: Int, val title: Int, val body: Int, val accent: Int, val font: String?)

val BuiltInThemes = listOf(
    SlideTheme(tr("纯白"), 0xFFFFFFFF.toInt(), 0xFF1D1D1F.toInt(), 0xFF424245.toInt(), 0xFF0071E3.toInt(), null),
    SlideTheme(tr("浅灰"), 0xFFF5F5F7.toInt(), 0xFF1D1D1F.toInt(), 0xFF515154.toInt(), 0xFF0071E3.toInt(), null),
    SlideTheme(tr("夜幕"), 0xFF1C1C1E.toInt(), 0xFFF5F5F7.toInt(), 0xFFD1D1D6.toInt(), 0xFF0A84FF.toInt(), null),
    SlideTheme(tr("深海"), 0xFF0B2545.toInt(), 0xFFFFFFFF.toInt(), 0xFFD6E4F0.toInt(), 0xFF64D2FF.toInt(), null),
    SlideTheme(tr("森林"), 0xFF1F3A2E.toInt(), 0xFFF2F5EE.toInt(), 0xFFCFE0D3.toInt(), 0xFF7BD389.toInt(), null),
    SlideTheme(tr("纸本"), 0xFFF7F4EE.toInt(), 0xFF2B2B2B.toInt(), 0xFF4A4A4A.toInt(), 0xFFB5523B.toInt(), "serif"),
)
