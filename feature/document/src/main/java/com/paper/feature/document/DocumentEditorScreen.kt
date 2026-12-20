package com.paper.feature.document

import com.paper.core.common.tr
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.Editable
import android.text.Spanned
import android.text.TextWatcher
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paper.core.common.DocFormat
import com.paper.core.design.component.ErrorState
import com.paper.core.design.component.GlassBottomBar
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LoadingState
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.SearchField
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.component.glassSource
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.word.Block
import com.paper.core.engine.word.ListType
import com.paper.core.engine.word.PBold
import com.paper.core.engine.word.PColor
import com.paper.core.engine.word.PFont
import com.paper.core.engine.word.PItalic
import com.paper.core.engine.word.PSize
import com.paper.core.engine.word.PStrike
import com.paper.core.engine.word.PUnderline
import com.paper.core.engine.word.WordDocument
import com.paper.core.engine.word.WordIO
import com.paper.core.engine.word.WordPdfExporter
import com.paper.core.navigation.DraftRestoreDialog
import com.paper.core.navigation.EditorSaveHost
import com.paper.core.navigation.EditorTopBar
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.NoticeBanner
import com.paper.core.navigation.rememberEditorSaveState
import com.paper.core.storage.Sharing
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DocumentEditorScreen(path: String, sessionId: String?, isNew: Boolean) {
    val vm: DocumentViewModel = viewModel(key = "doc:$path:$sessionId") { DocumentViewModel(path, sessionId) }
    val nav = LocalNavigator.current
    val density = LocalDensity.current
    var zoom by remember { mutableFloatStateOf(1f) }
    val pxPerPt = density.density * 1.3333f * zoom
    LaunchedEffect(Unit) { vm.load(pxPerPt) }
    val haze = remember { HazeState() }
    val c = Paper.colors

    val s = vm.session
    when {
        vm.error != null -> Box(Modifier.fillMaxSize().background(c.bg)) {
            EditorTopBar(java.io.File(path).name, haze, null, onBack = { nav.back() }, subtitle = tr("无法打开"))
            ErrorState(tr("无法打开文档"), vm.error, modifier = Modifier.padding(top = 120.dp))
        }
        vm.draftFound != null -> Box(Modifier.fillMaxSize().background(c.bg)) {
            DraftRestoreDialog(vm.draftFound!!, onRestore = { vm.resolveDraft(true) }, onDiscard = { vm.resolveDraft(false) })
        }
        s == null || vm.loading -> Box(Modifier.fillMaxSize().background(c.bg)) { LoadingState(tr("正在打开文档…")) }
        else -> Editor(vm, haze, isNew, zoom) { z -> zoom = z; vm.rescale(density.density * 1.3333f * z) }
    }
}

@Composable
private fun Editor(vm: DocumentViewModel, haze: HazeState, isNew: Boolean, zoom: Float, onZoom: (Float) -> Unit) {
    val session = vm.session!!
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val c = Paper.colors
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val plainText = vm.format == DocFormat.TXT

    val editors = remember { mutableMapOf<Long, RichEditText>() }
    var focusedId by remember { mutableStateOf<Long?>(null) }
    var sel by remember { mutableStateOf(0 to 0) }
    var look by remember { mutableStateOf(SelectionLook()) }
    var selVersion by remember { mutableIntStateOf(0) }
    val pending = remember { mutableListOf<Pair<CharFormat, Boolean>>() }
    var typingTick by remember { mutableIntStateOf(0) }
    var selectedBlock by remember { mutableStateOf<Long?>(null) }
    var tableFocus by remember { mutableStateOf<Triple<Long, Int, Int>?>(null) }
    val sectionTop = remember { mutableMapOf<Long, Float>() }

    val save = rememberEditorSaveState(
        session = session,
        nativeFormat = session.format.takeIf { it in WordIO.writable },
        convertFormat = DocFormat.DOCX,
    ) { fmt, out -> vm.write(vm.pendingModel ?: error(tr("内部错误：没有可保存的快照")), fmt, out) }
    save.beforeWrite = { vm.pendingModel = vm.buildModel() }
    EditorSaveHost(save, onExit = { nav.finishEditor() })
    if (vm.restoredFromDraft) LaunchedEffect(Unit) { save.markDirty() }

    var sheet by remember { mutableStateOf<String?>(null) }
    var finding by remember { mutableStateOf(false) }
    var linkDialog by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<Long?>(null) }

    fun current(): RichEditText? = focusedId?.let { editors[it] } ?: editors[vm.sections.lastOrNull { it is Section.Text }?.id]

    fun refreshLook() {
        val e = current() ?: return
        val t = e.text ?: return
        val a = e.selectionStart.coerceAtLeast(0); val b = e.selectionEnd.coerceAtLeast(a)
        val probeS = if (a == b) (a - 1).coerceAtLeast(0) else a
        val probeE = if (a == b) a.coerceAtLeast(probeS + if (t.isEmpty()) 0 else 1).coerceAtMost(t.length) else b
        fun <T> top(cls: Class<T>): T? = t.getSpans(probeS, probeE, cls).filter { t.getSpanStart(it) <= probeS && t.getSpanEnd(it) >= probeE }.maxByOrNull { t.getSpanStart(it) }
        val para = DocEditing.paraSpanAt(t, DocEditing.paragraphsIn(t, a, a).first().first)?.style ?: look.para
        var l = SelectionLook(
            bold = DocEditing.covered(t, probeS, probeE, PBold::class.java), italic = DocEditing.covered(t, probeS, probeE, PItalic::class.java),
            underline = DocEditing.covered(t, probeS, probeE, PUnderline::class.java), strike = DocEditing.covered(t, probeS, probeE, PStrike::class.java),
            sizePt = top(PSize::class.java)?.pt ?: para.baseSizePt, font = top(PFont::class.java)?.name, color = top(PColor::class.java)?.argb, para = para,
        )
        // Pending (typing) formats override what's under the cursor.
        for ((f, on) in pending) l = when (f) {
            CharFormat.Bold -> l.copy(bold = on); CharFormat.Italic -> l.copy(italic = on); CharFormat.Underline -> l.copy(underline = on); CharFormat.Strike -> l.copy(strike = on)
            is CharFormat.Size -> l.copy(sizePt = f.pt); is CharFormat.Color -> l.copy(color = f.argb); is CharFormat.Font -> l.copy(font = f.name); else -> l
        }
        look = l
    }

    /** Applies a character format to the selection, or arms it for the next typed text. */
    fun format(f: CharFormat) {
        val e = current() ?: return
        val t = e.text ?: return
        val a = e.selectionStart; val b = e.selectionEnd
        if (a < 0) return
        if (a == b) {
            val currentOn = when (f) { CharFormat.Bold -> look.bold; CharFormat.Italic -> look.italic; CharFormat.Underline -> look.underline; CharFormat.Strike -> look.strike; else -> false }
            pending.removeAll { it.first::class == f::class }
            pending += f to !currentOn
        } else {
            vm.checkpoint()
            DocEditing.apply(t, a, b, f, vm.pxPerPt)
            save.markDirty()
            vm.checkpoint()
        }
        refreshLook()
    }

    fun paragraph(op: (Editable, Int, Int) -> Unit) {
        val e = current() ?: return
        val t = e.text ?: return
        vm.checkpoint()
        op(t, e.selectionStart.coerceAtLeast(0), e.selectionEnd.coerceAtLeast(0))
        e.requestLayout(); e.invalidate()
        save.markDirty(); vm.checkpoint(); refreshLook()
    }

    fun insertAtCursor(block: Block) {
        val e = current()
        val idx = vm.sections.indexOfFirst { it.id == e?.sectionId }.let { if (it < 0) vm.sections.lastIndex else it }
        vm.insertBlock(idx, e?.selectionEnd ?: 0, block)
        save.markDirty()
    }

    fun insertText(text: String) {
        val e = current() ?: return
        val t = e.text ?: return
        val a = e.selectionStart.coerceAtLeast(0); val b = e.selectionEnd.coerceAtLeast(a)
        vm.checkpoint(); t.replace(a, b, text); save.markDirty()
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val r = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error(tr("无法读取图片"))
                    if (raw.size > 25 * 1024 * 1024) error(tr("图片过大（超过 25 MB）"))
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
                    if (o.outWidth <= 0) error(tr("不支持的图片格式"))
                    val isJpeg = raw.size > 2 && raw[0] == 0xFF.toByte() && raw[1] == 0xD8.toByte()
                    val isPng = raw.size > 4 && raw[0] == 0x89.toByte() && raw[1] == 'P'.code.toByte()
                    val (bytes, mime) = if (isJpeg) raw to "image/jpeg" else if (isPng) raw to "image/png" else {
                        // WebP/HEIC/GIF → PNG so Word can display it.
                        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: error(tr("无法解码图片"))
                        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() to "image/png"
                    }
                    val contentW = vm.page.widthPt - vm.page.marginLeftPt - vm.page.marginRightPt
                    val wPt = minOf(contentW, o.outWidth * 0.75f)
                    Block.Image(bytes, mime, wPt, wPt * o.outHeight / o.outWidth)
                }
            }
            r.onSuccess { insertAtCursor(it) }.onFailure { toaster(ToastMessage(it.message ?: tr("插入失败"), isError = true)) }
        }
    }

    // Coalesce typing into undo checkpoints (0.8 s pause).
    LaunchedEffect(typingTick) { if (typingTick > 0) { delay(800); vm.typingCheckpoint() } }

    // Keep the caret visible above keyboard + toolbar.
    val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    LaunchedEffect(selVersion, imeBottom) {
        // Only follow a caret the user placed (or a find hit); never scroll on open.
        val e = focusedId?.let { editors[it] } ?: return@LaunchedEffect
        if (!e.hasFocus() && selVersion == 0) return@LaunchedEffect
        val layout = e.layout ?: return@LaunchedEffect
        val top = sectionTop[e.sectionId] ?: return@LaunchedEffect
        val line = layout.getLineForOffset(e.selectionEnd.coerceAtLeast(0))
        val caretTop = top + layout.getLineTop(line)
        val caretBottom = top + layout.getLineBottom(line)
        val viewTop = with(density) { (topInset + 60.dp).toPx() }
        val rootH = context.resources.displayMetrics.heightPixels.toFloat()
        val viewBottom = rootH - with(density) { (imeBottom + 120.dp).toPx() }
        if (caretBottom > viewBottom) scroll.animateScrollBy(caretBottom - viewBottom)
        else if (caretTop < viewTop) scroll.animateScrollBy(caretTop - viewTop)
    }

    val textColorInt = 0xFF1D1D1F.toInt()
    val highlightInt = c.accentSoft.toArgb()

    Box(Modifier.fillMaxSize().background(if (c.isDark) Color(0xFF111113) else Color(0xFFE9E9EE))) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val pageW = maxWidth - 20.dp
            val marginH = (pageW * (vm.page.marginLeftPt / vm.page.widthPt)).coerceIn(14.dp, 40.dp)
            Column(
                Modifier.fillMaxSize().glassSource(haze).verticalScroll(scroll)
                    .padding(top = topInset + 52.dp + 8.dp, bottom = 140.dp).imePadding(),
            ) {
                val banners = buildList {
                    session.locationNote?.let { add(it) }
                    if (save.nativeFormat == null) add(tr("%s 格式将另存为 DOCX 副本，原文件不会被修改", session.format.label))
                    if (plainText) add(tr("纯文本文件不保存字体与段落格式"))
                    addAll(vm.notes)
                }
                banners.forEach { NoticeBanner(it) }
                // The sheet is always whole pages of the chosen paper size: a new document opens on a
                // full blank page, and the sheet grows a page at a time as the text runs past one.
                // Where one page ends a dashed line and the next page number show in the margin.
                val pageH = pageW * (vm.page.heightPt / vm.page.widthPt)
                val pageHPx = with(density) { pageH.toPx() }
                var naturalPx by remember { mutableIntStateOf(0) }
                val pages = maxOf(1, kotlin.math.ceil(naturalPx / pageHPx.coerceAtLeast(1f)).toInt())
                val marginV = (pageH * (vm.page.marginTopPt / vm.page.heightPt)).coerceIn(20.dp, 56.dp)
                val pageLine = Color(0xFFC7C7CC)
                val pageLabel = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8E8E93.toInt(); textAlign = android.graphics.Paint.Align.RIGHT } }
                Box(
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth()
                        .heightIn(min = pageH * pages)
                        .shadow(2.dp, RoundedCornerShape(4.dp)).background(Color.White)
                        .drawBehind {
                            val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
                            pageLabel.textSize = 10.dp.toPx()
                            for (k in 1 until pages) {
                                val y = pageHPx * k
                                drawLine(pageLine, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                                drawContext.canvas.nativeCanvas.drawText(tr("第 %s 页", k + 1), size.width - 8.dp.toPx(), y + 14.dp.toPx(), pageLabel)
                            }
                        }
                        // A tap on the blank part of the page puts the cursor at the end of the text.
                        .pointerInput(vm.generation) {
                            detectTapGestures {
                                val last = vm.sections.lastOrNull { it is Section.Text } ?: return@detectTapGestures
                                val et = editors[last.id] ?: return@detectTapGestures
                                et.requestFocus()
                                et.setSelection(et.text?.length ?: 0)
                                (context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, 0)
                            }
                        },
                ) {
                Column(
                    Modifier.fillMaxWidth().onSizeChanged { naturalPx = it.height }
                        .padding(horizontal = marginH, vertical = marginV),
                ) {
                    vm.sections.forEach { sec ->
                        key(sec.id, vm.generation) {
                            when (sec) {
                                is Section.Text -> AndroidView(
                                    factory = { ctx ->
                                        lateinit var self: RichEditText
                                        var inserted: IntRange? = null
                                        var structural = false
                                        var guard = false
                                        val watcher = object : TextWatcher {
                                            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                                                if (count > 0 && s.subSequence(start, start + count).contains('\n')) structural = true
                                            }
                                            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                                                inserted = if (count > 0) start until start + count else null
                                                if (count > 0 && s.subSequence(start, start + count).contains('\n')) structural = true
                                            }
                                            override fun afterTextChanged(ed: Editable) {
                                                if (guard) return
                                                guard = true
                                                try {
                                                    val ins = inserted
                                                    if (ins != null && pending.isNotEmpty()) {
                                                        for ((f, on) in pending) {
                                                            val cls = when (f) { CharFormat.Bold -> PBold::class.java; CharFormat.Italic -> PItalic::class.java; CharFormat.Underline -> PUnderline::class.java; CharFormat.Strike -> PStrike::class.java; else -> null }
                                                            if (cls != null) { val has = DocEditing.covered(ed, ins.first, ins.last + 1, cls); if (has != on) DocEditing.apply(ed, ins.first, ins.last + 1, f, vm.pxPerPt) }
                                                            else DocEditing.apply(ed, ins.first, ins.last + 1, f, vm.pxPerPt)
                                                        }
                                                    }
                                                    // Typing into an empty paragraph: its zero-length style span is pushed past the new
                                                    // text, so re-attach it to the paragraph (else a list or style set there is lost).
                                                    if (!structural && ins != null) {
                                                        val at = ins.last + 1
                                                        if (ed.getSpans(at, at, com.paper.core.engine.word.PPara::class.java).any { ed.getSpanStart(it) == ed.getSpanEnd(it) }) structural = true
                                                    }
                                                    if (structural) {
                                                        DocEditing.normalize(ed)
                                                        // Enter on an empty list item ends the list (Word behaviour).
                                                        if (ins != null && ins.first == ins.last && ed[ins.first] == '\n') {
                                                            val prevPara = DocEditing.paragraphsIn(ed, ins.first, ins.first).first()
                                                            val st = DocEditing.paraSpanAt(ed, prevPara.first)?.style
                                                            if (st != null && st.list != ListType.NONE && prevPara.last == prevPara.first) {
                                                                ed.delete(ins.first, ins.first + 1)
                                                                DocEditing.updateParagraphs(ed, prevPara.first, prevPara.first) { it.copy(list = ListType.NONE) }
                                                            } else if (st != null && st.heading > 0 && (ins.first + 1 >= ed.length || ed[ins.first + 1] == '\n')) {
                                                                // Enter at the end of a heading starts a body paragraph (Word behaviour).
                                                                DocEditing.startBodyParagraph(ed, ins.first, vm.defaultSize, vm.pxPerPt)
                                                            }
                                                        }
                                                        self.requestLayout()
                                                    }
                                                } finally { guard = false; structural = false; inserted = null }
                                                save.markDirty()
                                                typingTick++
                                            }
                                        }
                                        createEditor(ctx, sec, vm.pxPerPt, vm.defaultSize, textColorInt, highlightInt, true,
                                            onSelection = { et, a, b ->
                                                if (et.hasFocus()) { focusedId = et.sectionId; sel = a to b }
                                                if (et.hasFocus()) { if (pending.isNotEmpty() && a != b) pending.clear(); refreshLook(); selVersion++ }
                                            }, watcher = watcher,
                                        ).also { et ->
                                            self = et
                                            et.setOnFocusChangeListener { v, has -> if (has) { focusedId = (v as RichEditText).sectionId; selectedBlock = null; refreshLook() } }
                                            editors[sec.id] = et
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().onGloballyPositioned { sectionTop[sec.id] = it.positionInRoot().y },
                                    onRelease = { editors.remove(sec.id) },
                                )
                                is Section.Table -> Column {
                                    TableSection(sec, vm.pxPerPt, !plainText, maxWidth = pageW - marginH * 2, defaultSizePt = vm.defaultSize, textWidthPt = vm.page.widthPt - vm.page.marginLeftPt - vm.page.marginRightPt, onCell = { r, ci, v -> vm.setTableCell(sec.id, r, ci, v); save.markDirty(); typingTick++ }, onFocus = { r, ci -> tableFocus = Triple(sec.id, r, ci); focusedId = null; selectedBlock = null })
                                    if (tableFocus?.first == sec.id && sec.block.editable && !sec.block.merged) {
                                        val (_, r, ci) = tableFocus!!
                                        BlockToolbar(listOf(
                                            Triple(PaperIcons.Plus, tr("下方插入行"), { vm.tableEdit(sec.id, "addRow", r); save.markDirty() }),
                                            Triple(PaperIcons.Minus, tr("删除行"), { vm.tableEdit(sec.id, "delRow", r); save.markDirty() }),
                                            Triple(PaperIcons.Columns, tr("右侧插入列"), { vm.tableEdit(sec.id, "addCol", ci); save.markDirty() }),
                                            Triple(PaperIcons.Close, tr("删除列"), { vm.tableEdit(sec.id, "delCol", ci); save.markDirty() }),
                                            Triple(PaperIcons.Trash, tr("删除表格"), { confirmRemove = sec.id }),
                                        ))
                                    }
                                }
                                is Section.Image -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    ImageSection(sec, vm.pxPerPt, pageW - marginH * 2, selectedBlock == sec.id) { selectedBlock = if (selectedBlock == sec.id) null else sec.id; focusedId = null }
                                    if (selectedBlock == sec.id) BlockToolbar(listOf(
                                        Triple(PaperIcons.Minus, tr("缩小"), { vm.replaceImage(sec.id, sec.block.copy(widthPt = sec.block.widthPt * 0.85f, heightPt = sec.block.heightPt * 0.85f)); save.markDirty() }),
                                        Triple(PaperIcons.Plus, tr("放大"), {
                                            val maxW = vm.page.widthPt - vm.page.marginLeftPt - vm.page.marginRightPt
                                            val f = minOf(1.15f, maxW / sec.block.widthPt)
                                            vm.replaceImage(sec.id, sec.block.copy(widthPt = sec.block.widthPt * f, heightPt = sec.block.heightPt * f)); save.markDirty()
                                        }),
                                        Triple(PaperIcons.AlignLeft, tr("左对齐"), { vm.replaceImage(sec.id, sec.block.copy(align = com.paper.core.engine.word.Align.LEFT)); save.markDirty() }),
                                        Triple(PaperIcons.AlignCenter, tr("居中"), { vm.replaceImage(sec.id, sec.block.copy(align = com.paper.core.engine.word.Align.CENTER)); save.markDirty() }),
                                        Triple(PaperIcons.AlignRight, tr("右对齐"), { vm.replaceImage(sec.id, sec.block.copy(align = com.paper.core.engine.word.Align.RIGHT)); save.markDirty() }),
                                        Triple(PaperIcons.Trash, tr("删除图片"), { vm.removeSection(sec.id); selectedBlock = null; save.markDirty() }),
                                    ))
                                }
                                is Section.Break -> BreakSection { selectedBlock = sec.id; confirmRemove = sec.id }
                                is Section.Locked -> LockedSection(sec) { confirmRemove = sec.id }
                            }
                        }
                    }
                }
                }
                var words by remember(vm.generation) { mutableStateOf(countWords(vm)) }
                // Recount shortly after typing pauses (also covers pasted text and IME commits).
                LaunchedEffect(vm.generation, typingTick) { kotlinx.coroutines.delay(400); words = countWords(vm) }
                Text(tr("%s 字 · %s · %s%%", words[0], vm.page.let { if (it.landscape) tr("横向") else tr("纵向") }, (zoom * 100).toInt()), style = PaperType.caption, color = c.text3,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp))
            }
        }

        EditorTopBar(
            title = session.displayName, state = haze, save = save, onBack = { save.requestExit() },
            actions = {
                IconAction(PaperIcons.Search, tr("查找与替换"), { finding = !finding })
                IconAction(PaperIcons.More, tr("更多"), { sheet = "more" })
            },
        )

        if (finding) Box(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(top = 52.dp)) {
            FindBar(vm, editors, onClose = { finding = false; vm.sections.filterIsInstance<Section.Text>().forEach { DocEditing.clearMarks(it.editable) } },
                onReplace = { save.markDirty() }, onJump = { id, at -> focusedId = id; selVersion++ })
        }

        // Bottom formatting toolbar (glass), rides above the keyboard.
        Box(Modifier.align(Alignment.BottomCenter).imePadding()) {
            GlassBottomBar(haze, floating = true) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(PaperIcons.Undo, tr("撤销"), { if (vm.undo()) save.markDirty() }, enabled = vm.canUndo || typingTick > 0)
                    IconAction(PaperIcons.Redo, tr("重做"), { if (vm.redo()) save.markDirty() }, enabled = vm.canRedo)
                    if (!plainText) {
                        Divider()
                        IconAction(PaperIcons.Bold, tr("加粗"), { format(CharFormat.Bold) }, active = look.bold)
                        IconAction(PaperIcons.Italic, tr("倾斜"), { format(CharFormat.Italic) }, active = look.italic)
                        IconAction(PaperIcons.Underline, tr("下划线"), { format(CharFormat.Underline) }, active = look.underline)
                        IconAction(PaperIcons.Type, tr("文字格式"), { sheet = "text" })
                        IconAction(PaperIcons.AlignLeft, tr("段落"), { sheet = "para" })
                        IconAction(PaperIcons.List, tr("项目符号"), { paragraph { t, a, b -> DocEditing.setList(t, a, b, ListType.BULLET) } }, active = look.para.list == ListType.BULLET)
                        IconAction(PaperIcons.ListOrdered, tr("编号"), { paragraph { t, a, b -> DocEditing.setList(t, a, b, ListType.NUMBER) } }, active = look.para.list == ListType.NUMBER)
                        IconAction(PaperIcons.Plus, tr("插入"), { sheet = "insert" })
                    }
                    Divider()
                    IconAction(PaperIcons.ChevronDown, tr("收起键盘"), {
                        current()?.let { e -> e.clearFocus(); (context.getSystemService(InputMethodManager::class.java))?.hideSoftInputFromWindow(e.windowToken, 0) }
                    })
                }
            }
        }
    }

    // New blank document: put the cursor in and raise the keyboard.
    if (isNew) LaunchedEffect(vm.generation) {
        delay(350)
        current()?.let { e -> e.requestFocus(); context.getSystemService(InputMethodManager::class.java)?.showSoftInput(e, 0) }
    }

    when (sheet) {
        "text" -> TextFormatSheet(look, onFormat = { format(it) }, onClear = {
            val e = current(); val t = e?.text
            if (e != null && t != null && e.selectionStart < e.selectionEnd) { vm.checkpoint(); DocEditing.clearFormatting(t, e.selectionStart, e.selectionEnd, vm.pxPerPt); save.markDirty(); vm.checkpoint() }
            pending.clear(); refreshLook()
        }, onDismiss = { sheet = null })
        "para" -> ParagraphSheet(
            look,
            onHeading = { lvl -> paragraph { t, a, b -> DocEditing.setHeading(t, a, b, lvl, vm.defaultSize, vm.pxPerPt) } },
            onAlign = { al -> paragraph { t, a, b -> DocEditing.align(t, a, b, al) } },
            onSpacing = { sp -> paragraph { t, a, b -> DocEditing.updateParagraphs(t, a, b) { it.copy(lineSpacing = sp) } } },
            onSpaceAfter = { sp -> paragraph { t, a, b -> DocEditing.updateParagraphs(t, a, b) { it.copy(spaceAfterPt = sp) } } },
            onIndent = { d -> paragraph { t, a, b -> DocEditing.indent(t, a, b, d) } },
            onFirstLine = { on -> paragraph { t, a, b -> DocEditing.updateParagraphs(t, a, b) { st -> st.copy(firstLineIndentPt = if (on) st.baseSizePt * 2 else 0f) } } },
            onDismiss = { sheet = null },
        )
        "insert" -> InsertSheet(
            onTable = { r, col -> sheet = null; insertAtCursor(Block.Table(List(r) { List(col) { "" } }, editable = true, headerRow = false)) },
            onImage = { sheet = null; imagePicker.launch("image/*") },
            onLink = { sheet = null; linkDialog = true },
            onBreak = { sheet = null; insertAtCursor(Block.PageBreak()) },
            onDate = { sheet = null; insertText(SimpleDateFormat(if (com.paper.core.common.I18n.english) "MMMM d, yyyy" else tr("yyyy年M月d日"), com.paper.core.common.I18n.locale).format(Date())) },
            onDismiss = { sheet = null },
        )
        "page" -> PageSetupSheet(vm.page, onChange = { vm.changePage(it); save.markDirty() }, onDismiss = { sheet = null })
        "more" -> PaperSheet(onDismiss = { sheet = null }) {
            SheetAction(tr("查找与替换"), PaperIcons.Replace) { sheet = null; finding = true }
            if (!plainText) SheetAction(tr("页面设置"), PaperIcons.PageSetup) { sheet = "page" }
            SheetAction(tr("导出为 PDF"), PaperIcons.Pdf) {
                sheet = null
                save.export("pdf", "PDF", onDone = { f -> toaster(ToastMessage(tr("已导出 %s", f.name), tr("打开"), onAction = { nav.open(f) })) }) { out, p ->
                    WordPdfExporter.export(vm.pendingModel ?: error(tr("内部错误")), out, p)
                }
            }
            SheetAction(tr("另存为…"), PaperIcons.Download) { sheet = null; save.saveAsReason = tr("选择新文件的名称、格式与位置。") }
            SheetAction(tr("分享"), PaperIcons.Share, detail = if (save.dirty) tr("分享已保存的版本") else null) { sheet = null; Sharing.share(context, listOf(session.file)) }
            SheetAction(tr("缩小显示"), PaperIcons.Minus, detail = "${(zoom * 100).toInt()}%") { onZoom((zoom - 0.15f).coerceAtLeast(0.7f)) }
            SheetAction(tr("放大显示"), PaperIcons.ZoomIn) { onZoom((zoom + 0.15f).coerceAtMost(2.2f)) }
            SheetAction(tr("字数统计"), PaperIcons.Info) { sheet = "count" }
        }
        "count" -> {
            val (chars, cjk, words, paras) = remember { countWords(vm) }
            PaperDialog(tr("字数统计"), onDismiss = { sheet = null }, dismissText = null,
                message = tr("字符数（不含空格）：%s\n中文字符：%s\n英文单词：%s\n段落数：%s", chars, cjk, words, paras))
        }
    }
    if (linkDialog) LinkDialog(
        initialText = current()?.let { e -> e.text?.subSequence(e.selectionStart.coerceAtLeast(0), e.selectionEnd.coerceAtLeast(0))?.toString() }.orEmpty(),
        onDismiss = { linkDialog = false },
    ) { text, url ->
        linkDialog = false
        val e = current() ?: return@LinkDialog
        val t = e.text ?: return@LinkDialog
        vm.checkpoint()
        val a = e.selectionStart.coerceAtLeast(0); val b = e.selectionEnd.coerceAtLeast(a)
        t.replace(a, b, text)
        DocEditing.apply(t, a, a + text.length, CharFormat.Link(url), vm.pxPerPt)
        save.markDirty(); vm.checkpoint()
    }
    confirmRemove?.let { id ->
        val kind = when (vm.sections.firstOrNull { it.id == id }) { is Section.Table -> com.paper.core.common.zhEn("表格", "table"); is Section.Break -> com.paper.core.common.zhEn("分页符", "page break"); is Section.Locked -> tr("受保护的内容块"); else -> tr("内容") }
        PaperDialog(tr("删除此%s？", kind), message = if (kind == tr("受保护的内容块")) tr("该内容 Paper 无法编辑，删除后将从文档中移除（可撤销）。") else tr("可以使用撤销恢复。"),
            onDismiss = { confirmRemove = null }, confirmText = tr("删除"), destructive = true,
            onConfirm = { confirmRemove = null; vm.removeSection(id); tableFocus = null; save.markDirty() })
    }
}

@Composable
private fun Divider() = Box(Modifier.padding(horizontal = 4.dp).width(0.8.dp).height(22.dp).background(Paper.colors.hairline))

/** (non-space characters, CJK characters, latin words, paragraphs) */
private fun countWords(vm: DocumentViewModel): List<Int> {
    val text = vm.sections.filterIsInstance<Section.Text>().joinToString("\n") { it.editable.toString() }
    val chars = text.count { !it.isWhitespace() }
    val cjk = text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
    val words = Regex("[A-Za-z0-9]+(['’-][A-Za-z0-9]+)*").findAll(text).count()
    val paras = text.split('\n').count { it.isNotBlank() }
    return listOf(chars, cjk, words, paras)
}

/** Find & replace across all text sections (matches are marked with temporary spans). */
@Composable
private fun FindBar(vm: DocumentViewModel, editors: Map<Long, RichEditText>, onClose: () -> Unit, onReplace: () -> Unit, onJump: (Long, Int) -> Unit) {
    val c = Paper.colors
    var q by remember { mutableStateOf("") }
    var rep by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    var matchCase by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf<List<Pair<Long, Int>>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var version by remember { mutableIntStateOf(0) }

    fun search() {
        val out = ArrayList<Pair<Long, Int>>()
        vm.sections.filterIsInstance<Section.Text>().forEach { s ->
            DocEditing.clearMarks(s.editable)
            DocEditing.findAll(s.editable, q, matchCase).forEach { at ->
                out += s.id to at
                s.editable.setSpan(FindMark(0x66FFD60A), at, at + q.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        matches = out
        index = index.coerceIn(0, maxOf(0, out.size - 1))
    }
    fun jump(i: Int) {
        if (matches.isEmpty()) return
        index = ((i % matches.size) + matches.size) % matches.size
        val (id, at) = matches[index]
        editors[id]?.let { e -> e.requestFocus(); e.setSelection(at, (at + q.length).coerceAtMost(e.length())); onJump(id, at) }
    }
    LaunchedEffect(q, matchCase, version) { delay(150); search(); if (matches.isNotEmpty()) jump(index) }

    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth().then(com.paper.core.design.component.floatingPanel()).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SearchField(q, { q = it }, Modifier.weight(1f), placeholder = tr("查找"), autoFocus = true)
            Text(if (matches.isEmpty()) (if (q.isEmpty()) "" else "0") else "${index + 1}/${matches.size}", style = PaperType.meta, color = c.text3, modifier = Modifier.padding(horizontal = 6.dp))
            IconAction(PaperIcons.ChevronUp, tr("上一个"), { jump(index - 1) }, enabled = matches.isNotEmpty())
            IconAction(PaperIcons.ChevronDown, tr("下一个"), { jump(index + 1) }, enabled = matches.isNotEmpty())
            IconAction(PaperIcons.Close, tr("关闭查找"), onClose)
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(tr("替换"), replacing) { replacing = !replacing }
            Chip(tr("区分大小写"), matchCase) { matchCase = !matchCase }
        }
        if (replacing) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchField(rep, { rep = it }, Modifier.weight(1f), placeholder = tr("替换为"))
            Text(tr("替换"), style = PaperType.subhead, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = matches.isNotEmpty()) {
                val (id, at) = matches[index]
                val s = vm.sections.firstOrNull { it.id == id } as? Section.Text ?: return@clickable
                vm.checkpoint(); s.editable.replace(at, at + q.length, rep); onReplace(); vm.checkpoint(); version++
            }.padding(10.dp))
            Text(tr("全部"), style = PaperType.subhead, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = matches.isNotEmpty()) {
                vm.checkpoint()
                matches.groupBy { it.first }.forEach { (id, list) ->
                    val s = vm.sections.firstOrNull { it.id == id } as? Section.Text ?: return@forEach
                    list.sortedByDescending { it.second }.forEach { (_, at) -> s.editable.replace(at, at + q.length, rep) }
                }
                onReplace(); vm.checkpoint(); version++
            }.padding(10.dp))
        }
        Hairline(Modifier.padding(top = 4.dp))
        Text(tr("在正文中查找（表格内的文字请直接编辑）"), style = PaperType.caption, color = c.text4, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
    }
    @Suppress("UNUSED_VARIABLE") val u = Spacer(Modifier.size(0.dp)) to Arrangement.Start
}
