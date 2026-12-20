package com.paper.feature.presentation

import com.paper.core.common.tr
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.view.View
import android.view.WindowInsets as AWindowInsets
import android.view.WindowInsetsController
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paper.core.common.DocFormat
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.ErrorState
import com.paper.core.design.component.GlassBottomBar
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LoadingState
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.SegmentedControl
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.component.glassSource
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.slides.BuiltInThemes
import com.paper.core.engine.slides.Box as EBox
import com.paper.core.engine.slides.PptxDoc
import com.paper.core.engine.slides.SAlign
import com.paper.core.engine.slides.SlideElement
import com.paper.core.engine.slides.VAnchor
import com.paper.core.navigation.DraftRestoreDialog
import com.paper.core.navigation.EditorSaveHost
import com.paper.core.navigation.EditorTopBar
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.NoticeBanner
import com.paper.core.navigation.rememberEditorSaveState
import com.paper.core.storage.Sharing
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.poi.xslf.usermodel.SlideLayout
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val Palette = listOf(0xFF1D1D1F, 0xFFFFFFFF, 0xFF0071E3, 0xFF34C759, 0xFFFF9500, 0xFFFF3B30, 0xFFAF52DE, 0xFF5AC8FA, 0xFFFFCC00, 0xFF8E8E93).map { it.toInt() }
private val Shapes = listOf("rect" to tr("矩形"), "roundRect" to tr("圆角矩形"), "ellipse" to tr("椭圆"), "triangle" to tr("三角形"), "diamond" to tr("菱形"), "rightArrow" to tr("右箭头"), "star5" to tr("五角星"), "chevron" to tr("V 形"), "hexagon" to tr("六边形"), "parallelogram" to tr("平行四边形"))

@Composable
fun PresentationScreen(path: String, sessionId: String?, isNew: Boolean) {
    val vm: SlidesViewModel = viewModel(key = "slides:$path:$sessionId") { SlidesViewModel(path, sessionId) }
    val nav = LocalNavigator.current
    val haze = remember { HazeState() }
    val c = Paper.colors
    LaunchedEffect(Unit) { vm.load() }
    when {
        vm.error != null -> Box(Modifier.fillMaxSize().background(c.bg)) {
            EditorTopBar(java.io.File(path).name, haze, null, onBack = { nav.back() }, subtitle = tr("无法打开"))
            ErrorState(tr("无法打开演示文稿"), vm.error, modifier = Modifier.padding(top = 120.dp))
        }
        vm.draftFound != null -> Box(Modifier.fillMaxSize().background(c.bg)) {
            DraftRestoreDialog(vm.draftFound!!, onRestore = { vm.resolveDraft(true) }, onDiscard = { vm.resolveDraft(false) })
        }
        vm.doc == null || vm.session == null -> Box(Modifier.fillMaxSize().background(c.bg)) { LoadingState(tr("正在打开演示文稿…")) }
        else -> SlidesEditor(vm, haze)
    }
}

private enum class DragMode { NONE, MOVE, RESIZE_TL, RESIZE_TR, RESIZE_BL, RESIZE_BR }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SlidesEditor(vm: SlidesViewModel, haze: HazeState) {
    val session = vm.session!!
    val doc = vm.doc!!
    val renderer = vm.renderer!!
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val c = Paper.colors
    val scope = rememberCoroutineScope()

    val save = rememberEditorSaveState(session, nativeFormat = DocFormat.PPTX.takeIf { session.format == DocFormat.PPTX }, convertFormat = DocFormat.PPTX) { _, out -> vm.write(out) }
    save.beforeWrite = { vm.prepareWrite() }
    EditorSaveHost(save, onExit = { nav.finishEditor() })
    if (vm.restoredFromDraft) LaunchedEffect(Unit) { save.markDirty() }

    var sheet by remember { mutableStateOf<String?>(null) }
    var editingText by remember { mutableStateOf<SlideElement.Shape?>(null) }
    var presenting by remember { mutableStateOf(false) }
    var slideMenu by remember { mutableStateOf<Int?>(null) }
    var confirmDeleteSlide by remember { mutableStateOf<Int?>(null) }
    var preview by remember { mutableStateOf<EBox?>(null) }

    fun toast(m: String, err: Boolean = false) = toaster(ToastMessage(m, isError = err))
    fun change(structural: Boolean = false, block: (PptxDoc) -> Unit) { vm.edit(structural, block); save.markDirty() }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error(tr("无法读取图片"))
                    if (raw.size > 30 * 1024 * 1024) error(tr("图片过大（超过 30 MB）"))
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
                    if (o.outWidth <= 0) error(tr("不支持的图片格式"))
                    val jpeg = raw.size > 2 && raw[0] == 0xFF.toByte() && raw[1] == 0xD8.toByte()
                    val png = raw.size > 4 && raw[0] == 0x89.toByte() && raw[1] == 'P'.code.toByte()
                    val (bytes, mime) = if (jpeg) raw to "image/jpeg" else if (png) raw to "image/png" else {
                        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: error(tr("无法解码图片"))
                        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() to "image/png"
                    }
                    Triple(bytes, mime, o.outWidth to o.outHeight)
                }
            }.onSuccess { (bytes, mime, wh) ->
                var id = 0
                change { id = it.addPicture(vm.current, bytes, mime, wh.first, wh.second) }
                vm.selectedId = id
            }.onFailure { toast(it.message ?: tr("插入图片失败"), true) }
        }
    }

    if (presenting) { PresenterMode(vm, start = vm.current, onExit = { presenting = false }); return }

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val data = vm.slide(vm.current)
    val selected = vm.selected()

    Box(Modifier.fillMaxSize().background(if (c.isDark) Color(0xFF111113) else Color(0xFFE9E9EE))) {
        // The blur source is the slide area only: Haze forbids a glass bar inside its own source.
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(topInset + 52.dp))
            session.locationNote?.let { NoticeBanner(it) }
            if (session.format != DocFormat.PPTX) NoticeBanner(tr("%s 已导入为可编辑副本，保存时将另存为 PPTX，原文件不会被修改", session.format.label))
            doc.notes.forEach { NoticeBanner(it) }
            vm.undoNote?.let { NoticeBanner(it) }
            // Slide canvas
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().glassSource(haze).padding(12.dp), contentAlignment = Alignment.Center) {
                val ratio = doc.slideHeight.toFloat() / doc.slideWidth
                val wDp = minOf(maxWidth, maxHeight / ratio)
                val hDp = wDp * ratio
                val wPx = with(density) { wDp.toPx() }
                val scale = wPx / doc.slideWidth
                val shown = remember(data, preview, vm.selectedId) {
                    val p = preview; val id = vm.selectedId
                    if (p != null && id != null) data.copy(elements = data.elements.map { if (it.id == id) it.withBox(p) else it }) else data
                }
                Box(Modifier.size(wDp, hDp).shadow(6.dp, RoundedCornerShape(2.dp)).background(Color.White)) {
                    androidx.compose.foundation.Canvas(
                        Modifier.fillMaxSize()
                            .pointerInput(vm.version, vm.current) {
                                detectTapGestures(
                                    onTap = { p ->
                                        val hit = data.elements.lastOrNull { e -> e.box.contains(p, scale) }
                                        vm.selectedId = hit?.id
                                    },
                                    onDoubleTap = { p ->
                                        val hit = data.elements.lastOrNull { e -> e.box.contains(p, scale) }
                                        vm.selectedId = hit?.id
                                        if (hit is SlideElement.Shape) editingText = hit
                                        else if (hit == null) toast(tr("双击文本框或形状可编辑文字"))
                                    },
                                )
                            }
                            .pointerInput(vm.version, vm.current, vm.selectedId) {
                                val handleR = 24 * density.density
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val sel = vm.selected() ?: return@awaitEachGesture
                                    val r = sel.box.rect(scale)
                                    val p = down.position
                                    val mode = when {
                                        Offset(r.left, r.top).minus(p).getDistance() < handleR -> DragMode.RESIZE_TL
                                        Offset(r.right, r.top).minus(p).getDistance() < handleR -> DragMode.RESIZE_TR
                                        Offset(r.left, r.bottom).minus(p).getDistance() < handleR -> DragMode.RESIZE_BL
                                        Offset(r.right, r.bottom).minus(p).getDistance() < handleR -> DragMode.RESIZE_BR
                                        r.contains(p) -> DragMode.MOVE
                                        else -> DragMode.NONE
                                    }
                                    if (mode == DragMode.NONE) return@awaitEachGesture
                                    var total = Offset.Zero
                                    var dragging = false
                                    do {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.first()
                                        if (ch.positionChanged()) {
                                            total += ch.position - ch.previousPosition
                                            if (!dragging && (total.getDistance() > viewConfiguration.touchSlop || mode != DragMode.MOVE)) dragging = true
                                            if (dragging) {
                                                ch.consume()
                                                val dx = (total.x / scale).toLong(); val dy = (total.y / scale).toLong()
                                                val b = sel.box
                                                val min = 12700L * 8
                                                preview = when (mode) {
                                                    DragMode.MOVE -> b.moved(dx, dy)
                                                    DragMode.RESIZE_BR -> b.copy(w = max(min, b.w + dx), h = max(min, b.h + dy))
                                                    DragMode.RESIZE_TL -> { val w = max(min, b.w - dx); val h = max(min, b.h - dy); EBox(b.x + b.w - w, b.y + b.h - h, w, h) }
                                                    DragMode.RESIZE_TR -> { val w = max(min, b.w + dx); val h = max(min, b.h - dy); EBox(b.x, b.y + b.h - h, w, h) }
                                                    DragMode.RESIZE_BL -> { val w = max(min, b.w - dx); val h = max(min, b.h + dy); EBox(b.x + b.w - w, b.y, w, h) }
                                                    DragMode.NONE -> null
                                                }
                                            }
                                        }
                                    } while (ev.changes.any { it.pressed })
                                    val final = preview
                                    if (dragging && final != null && final != sel.box) { vm.moveElement(sel.id, final); save.markDirty() }
                                    preview = null
                                }
                            },
                    ) {
                        // Empty placeholders get "单击添加标题" hints on the editing canvas only (not thumbnails, show or export).
                        drawIntoCanvas { cv ->
                            renderer.showPlaceholderHints = true
                            try { renderer.draw(cv.nativeCanvas, shown, size.width) } finally { renderer.showPlaceholderHints = false }
                        }
                        // Selection frame + handles
                        val e = shown.elements.firstOrNull { it.id == vm.selectedId }
                        if (e != null) {
                            val r = e.box.rect(scale)
                            drawRect(c.accent, topLeft = Offset(r.left, r.top), size = androidx.compose.ui.geometry.Size(r.width, r.height), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                            for (pt in listOf(Offset(r.left, r.top), Offset(r.right, r.top), Offset(r.left, r.bottom), Offset(r.right, r.bottom))) {
                                drawCircle(Color.White, 7.dp.toPx(), pt); drawCircle(c.accent, 5.dp.toPx(), pt)
                            }
                        }
                    }
                }
            }
            // Selected-element quick bar
            if (selected != null) Row(
                Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp).clip(RoundedCornerShape(50)).background(c.surface).border(0.6.dp, c.hairline, RoundedCornerShape(50)).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected is SlideElement.Shape) {
                    IconAction(PaperIcons.Pencil, tr("编辑文字"), { editingText = selected }, size = 20.dp)
                    IconAction(PaperIcons.Type, tr("文字格式"), { sheet = "format" }, size = 20.dp)
                    IconAction(PaperIcons.PaintBucket, tr("填充"), { sheet = "fill" }, size = 20.dp)
                }
                IconAction(PaperIcons.Layers, tr("置于顶层"), { change { it.bringToFront(vm.current, selected.id) } }, size = 20.dp)
                IconAction(PaperIcons.Trash, tr("删除"), { change { it.deleteShape(vm.current, selected.id) }; vm.selectedId = null }, size = 20.dp, tint = c.danger)
                IconAction(PaperIcons.Close, tr("取消选择"), { vm.selectedId = null }, size = 20.dp)
            }
            // Thumbnails + toolbar
            GlassBottomBar(haze) {
                Column {
                    val listState = rememberLazyListState()
                    // Read with the version so the list is rebuilt when slides are added or removed.
                    val slideCount = remember(vm.version) { doc.slideCount }
                    LaunchedEffect(vm.current) { listState.animateScrollToItem(vm.current.coerceAtLeast(0)) }
                    LazyRow(state = listState, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(List(slideCount) { it }, key = { i, _ -> "$i-${vm.version}" }) { i, _ ->
                            val thumb = remember(vm.version, i) { runCatching { renderer.renderBitmap(vm.slide(i), 240).asImageBitmap() }.getOrNull() }
                            val sel = i == vm.current
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier.width(96.dp).height(96.dp * (doc.slideHeight.toFloat() / doc.slideWidth)).clip(RoundedCornerShape(6.dp))
                                        .border(if (sel) 2.dp else 0.6.dp, if (sel) c.accent else c.hairline, RoundedCornerShape(6.dp))
                                        .combinedClickable(onClick = { vm.current = i; vm.selectedId = null }, onLongClick = { slideMenu = i }),
                                ) { thumb?.let { Image(it, tr("幻灯片 %s", i + 1), Modifier.fillMaxSize()) } }
                                Text("${i + 1}", style = PaperType.caption, color = if (sel) c.accentLink else c.text3)
                            }
                        }
                        item {
                            Box(Modifier.width(56.dp).height(54.dp).clip(RoundedCornerShape(6.dp)).background(c.surface2).clickable { sheet = "layout" }, contentAlignment = Alignment.Center) {
                                Icon(PaperIcons.Plus, tr("新建幻灯片"), tint = c.accent)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconAction(PaperIcons.Undo, tr("撤销"), { vm.undo(); save.markDirty() }, enabled = vm.canUndo)
                        IconAction(PaperIcons.Redo, tr("重做"), { vm.redo(); save.markDirty() }, enabled = vm.canRedo)
                        IconAction(PaperIcons.Type, tr("添加文本框"), {
                            val w = (doc.slideWidth * 0.6).toLong(); val h = (doc.slideHeight * 0.14).toLong()
                            val dark = (data.background.color ?: -1).let { luminance(it) < 0.45 }
                            var id = 0
                            change { id = it.addTextBox(vm.current, tr("双击编辑文本"), EBox((doc.slideWidth - w) / 2, (doc.slideHeight - h) / 2, w, h), 24f, if (dark) 0xFFFFFFFF.toInt() else 0xFF1D1D1F.toInt()) }
                            vm.selectedId = id
                        })
                        IconAction(PaperIcons.Shapes, tr("添加形状"), { sheet = "shapes" })
                        IconAction(PaperIcons.Image, tr("添加图片"), { imagePicker.launch("image/*") })
                        IconAction(PaperIcons.Droplet, tr("背景"), { sheet = "background" })
                        IconAction(PaperIcons.Template, tr("主题"), { sheet = "theme" })
                        IconAction(PaperIcons.Copy, tr("复制幻灯片"), { change(true) { vm.current = it.duplicateSlide(vm.current) } })
                    }
                    Spacer(Modifier.height(navInset))
                }
            }
        }
        EditorTopBar(
            title = session.displayName, state = haze, save = save, onBack = { save.requestExit() },
            subtitle = "${vm.current + 1} / ${doc.slideCount}",
            actions = {
                IconAction(PaperIcons.Play, tr("放映"), { presenting = true })
                IconAction(PaperIcons.More, tr("更多"), { sheet = "more" })
            },
        )
    }

    when (sheet) {
        "layout" -> PaperSheet(onDismiss = { sheet = null }, title = tr("新建幻灯片")) {
            listOf(SlideLayout.TITLE to tr("标题幻灯片"), SlideLayout.TITLE_AND_CONTENT to tr("标题和内容"), SlideLayout.TITLE_ONLY to tr("仅标题"), SlideLayout.TWO_OBJ to tr("两栏内容"), SlideLayout.BLANK to tr("空白")).forEach { (l, n) ->
                SheetAction(n, PaperIcons.Presentation) { sheet = null; change(true) { vm.current = it.addSlide(vm.current, l) }; vm.selectedId = null }
            }
        }
        "shapes" -> PaperSheet(onDismiss = { sheet = null }, title = tr("添加形状")) {
            Shapes.forEach { (g, n) ->
                SheetAction(n, PaperIcons.Square) {
                    sheet = null
                    val s = (doc.slideHeight * 0.3).toLong()
                    var id = 0
                    change { id = it.addShape(vm.current, g, EBox((doc.slideWidth - s) / 2, (doc.slideHeight - s) / 2, s, s), 0xFF0071E3.toInt()) }
                    vm.selectedId = id
                }
            }
        }
        "background" -> PaperSheet(onDismiss = { sheet = null }, title = tr("幻灯片背景")) {
            ColorRow(data.background.color) { col -> if (col != null) change { it.setBackground(vm.current, col) } }
            SheetAction(tr("应用到全部幻灯片"), PaperIcons.Layers, enabled = data.background.color != null) {
                val col = data.background.color ?: return@SheetAction
                change { d -> for (i in 0 until d.slideCount) d.setBackground(i, col) }; sheet = null
            }
        }
        "theme" -> PaperSheet(onDismiss = { sheet = null }, title = tr("主题")) {
            Text(tr("主题会修改所有幻灯片的背景色、标题与正文颜色。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BuiltInThemes.forEach { t ->
                    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { change(true) { it.applyTheme(t) }; sheet = null }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(112.dp, 63.dp).clip(RoundedCornerShape(8.dp)).background(Color(t.background)).border(0.6.dp, c.hairline, RoundedCornerShape(8.dp)).padding(10.dp)) {
                            Column {
                                Box(Modifier.width(60.dp).height(7.dp).clip(RoundedCornerShape(2.dp)).background(Color(t.title)))
                                Spacer(Modifier.height(6.dp))
                                Box(Modifier.width(80.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(t.body)))
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.width(30.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(t.accent)))
                            }
                        }
                        Text(t.name, style = PaperType.caption, color = c.text2, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        "format" -> (selected as? SlideElement.Shape)?.let { s -> TextFormatSheet(s, onFormat = { f -> change { it.formatText(vm.current, s.id, f) } }, onDismiss = { sheet = null }) } ?: run { sheet = null }
        "fill" -> (selected as? SlideElement.Shape)?.let { s ->
            PaperSheet(onDismiss = { sheet = null }, title = tr("形状填充")) {
                ColorRow(s.fill, allowNone = true) { col -> change { it.setShapeFill(vm.current, s.id, col) } }
                Spacer(Modifier.height(12.dp))
            }
        } ?: run { sheet = null }
        "more" -> PaperSheet(onDismiss = { sheet = null }) {
            SheetAction(tr("从当前页放映"), PaperIcons.Play) { sheet = null; presenting = true }
            SheetAction(tr("导出为 PDF"), PaperIcons.Pdf) {
                sheet = null
                save.export("pdf", "PDF", onDone = { f -> toaster(ToastMessage(tr("已导出 %s", f.name), tr("打开"), onAction = { nav.open(f) })) }) { out, p -> vm.exportPdf(out, p) }
            }
            SheetAction(tr("另存为…"), PaperIcons.Download) { sheet = null; save.saveAsReason = tr("选择新文件的名称与位置。") }
            SheetAction(tr("分享"), PaperIcons.Share, detail = if (save.dirty) tr("分享已保存的版本") else null) { sheet = null; Sharing.share(context, listOf(session.file)) }
        }
    }

    slideMenu?.let { i ->
        PaperSheet(onDismiss = { slideMenu = null }, title = tr("幻灯片 %s", i + 1)) {
            SheetAction(tr("复制幻灯片"), PaperIcons.Copy) { slideMenu = null; change(true) { vm.current = it.duplicateSlide(i) } }
            SheetAction(tr("向前移动"), PaperIcons.ChevronLeft, enabled = i > 0) { slideMenu = null; change(true) { it.moveSlide(i, i - 1) }; vm.current = i - 1 }
            SheetAction(tr("向后移动"), PaperIcons.ChevronRight, enabled = i < doc.slideCount - 1) { slideMenu = null; change(true) { it.moveSlide(i, i + 1) }; vm.current = i + 1 }
            SheetAction(tr("移到开头"), PaperIcons.ArrowUp, enabled = i > 0) { slideMenu = null; change(true) { it.moveSlide(i, 0) }; vm.current = 0 }
            SheetAction(tr("移到末尾"), PaperIcons.ArrowDown, enabled = i < doc.slideCount - 1) { slideMenu = null; val last = doc.slideCount - 1; change(true) { it.moveSlide(i, last) }; vm.current = last }
            SheetAction(tr("删除幻灯片"), PaperIcons.Trash, destructive = true, enabled = doc.slideCount > 1) { slideMenu = null; confirmDeleteSlide = i }
        }
    }
    confirmDeleteSlide?.let { i ->
        PaperDialog(tr("删除幻灯片 %s？", i + 1), message = tr("保存前可以撤销。"), onDismiss = { confirmDeleteSlide = null }, confirmText = tr("删除"), destructive = true, onConfirm = {
            confirmDeleteSlide = null
            var err: String? = null
            change(true) { err = it.deleteSlide(i) }
            err?.let { toast(it, true) }
            vm.current = vm.current.coerceAtMost(doc.slideCount - 1); vm.selectedId = null
        })
    }
    editingText?.let { s ->
        var text by remember(s.id) { mutableStateOf(s.paragraphs.joinToString("\n") { it.text }) }
        PaperDialog(tr("编辑文字"), onDismiss = { editingText = null }, confirmText = tr("完成"), onConfirm = {
            editingText = null
            change { it.setText(vm.current, s.id, text.split('\n')) }
        }) {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp),
                textStyle = PaperType.body.copy(color = c.text), keyboardOptions = KeyboardOptions.Default,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, cursorColor = c.accent),
            )
            Text(tr("每行为一个段落，段落原有格式会被保留。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

private fun EBox.rect(scale: Float) = android.graphics.RectF(x * scale, y * scale, (x + w) * scale, (y + h) * scale)
private fun EBox.contains(p: Offset, scale: Float) = rect(scale).let { p.x in it.left..it.right && p.y in it.top..it.bottom }
private fun android.graphics.RectF.contains(p: Offset) = p.x in left..right && p.y in top..bottom
private val android.graphics.RectF.width get() = right - left
private val android.graphics.RectF.height get() = bottom - top
private fun luminance(argb: Int): Double {
    val r = (argb shr 16 and 0xFF) / 255.0; val g = (argb shr 8 and 0xFF) / 255.0; val b = (argb and 0xFF) / 255.0
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

@Composable
private fun ColorRow(selected: Int?, allowNone: Boolean = false, onPick: (Int?) -> Unit) {
    val c = Paper.colors
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
        if (allowNone) Box(Modifier.padding(end = 10.dp).size(34.dp).clip(CircleShape).background(c.surface).border(1.dp, c.hairline, CircleShape).clickable { onPick(null) }, contentAlignment = Alignment.Center) {
            Icon(PaperIcons.Close, tr("无填充"), tint = c.text3, modifier = Modifier.size(14.dp))
        }
        Palette.forEach { col ->
            val sel = selected != null && (selected and 0xFFFFFF) == (col and 0xFFFFFF)
            Box(Modifier.padding(end = 10.dp).size(34.dp).clip(CircleShape).background(Color(col)).border(if (sel) 2.5.dp else 1.dp, if (sel) c.accent else c.hairline, CircleShape).clickable { onPick(col) })
        }
    }
}

@Composable
private fun TextFormatSheet(s: SlideElement.Shape, onFormat: (PptxDoc.TextFormat) -> Unit, onDismiss: () -> Unit) {
    val c = Paper.colors
    val firstRun = s.paragraphs.flatMap { it.runs }.firstOrNull()
    val def = s.defaults.firstOrNull()
    var size by remember { mutableStateOf(firstRun?.sizePt ?: def?.sizePt ?: 18f) }
    var bold by remember { mutableStateOf(firstRun?.bold ?: def?.bold ?: false) }
    var italic by remember { mutableStateOf(firstRun?.italic ?: false) }
    var underline by remember { mutableStateOf(firstRun?.underline ?: false) }
    var align by remember { mutableStateOf(s.paragraphs.firstOrNull()?.align ?: def?.align ?: SAlign.LEFT) }
    var anchor by remember { mutableStateOf(s.anchor) }
    PaperSheet(onDismiss = onDismiss, title = tr("文字格式")) {
        Text(tr("格式应用于整个文本框。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp))
        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(PaperIcons.Bold, tr("加粗"), { bold = !bold; onFormat(PptxDoc.TextFormat(bold = bold)) }, active = bold)
            IconAction(PaperIcons.Italic, tr("倾斜"), { italic = !italic; onFormat(PptxDoc.TextFormat(italic = italic)) }, active = italic)
            IconAction(PaperIcons.Underline, tr("下划线"), { underline = !underline; onFormat(PptxDoc.TextFormat(underline = underline)) }, active = underline)
            Spacer(Modifier.weight(1f))
            IconAction(PaperIcons.Minus, tr("减小字号"), { size = (size - 2f).coerceAtLeast(6f); onFormat(PptxDoc.TextFormat(sizePt = size)) })
            Text("${size.roundToInt()} pt", style = PaperType.headline, color = c.text, modifier = Modifier.width(60.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconAction(PaperIcons.Plus, tr("增大字号"), { size = (size + 2f).coerceAtMost(200f); onFormat(PptxDoc.TextFormat(sizePt = size)) })
        }
        Text(tr("颜色"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
        ColorRow(firstRun?.color ?: def?.color) { col -> if (col != null) onFormat(PptxDoc.TextFormat(color = col)) }
        Text(tr("对齐"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp))
        SegmentedControl(listOf(SAlign.LEFT to tr("左"), SAlign.CENTER to tr("居中"), SAlign.RIGHT to tr("右"), SAlign.JUSTIFY to tr("两端")), align, { align = it; onFormat(PptxDoc.TextFormat(align = it)) }, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
        Text(tr("垂直位置"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
        SegmentedControl(listOf(VAnchor.TOP to tr("顶部"), VAnchor.MIDDLE to tr("中部"), VAnchor.BOTTOM to tr("底部")), anchor, { anchor = it; onFormat(PptxDoc.TextFormat(anchor = it)) }, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
        Text(tr("字体"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            listOf("微软雅黑", "黑体", "宋体", "楷体", "等线", "Arial", "Calibri", "Times New Roman").forEach { f ->
                Text(f, style = PaperType.subhead, color = c.text, modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(c.surface2).clickable { onFormat(PptxDoc.TextFormat(font = f)) }.padding(horizontal = 14.dp, vertical = 9.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Suppress("DEPRECATION")
internal fun setImmersive(activity: Activity?, on: Boolean) {
    val window = activity?.window ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val ctl = window.insetsController ?: return
        if (on) { ctl.hide(AWindowInsets.Type.systemBars()); ctl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
        else ctl.show(AWindowInsets.Type.systemBars())
    } else {
        window.decorView.systemUiVisibility = if (on) (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        else View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }
}


