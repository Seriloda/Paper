package com.paper.core.design.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Paper's single icon system: Lucide line glyphs (ISC License, © Lucide Contributors) on one
 * 24-grid with a 1.75 stroke, round caps/joins — exactly the apple-liquid-glass icons.md recipe.
 * Icons are monochrome and take their colour from `tint` (grey by default, accent when active).
 */
object PaperIcons {
    private val cache = HashMap<String, ImageVector>()

    private fun line(name: String, vararg paths: String, filled: Boolean = false): ImageVector =
        cache.getOrPut(name + filled) {
            val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            paths.forEach { d ->
                b.addPath(
                    pathData = PathParser().parsePathString(d).toNodes(),
                    fill = if (filled) SolidColor(Color.Black) else null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 1.75f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
            b.build()
        }

    private const val RECT = "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z"
    private const val CIRCLE = "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0"
    private const val FOLDER = "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
    private const val FILE = "M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z"
    private const val FILE_FOLD = "M14 2v4a2 2 0 0 0 2 2h4"
    private const val STAR = "M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z"

    val ChevronRight get() = line("chevR", "M9 6l6 6-6 6")
    val ChevronLeft get() = line("chevL", "M15 18l-6-6 6-6")
    val ChevronDown get() = line("chevD", "M6 9l6 6 6-6")
    val ChevronUp get() = line("chevU", "M18 15l-6-6-6 6")
    val ArrowLeft get() = line("arrowL", "M19 12H5", "M12 19l-7-7 7-7")
    val ArrowUp get() = line("arrowU", "m5 12 7-7 7 7", "M12 19V5")
    val ArrowDown get() = line("arrowD", "M12 5v14", "m19 12-7 7-7-7")
    val Plus get() = line("plus", "M12 5v14", "M5 12h14")
    val Minus get() = line("minus", "M5 12h14")
    val Close get() = line("x", "M18 6 6 18", "M6 6l12 12")
    val Check get() = line("check", "M5 12l5 5L20 6")
    val Search get() = line("search", "M4 11a7 7 0 1 0 14 0a7 7 0 1 0-14 0", "M21 21l-4.35-4.35")
    val Settings get() = line("settings", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0", "M12 2v3M12 19v3M4.2 4.2l2.1 2.1M17.7 17.7l2.1 2.1M2 12h3M19 12h3M4.2 19.8l2.1-2.1M17.7 6.3l2.1-2.1")
    val Home get() = line("home", "M3 10.5 12 3l9 7.5", "M5 9.5V21h14V9.5")
    val HomeFilled get() = line("homeF", "M3 10.5 12 3l9 7.5", "M5 9.5V21h14V9.5", filled = true)
    val Folder get() = line("folder", FOLDER)
    val FolderFilled get() = line("folderF", FOLDER, filled = true)
    val FolderPlus get() = line("folderPlus", FOLDER, "M12 10v6", "M9 13h6")
    val File get() = line("file", FILE, FILE_FOLD)
    val FileText get() = line("fileText", FILE, FILE_FOLD, "M10 9H8", "M16 13H8", "M16 17H8")
    val FilePlus get() = line("filePlus", FILE, FILE_FOLD, "M9 15h6", "M12 18v-6")
    val Sheet get() = line("sheet", RECT, "M3 9h18", "M3 15h18", "M9 9v12", "M15 9v12")
    val Presentation get() = line("presentation", "M2 3h20", "M21 3v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V3", "m7 21 5-5 5 5")
    /** The page with “PDF” on it: three letters, drawn finer than the page so they stay apart. */
    val Pdf get() = cache.getOrPut("pdf-letters") {
        val b = ImageVector.Builder("pdf", 24.dp, 24.dp, 24f, 24f)
        fun add(d: String, width: Float) = b.addPath(
            pathData = PathParser().parsePathString(d).toNodes(),
            stroke = SolidColor(Color.Black), strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
        add(FILE, 1.75f)
        add(FILE_FOLD, 1.75f)
        // P
        add("M6 18.2v-6h1.4a1.6 1.6 0 0 1 0 3.2H6", 1.3f)
        // D
        add("M10.8 12.2v6h0.7a2.2 2.2 0 0 0 2.2-2.2v-1.6a2.2 2.2 0 0 0-2.2-2.2z", 1.3f)
        // F
        add("M15.5 18.2v-6h2.6", 1.3f)
        add("M15.5 15.1h2.1", 1.3f)
        b.build()
    }
    val Archive get() = line("archive", "M21 8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16Z", "m3.3 7 8.7 5 8.7-5", "M12 22V12")
    val Image get() = line("image", RECT, "M7 9a2 2 0 1 0 4 0a2 2 0 1 0-4 0", "m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21")
    val Music get() = line("music", "M9 18V5l12-2v13", "M3 18a3 3 0 1 0 6 0a3 3 0 1 0-6 0", "M15 16a3 3 0 1 0 6 0a3 3 0 1 0-6 0")
    val Video get() = line("video", "m16 13 5.223 3.482a.5.5 0 0 0 .777-.416V7.87a.5.5 0 0 0-.752-.432L16 10.5", "M4 6h10a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z")
    val Download get() = line("download", "M12 15V3", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "m7 10 5 5 5-5")
    val Upload get() = line("upload", "M12 3v12", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "m17 8-5-5-5 5")
    val Star get() = line("star", STAR)
    val StarFilled get() = line("starF", STAR, filled = true)
    val Trash get() = line("trash", "M4 7h16", "M9 7V5a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2", "M6 7l1 13a1 1 0 0 0 1 1h8a1 1 0 0 0 1-1l1-13")
    val Clock get() = line("clock", CIRCLE, "M12 6v6l4 2")
    val Grid get() = line("grid", "M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z", "M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z", "M15 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z", "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z")
    val List get() = line("list", "M3 12h.01", "M3 18h.01", "M3 6h.01", "M8 12h13", "M8 18h13", "M8 6h13")
    val ListOrdered get() = line("listOrdered", "M10 12h11", "M10 18h11", "M10 6h11", "M4 10h2", "M4 6h1v4", "M6 18H4c0-1 2-2 2-3s-1-1.5-2-1")
    val Sort get() = line("sort", "m21 16-4 4-4-4", "M17 20V4", "m3 8 4-4 4 4", "M7 4v16")
    val More get() = line("more", "M11 12a1 1 0 1 0 2 0a1 1 0 1 0-2 0", "M18 12a1 1 0 1 0 2 0a1 1 0 1 0-2 0", "M4 12a1 1 0 1 0 2 0a1 1 0 1 0-2 0")
    val Share get() = line("share", "M12 3v12", "M8 7l4-4 4 4", "M6 12v6a1.5 1.5 0 0 0 1.5 1.5h9A1.5 1.5 0 0 0 18 18v-6")
    val Copy get() = line("copy", "M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2z", "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2")
    val Move get() = line("move", FOLDER, "M8 13h8", "m13 10 3 3-3 3")
    val Pencil get() = line("pencil", "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z", "m15 5 4 4")
    val Info get() = line("info", CIRCLE, "M12 16v-4", "M12 8h.01")
    val Undo get() = line("undo", "M9 14 4 9l5-5", "M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5a5.5 5.5 0 0 1-5.5 5.5H11")
    val Redo get() = line("redo", "m15 14 5-5-5-5", "M20 9H9.5A5.5 5.5 0 0 0 4 14.5A5.5 5.5 0 0 0 9.5 20H13")
    val Bold get() = line("bold", "M6 12h9a4 4 0 0 1 0 8H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1h7a4 4 0 0 1 0 8")
    val Italic get() = line("italic", "M19 4h-9", "M14 20H5", "M15 4 9 20")
    val Underline get() = line("underline", "M6 4v6a6 6 0 0 0 12 0V4", "M4 20h16")
    val Strike get() = line("strike", "M16 4H9a3 3 0 0 0-2.83 4", "M14 12a4 4 0 0 1 0 8H6", "M4 12h16")
    val AlignLeft get() = line("alignL", "M15 12H3", "M17 18H3", "M21 6H3")
    val AlignCenter get() = line("alignC", "M17 12H7", "M19 18H5", "M21 6H3")
    val AlignRight get() = line("alignR", "M21 12H9", "M21 18H7", "M21 6H3")
    val AlignJustify get() = line("alignJ", "M3 12h18", "M3 18h18", "M3 6h18")
    val Table get() = line("table", RECT, "M12 3v18", "M3 9h18", "M3 15h18")
    val Link get() = line("link", "M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71", "M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71")
    val Type get() = line("type", "M4 7V4h16v3", "M9 20h6", "M12 4v16")
    val Droplet get() = line("droplet", "M12 22a7 7 0 0 0 7-7c0-2-1-3.9-3-5.5s-3.5-4-4-6.5c-.5 2.5-2 4.9-4 6.5C6 11.1 5 13 5 15a7 7 0 0 0 7 7z")
    val Save get() = line("save", "M15.2 3a2 2 0 0 1 1.4.6l3.8 3.8a2 2 0 0 1 .6 1.4V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M17 21v-7a1 1 0 0 0-1-1H8a1 1 0 0 0-1 1v7", "M7 3v4a1 1 0 0 0 1 1h7")
    val Play get() = line("play", "M6 3l14 9-14 9V3z")
    val PlayFilled get() = line("playF", "M6 3l14 9-14 9V3z", filled = true)
    val Pause get() = line("pause", "M6 4h4v16H6z", "M14 4h4v16h-4z")
    val Pen get() = line("pen", "M12 20h9", "M16.376 3.622a1 1 0 0 1 3.002 3.002L7.368 18.635a2 2 0 0 1-.855.506l-2.872.838a.5.5 0 0 1-.62-.62l.838-2.872a2 2 0 0 1 .506-.854z")
    val Highlighter get() = line("highlighter", "m9 11-6 6v3h9l3-3", "m22 12-4.6 4.6a2 2 0 0 1-2.8 0l-5.2-5.2a2 2 0 0 1 0-2.8L14 4")
    val Signature get() = line("signature", "m21 17-2.156-1.868A.5.5 0 0 0 18 15.5v.5a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1c0-2.545-3.991-3.97-8.5-4a1 1 0 0 0 0 5c4.153 0 4.745-11.295 5.708-13.5a2.5 2.5 0 1 1 3.31 3.284", "M3 21h18")
    val Rotate get() = line("rotate", "M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8", "M21 3v5h-5")
    val Restore get() = line("restore", "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5")
    val Layers get() = line("layers", "m12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83Z", "m22 17.65-9.17 4.16a2 2 0 0 1-1.66 0L2 17.65", "m22 12.65-9.17 4.16a2 2 0 0 1-1.66 0L2 12.65")
    val Lock get() = line("lock", "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z", "M7 11V7a5 5 0 0 1 10 0v4")
    val Merge get() = line("merge", "m8 6 4-4 4 4", "M12 2v10.3a4 4 0 0 1-1.172 2.872L4 22", "m20 22-5-5")
    val Split get() = line("split", "M16 3h5v5", "M8 3H3v5", "M12 22v-8.3a4 4 0 0 0-1.172-2.872L3 3", "m15 9 6-6")
    val Compress get() = line("compress", "M8 3v3a2 2 0 0 1-2 2H3", "M21 8h-3a2 2 0 0 1-2-2V3", "M3 16h3a2 2 0 0 1 2 2v3", "M16 21v-3a2 2 0 0 1 2-2h3")
    val Fullscreen get() = line("fullscreen", "M8 3H5a2 2 0 0 0-2 2v3", "M21 8V5a2 2 0 0 0-2-2h-3", "M3 16v3a2 2 0 0 0 2 2h3", "M16 21h3a2 2 0 0 0 2-2v-3")
    val Shapes get() = line("shapes", "M8.3 10a.7.7 0 0 1-.626-1.079L11.4 3a.7.7 0 0 1 1.198-.043L16.3 8.9a.7.7 0 0 1-.572 1.1Z", "M4 14h6a1 1 0 0 1 1 1v6a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-6a1 1 0 0 1 1-1z", "M14 17.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0")
    val Sun get() = line("sun", "M8 12a4 4 0 1 0 8 0a4 4 0 1 0-8 0", "M12 2v2", "M12 20v2", "m4.93 4.93 1.41 1.41", "m17.66 17.66 1.41 1.41", "M2 12h2", "M20 12h2", "m6.34 17.66-1.41 1.41", "m19.07 4.93-1.41 1.41")
    val Moon get() = line("moon", "M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z")
    val Drive get() = line("drive", "M22 12H2", "M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z", "M6 16h.01", "M10 16h.01")
    val User get() = line("user", "M8 8a4 4 0 1 0 8 0a4 4 0 1 0-8 0", "M4 20a8 8 0 0 1 16 0")
    val UserFilled get() = line("userF", "M8 8a4 4 0 1 0 8 0a4 4 0 1 0-8 0", "M4 20a8 8 0 0 1 16 0", filled = true)
    val Filter get() = line("filter", "M22 3H2l8 9.46V19l4 2v-8.54L22 3z")
    val Snowflake get() = line("snow", "M2 12h20", "M12 2v20", "m20 16-4-4 4-4", "m4 8 4 4-4 4", "m16 4-4 4-4-4", "m8 20 4-4 4 4")
    val Chart get() = line("chart", "M3 3v16a2 2 0 0 0 2 2h16", "M18 17V9", "M13 17V5", "M8 17v-3")
    val MergeCells get() = line("mergeCells", RECT, "M3 12h6", "M15 12h6", "m6 9 3 3-3 3", "m18 9-3 3 3 3")
    val Wrap get() = line("wrap", "M3 6h18", "M3 12h15a3 3 0 1 1 0 6h-4", "m16 16-2 2 2 2", "M3 18h7")
    val Square get() = line("square", RECT)
    val Function get() = line("fx", "M9 17c2 0 2.8-1 2.8-2.8V10c0-2 1-3.3 3.2-3", "M9 11.2h5.7")
    val ZoomIn get() = line("zoomIn", "M4 11a7 7 0 1 0 14 0a7 7 0 1 0-14 0", "M21 21l-4.35-4.35", "M11 8v6", "M8 11h6")
    val Columns get() = line("columns", RECT, "M12 3v18")
    val Eraser get() = line("eraser", "m7 21-4.3-4.3c-1-1-1-2.5 0-3.4l9.6-9.6c1-1 2.5-1 3.4 0l5.6 5.6c1 1 1 2.5 0 3.4L13 21", "M22 21H7", "m5 11 9 9")
    val External get() = line("external", "M15 3h6v6", "M10 14 21 3", "M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6")
    val Alert get() = line("alert", "m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3", "M12 9v4", "M12 17h.01")
    val CheckCircle get() = line("checkCircle", CIRCLE, "m9 12 2 2 4-4")
    val Circle get() = line("circle", CIRCLE)
    val Spacing get() = line("spacing", "M21 6H11", "M21 12H11", "M21 18H11", "m3 8 3-3 3 3", "m3 16 3 3 3-3", "M6 5v14")
    val PaintBucket get() = line("bucket", "m19 11-8-8-8.6 8.6a2 2 0 0 0 0 2.8l5.2 5.2c.8.8 2 .8 2.8 0L19 11Z", "m5 2 5 5", "M2 13h15", "M22 20a2 2 0 1 1-4 0c0-1.6 1.7-2.4 2-4 .3 1.6 2 2.4 2 4Z")
    val Template get() = line("template", "M4 3h16a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z", "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z", "M15 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z")
    val PageSetup get() = line("pageSetup", FILE, FILE_FOLD, "M8 12h8", "M8 16h5")
    val Eye get() = line("eye", "M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0")
    val Hand get() = line("hand", "M18 11V6a2 2 0 0 0-4 0v5", "M14 10V4a2 2 0 0 0-4 0v6", "M10 10.5V6a2 2 0 0 0-4 0v8", "M18 8a2 2 0 1 1 4 0v6a8 8 0 0 1-8 8h-2c-2.8 0-4.5-.86-5.99-2.34l-3.6-3.6a2 2 0 0 1 2.83-2.82L7 15")
    val Form get() = line("form", RECT, "M7 8h10", "M7 12h10", "M7 16h6")
    val Replace get() = line("replace", "M14 4a2 2 0 0 1 2-2", "M16 10a2 2 0 0 1-2-2", "M20 2a2 2 0 0 1 2 2", "M22 8a2 2 0 0 1-2 2", "m3 7 3 3 3-3", "M6 10V5a3 3 0 0 1 3-3h1", "M4 14h6a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2z")
    val Paper get() = line("paperLogo", FILE, FILE_FOLD, "M8 13h8", "M8 17h5")
}
