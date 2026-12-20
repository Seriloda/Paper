package com.paper.feature.pdf

import com.paper.core.common.tr
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paper.core.common.DocFormat
import com.paper.core.design.component.ErrorState
import com.paper.core.design.component.GlassBottomBar
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LoadingState
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.ProgressDialog
import com.paper.core.design.component.SearchField
import com.paper.core.design.component.SegmentedControl
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.TextInputDialog
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.component.glassSource
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.pdf.NPoint
import com.paper.core.engine.pdf.NRect
import com.paper.core.engine.pdf.PdfEdit
import com.paper.core.engine.pdf.PdfEngine
import com.paper.core.navigation.DraftRestoreDialog
import com.paper.core.navigation.EditorSaveHost
import com.paper.core.navigation.EditorTopBar
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.NoticeBanner
import com.paper.core.navigation.rememberEditorSaveState
import com.paper.core.storage.PaperServices
import com.paper.core.storage.Sharing
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

@Composable
fun PdfScreen(path: String, sessionId: String?) {
    val vm: PdfViewModel = viewModel(key = "pdf:$path:$sessionId") { PdfViewModel(path, sessionId) }
    val nav = LocalNavigator.current
    val haze = remember { HazeState() }
    val c = Paper.colors
    LaunchedEffect(Unit) { vm.load() }
    when {
        vm.error != null -> Box(Modifier.fillMaxSize().background(c.bg)) {
            EditorTopBar(java.io.File(path).name, haze, null, onBack = { nav.back() }, subtitle = tr("无法打开"))
            ErrorState(tr("无法打开 PDF"), vm.error, modifier = Modifier.padding(top = 120.dp))
        }
        vm.draftFound != null -> Box(Modifier.fillMaxSize().background(c.bg)) {
            DraftRestoreDialog(vm.draftFound!!, onRestore = { vm.resolveDraft(true) }, onDiscard = { vm.resolveDraft(false) })
        }
        vm.needPassword -> Box(Modifier.fillMaxSize().background(c.bg)) {
            EditorTopBar(vm.session?.displayName ?: "PDF", haze, null, onBack = { nav.back() })
            var pw by remember { mutableStateOf("") }
            PaperDialog(tr("此 PDF 受密码保护"), onDismiss = { nav.back() }, confirmText = tr("打开"), confirmEnabled = pw.isNotEmpty(), onConfirm = { vm.submitPassword(pw) }, dismissText = tr("返回"),
                message = tr("密码只在本机用于解密显示，不会被保存或记录。")) {
                com.paper.core.design.component.LabeledField(tr("密码"), pw, { pw = it }, isPassword = true, error = vm.passwordError)
            }
        }
        vm.renderer == null || vm.session == null -> Box(Modifier.fillMaxSize().background(c.bg)) { LoadingState(tr("正在打开 PDF…")) }
        else -> PdfViewer(vm, haze)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PdfViewer(vm: PdfViewModel, haze: HazeState) {
    val session = vm.session!!
    val renderer = vm.renderer!!
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val c = Paper.colors
    val scope = rememberCoroutineScope()
    val settings by PaperServices.get().settings.settings.collectAsState(initial = null)

    val save = rememberEditorSaveState(session, nativeFormat = DocFormat.PDF, convertFormat = DocFormat.PDF) { _, out -> vm.write(out) }
    save.beforeWrite = { vm.prepareWrite() }
    EditorSaveHost(save, onExit = { nav.finishEditor() })
    LaunchedEffect(save.lastSavedAt) { if (save.lastSavedAt != null) vm.onSaved() }
    LaunchedEffect(vm.dirtyTick) { if (vm.dirtyTick > 0) save.markDirty() }
    if (vm.restoredFromDraft) LaunchedEffect(Unit) { save.markDirty() }
    LaunchedEffect(vm.message) { vm.message?.let { (m, err) -> toaster(ToastMessage(m, isError = err)); vm.message = null } }

    var mode by remember { mutableStateOf(ViewMode.CONTINUOUS) }
    var dark by remember { mutableStateOf<Boolean?>(null) }
    val darkOn = dark ?: (settings?.pdfDarkMode == true)
    var zoom by remember { mutableFloatStateOf(1f) }
    var editing by remember { mutableStateOf(false) }
    val tools = remember { ToolState() }
    var sheet by remember { mutableStateOf<String?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var textAt by remember { mutableStateOf<Pair<Int, NPoint>?>(null) }
    var jumpDialog by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }
    var savedSig by remember { mutableStateOf<ByteArray?>(null) }
    val sigFile = remember { File(context.filesDir, "signatures/last.png") }
    LaunchedEffect(Unit) { savedSig = withContext(Dispatchers.IO) { sigFile.takeIf { it.exists() }?.readBytes() } }

    val listState = rememberLazyListState()
    val rowState = rememberLazyListState()
    val currentPage by remember(mode) {
        derivedStateOf {
            when (mode) {
                ViewMode.SINGLE -> rowState.firstVisibleItemIndex
                ViewMode.DOUBLE -> listState.firstVisibleItemIndex * 2
                else -> listState.firstVisibleItemIndex
            }
        }
    }
    fun jump(p: Int) {
        val page = p.coerceIn(0, renderer.count - 1)
        scope.launch {
            when (mode) {
                ViewMode.SINGLE -> rowState.scrollToItem(page)
                ViewMode.DOUBLE -> listState.scrollToItem(page / 2)
                else -> listState.scrollToItem(page)
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error(tr("无法读取图片"))
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
                    if (o.outWidth <= 0) error(tr("不支持的图片格式"))
                    var sample = 1; while (o.outWidth / sample > 1600) sample *= 2
                    val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error(tr("无法解码图片"))
                    ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() to (bmp.height.toFloat() / bmp.width)
                }
            }.onSuccess { tools.placing = it; toaster(ToastMessage(tr("点按页面放置图片"))) }
                .onFailure { toaster(ToastMessage(it.message ?: tr("读取图片失败"), isError = true)) }
        }
    }
    val mergePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val files = withContext(Dispatchers.IO) {
                uris.mapIndexedNotNull { i, u -> runCatching { File(PaperServices.get().tempDir, "merge-${System.nanoTime()}-$i.pdf").also { f -> context.contentResolver.openInputStream(u)!!.use { inp -> f.outputStream().use { inp.copyTo(it) } } } }.getOrNull() }
            }
            vm.op(tr("正在合并…"), tr("已合并 %s 个文件到末尾", files.size), { inF, out, _ -> PdfEngine.merge(listOf(inF) + files, out) })
        }
    }

    fun placeAt(page: Int, at: NPoint) {
        val (png, aspect) = tools.placing ?: return
        val ratio = renderer.ratio(page)
        val w = 0.32f; val h = w * aspect / ratio
        val l = (at.x - w / 2).coerceIn(0f, 1f - w); val t = (at.y - h / 2).coerceIn(0f, (1f - h).coerceAtLeast(0f))
        vm.addEdit(PdfEdit.Image(page, NRect(l, t, l + w, t + h), png))
        tools.placing = null
    }

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val drawing = editing && tools.tool in setOf(Tool.INK, Tool.HIGHLIGHT, Tool.UNDERLINE, Tool.STRIKE)

    Box(Modifier.fillMaxSize().background(if (darkOn) Color(0xFF0B0B0C) else if (c.isDark) Color(0xFF111113) else Color(0xFFE9E9EE))) {
        BoxWithConstraints(
            Modifier.fillMaxSize().glassSource(haze)
                .pointerInput(mode) {
                    // Two-finger pinch zoom (continuous/double); one finger is left to the list.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            if (ev.changes.count { it.pressed } >= 2 && mode != ViewMode.SINGLE) {
                                val z = ev.calculateZoom()
                                if (z != 1f) zoom = (zoom * z).coerceIn(1f, 5f)
                                ev.changes.forEach { it.consume() }
                                @Suppress("UNUSED_VARIABLE") val cen = ev.calculateCentroid()
                            }
                        } while (ev.changes.any { it.pressed })
                    }
                },
        ) {
            val viewportW = maxWidth
            val pageGap = 10.dp
            val contentPad = PaddingValues(top = topInset + 60.dp, bottom = 150.dp)
            when (mode) {
                ViewMode.SINGLE -> {
                    LazyRow(state = rowState, flingBehavior = rememberSnapFlingBehavior(rowState), userScrollEnabled = !drawing, modifier = Modifier.fillMaxSize()) {
                        items(renderer.count, key = { "$it-${vm.gen}" }) { i ->
                            Box(Modifier.fillParentMaxSize().padding(contentPad).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                BoxWithConstraints(contentAlignment = Alignment.Center) {
                                    val ratio = renderer.ratio(i)
                                    val w = minOf(maxWidth, maxHeight / ratio)
                                    PdfPageView(vm, i, w, darkOn, tools, searchOpen, onTapText = { p, at -> textAt = p to at }, onPlace = ::placeAt, onTapPage = { chromeVisible = !chromeVisible },
                                        modifier = Modifier.shadow(3.dp))
                                }
                            }
                        }
                    }
                }
                else -> {
                    val hs = rememberScrollState()
                    val listW = viewportW * zoom
                    Box(Modifier.fillMaxSize().horizontalScroll(hs, enabled = zoom > 1f && !drawing)) {
                        LazyColumn(state = listState, userScrollEnabled = !drawing, modifier = Modifier.width(listW).fillMaxSize(), contentPadding = contentPad, verticalArrangement = Arrangement.spacedBy(pageGap)) {
                            if (mode == ViewMode.CONTINUOUS) {
                                items(renderer.count, key = { "$it-${vm.gen}" }) { i ->
                                    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                                        PdfPageView(vm, i, listW - 20.dp, darkOn, tools, searchOpen, onTapText = { p, at -> textAt = p to at }, onPlace = ::placeAt, onTapPage = { chromeVisible = !chromeVisible }, modifier = Modifier.shadow(3.dp))
                                    }
                                }
                            } else {
                                items((renderer.count + 1) / 2, key = { "$it-${vm.gen}" }) { row ->
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                                        for (i in listOf(row * 2, row * 2 + 1)) if (i < renderer.count) {
                                            PdfPageView(vm, i, (listW - 22.dp) / 2, darkOn, tools, searchOpen, onTapText = { p, at -> textAt = p to at }, onPlace = ::placeAt, onTapPage = { chromeVisible = !chromeVisible }, modifier = Modifier.shadow(3.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Page indicator
        Text("${(currentPage + 1).coerceAtMost(renderer.count)} / ${renderer.count}", style = PaperType.meta, color = Color.White,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).clip(RoundedCornerShape(50)).background(Color(0x99000000)).clickable { jumpDialog = true }.padding(horizontal = 10.dp, vertical = 6.dp))

        if (chromeVisible || editing) {
            EditorTopBar(
                title = session.displayName, state = haze, save = save, onBack = { save.requestExit() },
                subtitle = if (vm.pending.isNotEmpty()) tr("%s 处未保存的批注", vm.pending.size) else null,
                actions = {
                    IconAction(PaperIcons.Search, tr("搜索"), { searchOpen = !searchOpen })
                    IconAction(PaperIcons.More, tr("更多"), { sheet = "more" })
                },
            )
            Box(Modifier.align(Alignment.BottomCenter)) {
                GlassBottomBar(haze, floating = true) {
                    Column {
                        if (!editing) Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                            IconAction(PaperIcons.List, tr("目录"), { vm.loadOutline(); sheet = "toc" })
                            IconAction(PaperIcons.Grid, tr("缩略图"), { sheet = "thumbs" })
                            IconAction(PaperIcons.Eye, tr("阅读设置"), { sheet = "view" })
                            IconAction(PaperIcons.Layers, tr("页面"), { sheet = "pages" })
                            IconAction(PaperIcons.Pen, tr("编辑与批注"), { editing = true; tools.tool = Tool.HIGHLIGHT })
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("完成"), style = PaperType.headline, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { editing = false; tools.tool = Tool.NONE; tools.placing = null }.padding(horizontal = 12.dp, vertical = 10.dp))
                                IconAction(PaperIcons.Undo, tr("撤销"), { vm.undo() }, enabled = vm.canUndo)
                                IconAction(PaperIcons.Highlighter, tr("高亮"), { tools.tool = Tool.HIGHLIGHT }, active = tools.tool == Tool.HIGHLIGHT)
                                IconAction(PaperIcons.Underline, tr("下划线"), { tools.tool = Tool.UNDERLINE }, active = tools.tool == Tool.UNDERLINE)
                                IconAction(PaperIcons.Strike, tr("删除线"), { tools.tool = Tool.STRIKE }, active = tools.tool == Tool.STRIKE)
                                IconAction(PaperIcons.Pen, tr("画笔"), { tools.tool = Tool.INK }, active = tools.tool == Tool.INK)
                                IconAction(PaperIcons.Type, tr("添加文字"), { tools.tool = Tool.TEXT }, active = tools.tool == Tool.TEXT)
                                IconAction(PaperIcons.Square, tr("文本框"), { tools.tool = Tool.TEXTBOX }, active = tools.tool == Tool.TEXTBOX)
                                IconAction(PaperIcons.Signature, tr("签名"), { tools.tool = Tool.SIGNATURE; sheet = "signature" }, active = tools.tool == Tool.SIGNATURE)
                                IconAction(PaperIcons.Image, tr("图片"), { tools.tool = Tool.IMAGE; imagePicker.launch("image/*") }, active = tools.tool == Tool.IMAGE)
                                IconAction(PaperIcons.Droplet, tr("颜色"), { sheet = "colors" })
                                if (vm.fields.isNotEmpty()) IconAction(PaperIcons.Form, tr("填写表单"), { sheet = "form" })
                                IconAction(PaperIcons.Info, tr("编辑说明"), { sheet = "kinds" })
                            }
                            Text(
                                when {
                                    tools.placing != null -> tr("点按页面放置")
                                    tools.tool == Tool.HIGHLIGHT || tools.tool == Tool.UNDERLINE || tools.tool == Tool.STRIKE -> tr("在文字上拖动以标注（批注）· 标注时页面不滚动，点“完成”恢复浏览")
                                    tools.tool == Tool.INK -> tr("手指书写（墨迹批注）· 标注时页面不滚动")
                                    tools.tool == Tool.TEXT || tools.tool == Tool.TEXTBOX -> tr("点按页面位置添加文字（叠加层，不修改原文）")
                                    else -> tr("选择一种工具")
                                },
                                style = PaperType.caption, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                            )
                            if (drawing) Row(Modifier.align(Alignment.CenterHorizontally)) {
                                IconAction(PaperIcons.ChevronUp, tr("上一页"), { jump(currentPage - 1) })
                                IconAction(PaperIcons.ChevronDown, tr("下一页"), { jump(currentPage + 1) })
                            }
                        }
                        Spacer(Modifier.height(navInset))
                    }
                }
            }
        }
        if (searchOpen) Box(Modifier.align(Alignment.TopCenter).padding(top = topInset + 52.dp)) {
            PdfSearchBar(vm, onClose = { searchOpen = false }, onJump = { jump(it) })
        }
        session.locationNote?.let { note -> Box(Modifier.align(Alignment.TopCenter).padding(top = topInset + if (searchOpen) 170.dp else 56.dp)) { if (!searchOpen && chromeVisible) NoticeBanner(note) } }
    }

    vm.busy?.let { ProgressDialog(it) }

    when (sheet) {
        "toc" -> PaperSheet(onDismiss = { sheet = null }, title = tr("目录"), skipPartiallyExpanded = true) {
            val items = vm.outline
            when {
                items == null -> LoadingState(tr("正在读取目录…"), modifier = Modifier.height(160.dp))
                items.isEmpty() -> Text(tr("此 PDF 没有目录（书签）。"), style = PaperType.body, color = c.text2, modifier = Modifier.padding(20.dp))
                else -> LazyColumn(Modifier.heightIn(max = 520.dp)) {
                    items(items) { o ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = o.page >= 0) { sheet = null; jump(o.page) }.padding(start = 20.dp + (o.level * 16).dp, end = 20.dp, top = 12.dp, bottom = 12.dp)) {
                            Text(o.title.ifBlank { tr("（无标题）") }, style = if (o.level == 0) PaperType.headline else PaperType.body, color = c.text, modifier = Modifier.weight(1f), maxLines = 2)
                            if (o.page >= 0) Text("${o.page + 1}", style = PaperType.meta, color = c.text3)
                        }
                    }
                }
            }
        }
        "thumbs" -> PaperSheet(onDismiss = { sheet = null }, title = tr("缩略图"), skipPartiallyExpanded = true) {
            LazyVerticalGrid(GridCells.Adaptive(100.dp), Modifier.heightIn(max = 560.dp).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(List(renderer.count) { it }) { i ->
                    var bmp by remember(vm.gen, i) { mutableStateOf(renderer.cached(i, 200)?.asImageBitmap()) }
                    LaunchedEffect(vm.gen, i) { if (bmp == null) bmp = renderer.render(i, 200)?.asImageBitmap() }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { sheet = null; jump(i) }) {
                        Box(Modifier.fillMaxWidth().height(100.dp * renderer.ratio(i)).clip(RoundedCornerShape(6.dp)).background(Color.White)) {
                            bmp?.let { Image(it, null, Modifier.fillMaxSize(), colorFilter = if (darkOn) InvertFilter else null) }
                        }
                        Text("${i + 1}", style = PaperType.caption, color = if (i == currentPage) c.accentLink else c.text3)
                    }
                }
            }
        }
        "view" -> PaperSheet(onDismiss = { sheet = null }, title = tr("阅读设置")) {
            Text(tr("页面布局"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, bottom = 4.dp))
            SegmentedControl(listOf(ViewMode.CONTINUOUS to tr("连续滚动"), ViewMode.SINGLE to tr("单页"), ViewMode.DOUBLE to tr("双页")), mode, { val p = currentPage; mode = it; zoom = 1f; scope.launch { kotlinx.coroutines.delay(50); jump(p) } }, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
            SheetAction(if (darkOn) tr("关闭夜间模式") else tr("夜间模式（反色显示）"), PaperIcons.Moon) { dark = !darkOn }
            SheetAction(tr("缩放 %s%% · 重置", (zoom * 100).toInt()), PaperIcons.ZoomIn, enabled = zoom != 1f) { zoom = 1f }
            SheetAction(tr("跳转到页…"), PaperIcons.ArrowDown) { sheet = null; jumpDialog = true }
            Text(tr("双指捏合可缩放（连续/双页模式）。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
        "pages" -> PaperSheet(onDismiss = { sheet = null }, title = tr("页面")) {
            SheetAction(tr("页面管理（旋转/删除/重排/提取）"), PaperIcons.Grid) { sheet = "manager" }
            SheetAction(tr("向右旋转当前页"), PaperIcons.Rotate) { sheet = null; val p = currentPage; vm.op(tr("正在旋转…"), null, { i, o, pw -> PdfEngine.rotate(i, o, listOf(p), 90, pw) }) }
            SheetAction(tr("在当前页后插入空白页"), PaperIcons.FilePlus) { sheet = null; val p = currentPage; vm.op(tr("正在插入…"), tr("已插入空白页"), { i, o, pw -> PdfEngine.insertBlank(i, o, p, pw) }) }
            SheetAction(tr("删除当前页"), PaperIcons.Trash, destructive = true, enabled = renderer.count > 1) { sheet = "confirmDelete" }
            SheetAction(tr("合并其他 PDF…"), PaperIcons.Merge, detail = tr("追加到末尾"), enabled = vm.password == null) { sheet = null; mergePicker.launch(arrayOf("application/pdf")) }
            SheetAction(tr("拆分…"), PaperIcons.Split) { sheet = "split" }
            SheetAction(tr("压缩…"), PaperIcons.Compress) { sheet = "compress" }
            SheetAction(tr("添加文字水印…"), PaperIcons.Droplet) { sheet = "watermark" }
            if (vm.password == null) SheetAction(tr("设置打开密码…"), PaperIcons.Lock) { sheet = "protect" }
            else SheetAction(tr("移除密码"), PaperIcons.Lock) {
                sheet = null
                val pw = vm.password ?: return@SheetAction
                vm.op(tr("正在移除密码…"), tr("已移除密码（保存后生效）"), { i, o, _ -> PdfEngine.removePassword(i, o, pw) }, after = { vm.setPasswordAfterProtect(null) })
            }
        }
        "confirmDelete" -> PaperDialog(tr("删除第 %s 页？", currentPage + 1), message = tr("保存前可以撤销。"), onDismiss = { sheet = null }, confirmText = tr("删除"), destructive = true, onConfirm = {
            sheet = null; val p = currentPage
            vm.op(tr("正在删除…"), tr("已删除第 %s 页", p + 1), { i, o, pw -> PdfEngine.delete(i, o, listOf(p), pw) })
        })
        "manager" -> PageManagerSheet(vm, onDismiss = { sheet = null },
            onRotate = { pages, deg -> vm.op(tr("正在旋转…"), null, { i, o, pw -> PdfEngine.rotate(i, o, pages, deg, pw) }) },
            onDelete = { pages -> sheet = null; vm.op(tr("正在删除…"), tr("已删除 %s 页", pages.size), { i, o, pw -> PdfEngine.delete(i, o, pages, pw) }) },
            onExtract = { pages ->
                sheet = null // the result message is shown on the viewer, which the sheet would cover
                vm.export(tr("正在提取…")) { i, pw ->
                    val dir = session.defaultSaveDir.also { it.mkdirs() }
                    val f = uniqueFile(dir, tr("%s-摘录", session.baseName), "pdf")
                    PdfEngine.extract(i, f, pages, pw)
                    PaperServices.get().files.scan(f)
                    tr("已提取 %s 页到 %s/%s", pages.size, dir.name, f.name)
                }
            },
            onMove = { from, to ->
                val order = (0 until renderer.count).toMutableList().apply { add(to, removeAt(from)) }
                vm.op(tr("正在移动…"), null, { i, o, pw -> PdfEngine.reorder(i, o, order, pw) })
            },
            onJump = { sheet = null; jump(it) })
        "split" -> SplitDialog(renderer.count, onDismiss = { sheet = null }) { ranges ->
            sheet = null
            vm.export(tr("正在拆分…")) { i, pw ->
                val dir = session.defaultSaveDir.also { it.mkdirs() }
                val files = PdfEngine.split(i, dir, session.baseName, ranges, pw)
                files.forEach { PaperServices.get().files.scan(it) }
                tr("已拆分为 %s 个文件，保存在 %s", files.size, dir.name)
            }
        }
        "compress" -> CompressSheet(vm.currentFile()?.length() ?: 0L, onDismiss = { sheet = null }) { q, px ->
            sheet = null
            val before = vm.currentFile()?.length() ?: 0L
            vm.op(tr("正在压缩…"), null, { i, o, pw -> PdfEngine.compress(i, o, q, px, pw) }, after = {
                val after = vm.currentFile()?.length() ?: 0L
                vm.message = (if (after < before) tr("已压缩：%s → %s", com.paper.core.common.Fmt.size(before), com.paper.core.common.Fmt.size(after)) else tr("文件已经很小，压缩未能进一步减小体积")) to false
            })
        }
        "watermark" -> WatermarkDialog(onDismiss = { sheet = null }) { t, col, op ->
            sheet = null
            vm.op(tr("正在添加水印…"), tr("已添加水印"), { i, o, pw -> PdfEngine.watermark(i, o, t, col, op, pw) })
        }
        "protect" -> PasswordDialog(onDismiss = { sheet = null }) { pw ->
            sheet = null
            vm.op(tr("正在加密…"), tr("已设置密码（保存后生效）"), { i, o, _ -> PdfEngine.protect(i, o, pw, pw) }, after = { vm.setPasswordAfterProtect(pw) })
        }
        "form" -> FormSheet(vm.fields, onDismiss = { sheet = null }) { values ->
            sheet = null
            vm.op(tr("正在写入表单…"), tr("表单已填写"), { i, o, pw -> PdfEngine.fillForm(i, o, values, pw) })
        }
        "kinds" -> EditKindsSheet(onDismiss = { sheet = null })
        "colors" -> PaperSheet(onDismiss = { sheet = null }, title = tr("颜色与粗细")) {
            Text(tr("高亮颜色"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp))
            ColorDots(MarkColors, tools.color) { tools.color = it }
            Text(tr("画笔 / 下划线 / 删除线颜色"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
            ColorDots(InkColors, tools.inkColor) { tools.inkColor = it }
            Text(tr("画笔粗细"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) { listOf(1f to tr("细"), 2.5f to tr("中"), 5f to tr("粗")).forEach { (w, n) -> PChip(n, tools.inkWidth == w) { tools.inkWidth = w } } }
            Spacer(Modifier.height(12.dp))
        }
        "signature" -> SignaturePad(
            saved = savedSig?.let { b -> remember(b) { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } },
            onUseSaved = {
                val b = savedSig ?: return@SignaturePad
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(b, 0, b.size, o)
                tools.placing = b to (o.outHeight.toFloat() / o.outWidth.coerceAtLeast(1)); sheet = null
                toaster(ToastMessage(tr("点按页面放置签名")))
            },
            onDismiss = { sheet = null; if (tools.placing == null) tools.tool = Tool.HIGHLIGHT },
        ) { png, aspect ->
            tools.placing = png to aspect; sheet = null; savedSig = png
            scope.launch(Dispatchers.IO) { runCatching { sigFile.parentFile?.mkdirs(); sigFile.writeBytes(png) } }
            toaster(ToastMessage(tr("点按页面放置签名")))
        }
        "more" -> PaperSheet(onDismiss = { sheet = null }) {
            SheetAction(tr("另存为…"), PaperIcons.Download) { sheet = null; save.saveAsReason = tr("保存为新的 PDF 文件。") }
            SheetAction(tr("分享"), PaperIcons.Share, detail = if (save.dirty) tr("分享已保存的版本") else null) { sheet = null; Sharing.share(context, listOf(session.file)) }
            SheetAction(tr("编辑说明"), PaperIcons.Info) { sheet = "kinds" }
            SheetAction(tr("文档信息"), PaperIcons.FileText, detail = tr("%s 页 · %s", renderer.count, com.paper.core.common.Fmt.size(session.file.length())) + if (vm.password != null) tr(" · 已加密") else "") {}
        }
    }

    textAt?.let { (page, at) ->
        TextOverlayDialog(boxed = tools.tool == Tool.TEXTBOX, onDismiss = { textAt = null }) { t ->
            textAt = null
            vm.addEdit(PdfEdit.Text(page, at, t.text, t.size, t.color, t.boxed))
        }
    }
    if (jumpDialog) TextInputDialog(tr("跳转到页"), initial = "${currentPage + 1}", label = tr("页码（1-%s）", renderer.count), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        validate = { v -> v.toIntOrNull()?.takeIf { it in 1..renderer.count }?.let { null } ?: tr("请输入 1 到 %s 之间的页码", renderer.count) },
        onDismiss = { jumpDialog = false }, onConfirm = { v -> jumpDialog = false; jump(v.toInt() - 1) })
    @Suppress("UNUSED_VARIABLE") val u = density
}

/** Same naming as everywhere else in Paper ("name 2.pdf", like Files on iOS). */
private fun uniqueFile(dir: File, base: String, ext: String): File = com.paper.core.storage.PaperServices.get().files.uniqueFile(dir, "$base.$ext")

@Composable
private fun PdfSearchBar(vm: PdfViewModel, onClose: () -> Unit, onJump: (Int) -> Unit) {
    val c = Paper.colors
    var q by remember { mutableStateOf("") }
    var index by remember { mutableStateOf(0) }
    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth().then(com.paper.core.design.component.floatingPanel()).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SearchField(q, { q = it }, Modifier.weight(1f), placeholder = tr("在文档中搜索"), onSearch = { index = 0; vm.search(q) }, autoFocus = true)
            val n = vm.hits.size
            Text(if (vm.searching != null) "…" else if (n == 0) "" else "${index + 1}/$n", style = PaperType.meta, color = c.text3, modifier = Modifier.padding(horizontal = 6.dp))
            IconAction(PaperIcons.ChevronUp, tr("上一个"), { if (n > 0) { index = (index - 1 + n) % n; onJump(vm.hits[index].page) } }, enabled = n > 0)
            IconAction(PaperIcons.ChevronDown, tr("下一个"), { if (n > 0) { index = (index + 1) % n; onJump(vm.hits[index].page) } }, enabled = n > 0)
            IconAction(PaperIcons.Close, tr("关闭搜索"), onClose)
        }
        vm.searching?.let { Text(it, style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 8.dp, top = 4.dp)) }
        if (vm.searching == null && vm.hits.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 180.dp)) {
            items(vm.hits.size) { i ->
                val h = vm.hits[i]
                Row(Modifier.fillMaxWidth().clickable { index = i; onJump(h.page) }.padding(horizontal = 8.dp, vertical = 8.dp)) {
                    Text(tr("第 %s 页", h.page + 1), style = PaperType.meta, color = c.accentLink, modifier = Modifier.width(64.dp))
                    Text(h.context.replace('\n', ' '), style = PaperType.subhead, color = if (i == index) c.text else c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (vm.searching == null && q.isNotBlank() && vm.hits.isEmpty()) Text(tr("按键盘上的搜索键开始搜索。扫描件（图片）中的文字无法搜索。"), style = PaperType.caption, color = c.text4, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
    }
}
