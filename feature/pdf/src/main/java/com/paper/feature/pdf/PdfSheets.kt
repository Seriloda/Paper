package com.paper.feature.pdf

import com.paper.core.common.tr
import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LabeledField
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.PaperSwitch
import com.paper.core.design.component.SegmentedControl
import com.paper.core.design.component.SheetAction
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.pdf.FormField
import java.io.ByteArrayOutputStream

val MarkColors = listOf(0xFFFFD60A, 0xFF34C759, 0xFF5AC8FA, 0xFFFF2D55, 0xFFAF52DE).map { it.toInt() }
val InkColors = listOf(0xFFFF3B30, 0xFF1D1D1F, 0xFF0071E3, 0xFF34C759, 0xFFFF9500, 0xFFAF52DE).map { it.toInt() }

@Composable
fun ColorDots(colors: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    val c = Paper.colors
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp)) {
        colors.forEach { col ->
            Box(Modifier.padding(end = 10.dp).size(32.dp).clip(CircleShape).background(Color(col)).border(if (col == selected) 2.5.dp else 1.dp, if (col == selected) c.accent else c.hairline, CircleShape).clickable { onPick(col) })
        }
    }
}

@Composable
private fun Label(t: String) = Text(t, style = PaperType.caption, color = Paper.colors.text3, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 2.dp))

@Composable
fun PChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Paper.colors
    Text(text, style = PaperType.subhead.copy(fontWeight = if (selected) FontWeight.SemiBold else null), color = if (selected) c.accentLink else c.text,
        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(if (selected) c.accentSoft else c.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp))
}

/** Explains honestly what each kind of PDF change does to the file. */
@Composable
fun EditKindsSheet(onDismiss: () -> Unit) {
    val c = Paper.colors
    PaperSheet(onDismiss = onDismiss, title = tr("PDF 编辑说明")) {
        listOf(
            tr("批注") to tr("高亮、下划线、删除线、画笔写入为标准 PDF 批注。原文不变，其他阅读器可以显示、修改或删除这些批注。"),
            tr("叠加内容") to tr("添加文字、文本框、图片、签名会绘制在页面内容之上（叠加层），不会修改或替换页面原有文字。保存后成为页面的一部分。"),
            tr("表单填写") to tr("仅当 PDF 自带可填写表单域时可用，填写的值写入表单域本身。"),
            tr("页面操作") to tr("旋转、删除、插入、重排、合并、拆分、压缩、水印、加密会生成新的 PDF 结构，保存前可撤销。"),
            tr("不支持") to tr("Paper 不支持直接修改 PDF 中已有的文字内容（真正的内容编辑）。如需改字，请用文字叠加覆盖，或回到原始 Word 文档修改后重新导出。"),
        ).forEach { (t, d) ->
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(t, style = PaperType.headline, color = c.text)
                Text(d, style = PaperType.subhead, color = c.text2, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

data class TextOverlay(val text: String, val size: Float, val color: Int, val boxed: Boolean)

@Composable
fun TextOverlayDialog(boxed: Boolean, onDismiss: () -> Unit, onConfirm: (TextOverlay) -> Unit) {
    val c = Paper.colors
    var text by remember { mutableStateOf("") }
    var size by remember { mutableStateOf(14f) }
    var color by remember { mutableStateOf(0xFF1D1D1F.toInt()) }
    var box by remember { mutableStateOf(boxed) }
    PaperDialog(if (boxed) tr("添加文本框") else tr("添加文字"), onDismiss = onDismiss, confirmText = tr("添加"), confirmEnabled = text.isNotBlank(), onConfirm = { onConfirm(TextOverlay(text.trimEnd(), size, color, box)) }) {
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 90.dp), textStyle = PaperType.body.copy(color = c.text),
            placeholder = { Text(tr("输入要叠加到页面上的文字"), color = c.text4) }, colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, cursorColor = c.accent))
        Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState())) { listOf(9f, 10f, 12f, 14f, 18f, 24f, 32f).forEach { s -> PChip("${s.toInt()}", size == s) { size = s } } }
        Row(Modifier.padding(top = 8.dp)) {
            listOf(0xFF1D1D1F, 0xFFFF3B30, 0xFF0071E3, 0xFF34C759).map { it.toInt() }.forEach { col ->
                Box(Modifier.padding(end = 10.dp).size(28.dp).clip(CircleShape).background(Color(col)).border(if (col == color) 2.5.dp else 1.dp, if (col == color) c.accent else c.hairline, CircleShape).clickable { color = col })
            }
            Spacer(Modifier.weight(1f))
            Text(tr("边框"), style = PaperType.subhead, color = c.text2, modifier = Modifier.padding(end = 6.dp, top = 4.dp))
            PaperSwitch(box, { box = it })
        }
        Text(tr("文字作为叠加层写入页面，不会修改原有文字。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Finger signature pad → transparent PNG cropped to the ink. */
@Composable
fun SignaturePad(saved: ImageBitmap?, onUseSaved: () -> Unit, onDismiss: () -> Unit, onDone: (ByteArray, Float) -> Unit) {
    val c = Paper.colors
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var padSize by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    var color by remember { mutableStateOf(0xFF1D1D1F.toInt()) }
    PaperSheet(onDismiss = onDismiss, title = tr("签名"), skipPartiallyExpanded = true) {
        if (saved != null) Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2).clickable(onClick = onUseSaved).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(saved, null, Modifier.height(40.dp).aspectRatio(3f))
            Text(tr("使用上次的签名"), style = PaperType.body, color = c.accentLink, modifier = Modifier.padding(start = 12.dp))
        }
        Box(Modifier.padding(16.dp).fillMaxWidth().aspectRatio(2.2f).clip(RoundedCornerShape(14.dp)).background(Color.White).border(1.dp, c.hairline, RoundedCornerShape(14.dp))) {
            Canvas(Modifier.matchParentSize().pointerInput(Unit) {
                padSize = androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat())
                detectDragGestures(onDragStart = { current = listOf(it) }, onDragEnd = { if (current.size > 1) strokes += current; current = emptyList() }) { ch, _ -> current = current + ch.position }
            }) {
                padSize = size
                val all = strokes + listOf(current)
                for (s in all) if (s.size > 1) drawPath(Path().apply { moveTo(s[0].x, s[0].y); s.drop(1).forEach { lineTo(it.x, it.y) } }, Color(color), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawLine(Color(0xFFD1D1D6), Offset(24f, size.height * 0.78f), Offset(size.width - 24f, size.height * 0.78f), 1.dp.toPx())
            }
            if (strokes.isEmpty() && current.isEmpty()) Text(tr("在此处手写签名"), style = PaperType.body, color = Color(0xFFC7C7CC), modifier = Modifier.align(Alignment.Center))
        }
        Row(Modifier.padding(horizontal = 20.dp)) {
            listOf(0xFF1D1D1F, 0xFF0040DD, 0xFFC00000).map { it.toInt() }.forEach { col ->
                Box(Modifier.padding(end = 10.dp).size(28.dp).clip(CircleShape).background(Color(col)).border(if (col == color) 2.5.dp else 1.dp, if (col == color) c.accent else c.hairline, CircleShape).clickable { color = col })
            }
        }
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PaperButton(tr("清除"), { strokes.clear() }, Modifier.weight(1f), style = ButtonStyle.Secondary)
            PaperButton(tr("放置签名"), {
                val png = renderSignature(strokes, padSize, color) ?: return@PaperButton
                onDone(png.first, png.second)
            }, Modifier.weight(1f), enabled = strokes.isNotEmpty())
        }
        Text(tr("签名作为图片叠加到页面上，不是数字证书签名。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, bottom = 12.dp))
    }
}

private fun renderSignature(strokes: List<List<Offset>>, size: androidx.compose.ui.geometry.Size, color: Int): Pair<ByteArray, Float>? {
    val pts = strokes.flatten()
    if (pts.isEmpty() || size.width <= 0) return null
    val pad = 12f
    val minX = pts.minOf { it.x } - pad; val maxX = pts.maxOf { it.x } + pad
    val minY = pts.minOf { it.y } - pad; val maxY = pts.maxOf { it.y } + pad
    val w = (maxX - minX).toInt().coerceAtLeast(8); val h = (maxY - minY).toInt().coerceAtLeast(8)
    val scale = 2f
    val bmp = Bitmap.createBitmap((w * scale).toInt(), (h * scale).toInt(), Bitmap.Config.ARGB_8888)
    val cv = ACanvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = 7f * scale / 2; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    for (s in strokes) {
        val path = android.graphics.Path()
        s.forEachIndexed { i, o -> val x = (o.x - minX) * scale; val y = (o.y - minY) * scale; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        cv.drawPath(path, p)
    }
    val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
    return out.toByteArray() to (h.toFloat() / w)
}

@Composable
fun FormSheet(fields: List<FormField>, onDismiss: () -> Unit, onApply: (Map<String, String>) -> Unit) {
    val c = Paper.colors
    val values = remember { mutableStateMapOf<String, String>().apply { fields.forEach { put(it.name, it.value) } } }
    PaperSheet(onDismiss = onDismiss, title = tr("填写表单（%s 个字段）", fields.size), skipPartiallyExpanded = true) {
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            items(fields) { f ->
                Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                    when (f.type) {
                        "check" -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, style = PaperType.body, color = c.text, modifier = Modifier.weight(1f))
                            PaperSwitch(values[f.name] == "true", { if (!f.readOnly) values[f.name] = if (it) "true" else "false" })
                        }
                        "choice", "radio" -> {
                            Text(f.name, style = PaperType.caption, color = c.text3)
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp)) { f.options.forEach { o -> PChip(o, values[f.name] == o) { if (!f.readOnly) values[f.name] = o } } }
                        }
                        else -> LabeledField(f.name, values[f.name] ?: "", { if (!f.readOnly) values[f.name] = it })
                    }
                    if (f.readOnly) Text(tr("只读字段"), style = PaperType.caption, color = c.text4)
                }
            }
        }
        Box(Modifier.padding(16.dp)) { PaperButton(tr("写入表单"), { onApply(values.toMap()) }, fill = true) }
    }
}

@Composable
fun CompressSheet(sizeBytes: Long, onDismiss: () -> Unit, onPick: (Float, Int) -> Unit) {
    PaperSheet(onDismiss = onDismiss, title = tr("压缩 PDF")) {
        Text(tr("当前大小 %s。压缩会重新编码页面中的图片，文字与矢量图形不受影响。", com.paper.core.common.Fmt.size(sizeBytes)), style = PaperType.caption, color = Paper.colors.text3, modifier = Modifier.padding(horizontal = 20.dp))
        SheetAction(tr("高质量"), PaperIcons.Compress, detail = tr("JPEG 80% · 最长边 2400 像素")) { onPick(0.8f, 2400) }
        SheetAction(tr("标准"), PaperIcons.Compress, detail = tr("JPEG 60% · 最长边 1600 像素")) { onPick(0.6f, 1600) }
        SheetAction(tr("最小体积"), PaperIcons.Compress, detail = tr("JPEG 40% · 最长边 1000 像素")) { onPick(0.4f, 1000) }
    }
}

@Composable
fun WatermarkDialog(onDismiss: () -> Unit, onConfirm: (String, Int, Float) -> Unit) {
    val c = Paper.colors
    var text by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(0xFF8E8E93.toInt()) }
    var opacity by remember { mutableStateOf(0.25f) }
    PaperDialog(tr("添加文字水印"), onDismiss = onDismiss, confirmText = tr("添加到所有页"), confirmEnabled = text.isNotBlank(), onConfirm = { onConfirm(text.trim(), color, opacity) }) {
        LabeledField(tr("水印文字"), text, { text = it.take(40) }, placeholder = tr("例如：内部资料"))
        Row(Modifier.padding(top = 10.dp)) {
            listOf(0xFF8E8E93, 0xFFFF3B30, 0xFF0071E3, 0xFF1D1D1F).map { it.toInt() }.forEach { col ->
                Box(Modifier.padding(end = 10.dp).size(28.dp).clip(CircleShape).background(Color(col)).border(if (col == color) 2.5.dp else 1.dp, if (col == color) c.accent else c.hairline, CircleShape).clickable { color = col })
            }
        }
        Row(Modifier.padding(top = 8.dp)) { listOf(0.15f to tr("淡"), 0.25f to tr("适中"), 0.4f to tr("明显")).forEach { (o, n) -> PChip(n, opacity == o) { opacity = o } } }
    }
}

@Composable
fun PasswordDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val err = when { a.isNotEmpty() && a.length < 4 -> tr("密码至少 4 位"); b.isNotEmpty() && a != b -> tr("两次输入不一致"); else -> null }
    PaperDialog(tr("设置打开密码"), onDismiss = onDismiss, confirmText = tr("加密"), confirmEnabled = a.length >= 4 && a == b, onConfirm = { onConfirm(a) },
        message = tr("使用 AES-256 加密。请牢记密码，忘记后将无法打开文件。")) {
        LabeledField(tr("密码"), a, { a = it }, isPassword = true)
        Spacer(Modifier.height(8.dp))
        LabeledField(tr("确认密码"), b, { b = it }, isPassword = true, error = err)
    }
}

@Composable
fun SplitDialog(pageCount: Int, onDismiss: () -> Unit, onConfirm: (List<IntRange>) -> Unit) {
    var mode by remember { mutableStateOf(0) }
    var every by remember { mutableStateOf("1") }
    var ranges by remember { mutableStateOf("") }
    val parsed: List<IntRange>? = if (mode == 0) every.toIntOrNull()?.takeIf { it in 1..pageCount }?.let { n -> (0 until pageCount step n).map { it until minOf(pageCount, it + n) } }
    else parseRanges(ranges, pageCount)
    PaperDialog(tr("拆分 PDF"), onDismiss = onDismiss, confirmText = tr("拆分"), confirmEnabled = !parsed.isNullOrEmpty(), onConfirm = { onConfirm(parsed!!) },
        message = tr("共 %s 页。拆分结果保存为新文件，原文件不变。", pageCount)) {
        SegmentedControl(listOf(0 to tr("按页数"), 1 to tr("按范围")), mode, { mode = it }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        if (mode == 0) LabeledField(tr("每个文件的页数"), every, { every = it.filter(Char::isDigit).take(4) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        else LabeledField(tr("页码范围"), ranges, { ranges = it }, placeholder = tr("例如 1-3, 4, 5-10"))
        parsed?.let { Text(tr("将生成 %s 个文件", it.size), style = PaperType.caption, color = Paper.colors.text3, modifier = Modifier.padding(top = 6.dp)) }
    }
}

fun parseRanges(s: String, pageCount: Int): List<IntRange>? {
    if (s.isBlank()) return null
    val out = ArrayList<IntRange>()
    for (part in s.replace('，', ',').split(',')) {
        val p = part.trim()
        if (p.isEmpty()) continue
        val m = Regex("^(\\d+)\\s*[-~–]\\s*(\\d+)$").find(p)
        val r = if (m != null) (m.groupValues[1].toInt() - 1)..(m.groupValues[2].toInt() - 1) else p.toIntOrNull()?.let { (it - 1)..(it - 1) } ?: return null
        if (r.first < 0 || r.last >= pageCount || r.first > r.last) return null
        out += r
    }
    return out.ifEmpty { null }
}

/** Page manager: thumbnails with multi-select; rotate / delete / extract / move. */
@Composable
fun PageManagerSheet(
    vm: PdfViewModel, onDismiss: () -> Unit,
    onRotate: (Set<Int>, Int) -> Unit, onDelete: (Set<Int>) -> Unit, onExtract: (List<Int>) -> Unit, onMove: (Int, Int) -> Unit, onJump: (Int) -> Unit,
) {
    val c = Paper.colors
    val r = vm.renderer ?: return
    var selected by remember(vm.gen) { mutableStateOf(setOf<Int>()) }
    PaperSheet(onDismiss = onDismiss, title = tr("页面管理"), skipPartiallyExpanded = true) {
        Text(if (selected.isEmpty()) tr("点按选择页面；长按跳转到该页") else tr("已选择 %s 页", selected.size), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp))
        LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.heightIn(max = 420.dp).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(List(r.count) { it }) { i ->
                var bmp by remember(vm.gen, i) { mutableStateOf(r.cached(i, 200)?.asImageBitmap()) }
                LaunchedEffect(vm.gen, i) { if (bmp == null) bmp = r.render(i, 200)?.asImageBitmap() }
                val sel = i in selected
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f / r.ratio(i)).clip(RoundedCornerShape(6.dp)).background(Color.White)
                        .border(if (sel) 2.5.dp else 0.6.dp, if (sel) c.accent else c.hairline, RoundedCornerShape(6.dp))
                        .pointerInput(i) { detectTapGestures(onTap = { selected = if (sel) selected - i else selected + i }, onLongPress = { onJump(i) }) }) {
                        bmp?.let { Image(it, null, Modifier.matchParentSize()) }
                        if (sel) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) { Icon(PaperIcons.Check, null, tint = Color.White, modifier = Modifier.size(12.dp)) }
                    }
                    Text("${i + 1}", style = PaperType.caption, color = c.text3)
                }
            }
        }
        Hairline()
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val any = selected.isNotEmpty()
            IconAction(PaperIcons.Rotate, tr("向右旋转"), { onRotate(selected, 90) }, enabled = any)
            IconAction(PaperIcons.Restore, tr("向左旋转"), { onRotate(selected, -90) }, enabled = any)
            IconAction(PaperIcons.ChevronLeft, tr("前移一页"), { selected.singleOrNull()?.let { if (it > 0) onMove(it, it - 1) } }, enabled = selected.size == 1 && selected.first() > 0)
            IconAction(PaperIcons.ChevronRight, tr("后移一页"), { selected.singleOrNull()?.let { if (it < r.count - 1) onMove(it, it + 1) } }, enabled = selected.size == 1 && selected.first() < r.count - 1)
            IconAction(PaperIcons.Upload, tr("提取为新 PDF"), { onExtract(selected.sorted()) }, enabled = any)
            IconAction(PaperIcons.Trash, tr("删除所选页"), { onDelete(selected) }, enabled = any && selected.size < r.count, tint = c.danger)
            Spacer(Modifier.size(8.dp))
            Text(if (selected.size == r.count) tr("取消全选") else tr("全选"), style = PaperType.subhead, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { selected = if (selected.size == r.count) emptySet() else (0 until r.count).toSet() }.padding(10.dp))
        }
        Spacer(Modifier.height(8.dp))
    }
}
