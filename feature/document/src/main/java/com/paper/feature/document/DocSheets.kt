package com.paper.feature.document

import com.paper.core.common.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LabeledField
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.SegmentedControl
import com.paper.core.design.component.SheetAction
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.engine.word.Align
import com.paper.core.engine.word.CommonFonts
import com.paper.core.engine.word.CommonSizes
import com.paper.core.engine.word.PageSetup
import com.paper.core.engine.word.ParaStyle

val TextColors = listOf(
    0xFF000000, 0xFF595959, 0xFFC00000, 0xFFFF0000, 0xFFFFC000, 0xFF00B050, 0xFF0070C0, 0xFF002060, 0xFF7030A0, 0xFFE36C09,
).map { it.toInt() }
val HighlightColors = listOf(0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFFFF00FF, 0xFFFFC0CB, 0xFFD9D9D9).map { it.toInt() }

/** What the current selection looks like (drives the toolbar's active states). */
data class SelectionLook(
    val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false, val strike: Boolean = false,
    val sizePt: Float = 11f, val font: String? = null, val color: Int? = null, val para: ParaStyle = ParaStyle(),
)

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Paper.colors
    Text(
        text, style = PaperType.subhead.copy(fontWeight = if (selected) FontWeight.SemiBold else null), color = if (selected) c.accentLink else c.text,
        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(if (selected) c.accentSoft else c.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

@Composable
private fun Swatch(color: Int?, selected: Boolean, onClick: () -> Unit) {
    val c = Paper.colors
    Box(
        Modifier.padding(end = 10.dp).size(32.dp).clip(CircleShape).background(color?.let { Color(it) } ?: c.surface)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) c.accent else c.hairline, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { if (color == null) Icon(PaperIcons.Close, tr("无"), tint = c.text3, modifier = Modifier.size(14.dp)) }
}

@Composable
fun TextFormatSheet(look: SelectionLook, onFormat: (CharFormat) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit) {
    val c = Paper.colors
    PaperSheet(onDismiss = onDismiss, title = tr("文字")) {
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconAction(PaperIcons.Bold, tr("加粗"), { onFormat(CharFormat.Bold) }, active = look.bold)
            IconAction(PaperIcons.Italic, tr("倾斜"), { onFormat(CharFormat.Italic) }, active = look.italic)
            IconAction(PaperIcons.Underline, tr("下划线"), { onFormat(CharFormat.Underline) }, active = look.underline)
            IconAction(PaperIcons.Strike, tr("删除线"), { onFormat(CharFormat.Strike) }, active = look.strike)
            Spacer(Modifier.weight(1f))
            IconAction(PaperIcons.Eraser, tr("清除格式"), onClear)
        }
        Label(tr("字号"))
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(PaperIcons.Minus, tr("减小字号"), { onFormat(CharFormat.Size(CommonSizes.lastOrNull { it < look.sizePt } ?: look.sizePt)) })
            Text("${trim(look.sizePt)} pt", style = PaperType.headline, color = c.text, modifier = Modifier.width(72.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconAction(PaperIcons.Plus, tr("增大字号"), { onFormat(CharFormat.Size(CommonSizes.firstOrNull { it > look.sizePt } ?: look.sizePt)) })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp)) {
            CommonSizes.forEach { s -> Chip(trim(s), s == look.sizePt) { onFormat(CharFormat.Size(s)) } }
        }
        Label(tr("字体"))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp)) {
            Chip(tr("默认"), look.font == null) { onFormat(CharFormat.Font(null)) }
            CommonFonts.forEach { f -> Chip(f, f == look.font) { onFormat(CharFormat.Font(f)) } }
        }
        Label(tr("颜色"))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp)) {
            Swatch(null, look.color == null) { onFormat(CharFormat.Color(null)) }
            TextColors.forEach { col -> Swatch(col, look.color == col) { onFormat(CharFormat.Color(col)) } }
        }
        Label(tr("突出显示"))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp)) {
            Swatch(null, false) { onFormat(CharFormat.Highlight(null)) }
            HighlightColors.forEach { col -> Swatch(col, false) { onFormat(CharFormat.Highlight(col)) } }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Label(t: String) = Text(t, style = PaperType.caption, color = Paper.colors.text3, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp))

private fun trim(f: Float) = if (f % 1f == 0f) f.toInt().toString() else f.toString()

@Composable
fun ParagraphSheet(
    look: SelectionLook, onHeading: (Int) -> Unit, onAlign: (Align) -> Unit, onSpacing: (Float) -> Unit,
    onSpaceAfter: (Float) -> Unit, onIndent: (Int) -> Unit, onFirstLine: (Boolean) -> Unit, onDismiss: () -> Unit,
) {
    val p = look.para
    PaperSheet(onDismiss = onDismiss, title = tr("段落")) {
        listOf(0 to tr("正文"), 1 to tr("标题 1"), 2 to tr("标题 2"), 3 to tr("标题 3")).forEach { (lvl, name) ->
            SheetAction(name, if (p.heading == lvl) PaperIcons.Check else null) { onHeading(lvl) }
        }
        Hairline(startIndent = 20.dp)
        Label(tr("对齐"))
        SegmentedControl(listOf(Align.LEFT to tr("左"), Align.CENTER to tr("居中"), Align.RIGHT to tr("右"), Align.JUSTIFY to tr("两端")), p.align, onAlign, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
        Label(tr("行距"))
        Row(Modifier.padding(horizontal = 20.dp)) { listOf(1f, 1.15f, 1.5f, 2f, 2.5f).forEach { s -> Chip(trim(s), kotlin.math.abs(p.lineSpacing - s) < 0.01f) { onSpacing(s) } } }
        Label(tr("段后间距"))
        Row(Modifier.padding(horizontal = 20.dp)) { listOf(0f, 6f, 8f, 12f, 18f).forEach { s -> Chip("${trim(s)} pt", p.spaceAfterPt == s) { onSpaceAfter(s) } } }
        Label(tr("缩进"))
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(PaperIcons.ChevronLeft, tr("减少缩进"), { onIndent(-1) })
            IconAction(PaperIcons.ChevronRight, tr("增加缩进"), { onIndent(1) })
            Spacer(Modifier.width(8.dp))
            Chip(tr("首行缩进 2 字符"), p.firstLineIndentPt > 0f) { onFirstLine(p.firstLineIndentPt <= 0f) }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
fun InsertSheet(onTable: (Int, Int) -> Unit, onImage: () -> Unit, onLink: () -> Unit, onBreak: () -> Unit, onDate: () -> Unit, onDismiss: () -> Unit) {
    var tablePicker by remember { mutableStateOf(false) }
    PaperSheet(onDismiss = onDismiss, title = tr("插入")) {
        SheetAction(com.paper.core.common.zhEn("表格", "Table"), PaperIcons.Table) { tablePicker = true }
        SheetAction(com.paper.core.common.zhEn("图片", "Picture"), PaperIcons.Image, onClick = onImage)
        SheetAction(tr("链接"), PaperIcons.Link, onClick = onLink)
        SheetAction(tr("分页符"), PaperIcons.Split, onClick = onBreak)
        SheetAction(tr("当前日期"), PaperIcons.Clock, onClick = onDate)
    }
    if (tablePicker) {
        var rows by remember { mutableStateOf("3") }
        var cols by remember { mutableStateOf("3") }
        val r = rows.toIntOrNull(); val c = cols.toIntOrNull()
        val ok = r != null && c != null && r in 1..200 && c in 1..20
        PaperDialog(tr("插入表格"), onDismiss = { tablePicker = false }, confirmText = tr("插入"), confirmEnabled = ok, onConfirm = { tablePicker = false; onTable(r!!, c!!) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LabeledField(tr("行数"), rows, { rows = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                LabeledField(tr("列数"), cols, { cols = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        }
    }
}

@Composable
fun LinkDialog(initialText: String, onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var text by remember { mutableStateOf(initialText) }
    var url by remember { mutableStateOf("https://") }
    PaperDialog(tr("插入链接"), onDismiss = onDismiss, confirmText = tr("插入"), confirmEnabled = url.length > 3 && text.isNotBlank(), onConfirm = { onConfirm(text, url.trim()) }) {
        LabeledField(tr("显示文字"), text, { text = it })
        Spacer(Modifier.height(10.dp))
        LabeledField(tr("地址"), url, { url = it }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    }
}

@Composable
fun PageSetupSheet(page: PageSetup, onChange: (PageSetup) -> Unit, onDismiss: () -> Unit) {
    val c = Paper.colors
    var p by remember { mutableStateOf(page) }
    fun mm(pt: Float) = (pt / 72f * 25.4f).let { kotlin.math.round(it * 10) / 10 }
    val portrait = if (p.landscape) p.rotated() else p
    val sizeName = when {
        kotlin.math.abs(portrait.widthPt - 595.3f) < 2 && kotlin.math.abs(portrait.heightPt - 841.9f) < 2 -> "A4"
        kotlin.math.abs(portrait.widthPt - 612f) < 2 -> "Letter"
        kotlin.math.abs(portrait.widthPt - 419.5f) < 2 -> "A5"
        else -> tr("自定义")
    }
    PaperSheet(onDismiss = onDismiss, title = tr("页面设置")) {
        Label(tr("纸张大小"))
        Row(Modifier.padding(horizontal = 20.dp)) {
            listOf("A4" to PageSetup.A4, "Letter" to PageSetup.LETTER, "A5" to PageSetup.A5).forEach { (n, s) ->
                Chip(n, sizeName == n) { p = p.copy(widthPt = if (p.landscape) s.heightPt else s.widthPt, heightPt = if (p.landscape) s.widthPt else s.heightPt) }
            }
        }
        Label(tr("方向"))
        SegmentedControl(listOf(false to tr("纵向"), true to tr("横向")), p.landscape, { l -> if (l != p.landscape) p = p.rotated() }, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
        Label(tr("页边距"))
        Row(Modifier.padding(horizontal = 20.dp)) {
            Chip(tr("窄"), p.marginLeftPt == 36f) { p = p.copy(marginTopPt = 36f, marginBottomPt = 36f, marginLeftPt = 36f, marginRightPt = 36f) }
            Chip(tr("普通"), p.marginLeftPt == 90f && p.marginTopPt == 72f) { p = p.copy(marginTopPt = 72f, marginBottomPt = 72f, marginLeftPt = 90f, marginRightPt = 90f) }
            Chip(tr("宽"), p.marginLeftPt == 144f) { p = p.copy(marginTopPt = 72f, marginBottomPt = 72f, marginLeftPt = 144f, marginRightPt = 144f) }
        }
        var top by remember { mutableStateOf(mm(p.marginTopPt).toString()) }
        var left by remember { mutableStateOf(mm(p.marginLeftPt).toString()) }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LabeledField(tr("上下（毫米）"), top, { v -> top = v; v.toFloatOrNull()?.takeIf { it in 0f..80f }?.let { p = p.copy(marginTopPt = it / 25.4f * 72f, marginBottomPt = it / 25.4f * 72f) } }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            LabeledField(tr("左右（毫米）"), left, { v -> left = v; v.toFloatOrNull()?.takeIf { it in 0f..80f }?.let { p = p.copy(marginLeftPt = it / 25.4f * 72f, marginRightPt = it / 25.4f * 72f) } }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        Text(tr("%s %s · %s × %s 毫米。编辑视图为连续排版，分页效果以导出的 PDF 为准。", sizeName, if (p.landscape) tr("横向") else tr("纵向"), mm(p.widthPt), mm(p.heightPt)),
            style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp))
        Box(Modifier.padding(16.dp)) { PaperButton(tr("应用"), { onChange(p); onDismiss() }, fill = true) }
    }
    @Suppress("UNUSED_VARIABLE") val u = Radius.thumb
}
