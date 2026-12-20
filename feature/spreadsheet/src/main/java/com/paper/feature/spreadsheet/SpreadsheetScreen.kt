package com.paper.feature.spreadsheet

import com.paper.core.common.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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
import com.paper.core.design.component.TextInputDialog
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.component.glassSource
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.sheet.CellLook
import com.paper.core.engine.sheet.CellRange
import com.paper.core.engine.sheet.SheetDoc
import com.paper.core.engine.sheet.StyleChange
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
import org.apache.poi.ss.util.CellReference

/** In-app clipboard keeps formulas (shifted on paste) and remembers cut sources. */
private object SheetClipboard {
    var cells: List<List<String>> = emptyList()
    var origin = 0 to 0
    var cut: CellRange? = null
    var cutSheet = -1
}

@Composable
fun SpreadsheetScreen(path: String, sessionId: String?, isNew: Boolean) {
    val vm: SheetViewModel = viewModel(key = "sheet:$path:$sessionId") { SheetViewModel(path, sessionId) }
    val nav = LocalNavigator.current
    val haze = remember { HazeState() }
    val c = Paper.colors
    LaunchedEffect(Unit) { vm.load() }
    when {
        vm.error != null -> Box(Modifier.fillMaxSize().background(c.bg)) {
            EditorTopBar(java.io.File(path).name, haze, null, onBack = { nav.back() }, subtitle = tr("无法打开"))
            ErrorState(tr("无法打开表格"), vm.error, modifier = Modifier.padding(top = 120.dp))
        }
        vm.draftFound != null -> Box(Modifier.fillMaxSize().background(c.bg)) {
            DraftRestoreDialog(vm.draftFound!!, onRestore = { vm.resolveDraft(true) }, onDiscard = { vm.resolveDraft(false) })
        }
        vm.doc == null || vm.session == null -> Box(Modifier.fillMaxSize().background(c.bg)) { LoadingState(tr("正在打开表格…")) }
        else -> SheetEditor(vm, haze, isNew)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SheetEditor(vm: SheetViewModel, haze: HazeState, isNew: Boolean) {
    val session = vm.session!!
    val doc = vm.doc!!
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val c = Paper.colors
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val grid = remember { GridState() }

    val native = vm.writeFormatFor(session.format).takeIf { session.format in setOf(DocFormat.XLSX, DocFormat.XLS, DocFormat.CSV) }
    val save = rememberEditorSaveState(
        session = session,
        nativeFormat = native,
        convertFormat = if (session.format == DocFormat.XLS) DocFormat.XLS else DocFormat.XLSX,
    ) { fmt, out -> vm.write(fmt, out) }
    save.beforeWrite = { vm.prepareWrite() }
    EditorSaveHost(save, onExit = { nav.finishEditor() })
    if (vm.restoredFromDraft) LaunchedEffect(Unit) { save.markDirty() }

    var editing by remember { mutableStateOf(false) }
    var editValue by remember { mutableStateOf(TextFieldValue("")) }
    val focus = remember { FocusRequester() }
    var sheet by remember { mutableStateOf<String?>(null) }
    var finding by remember { mutableStateOf(false) }
    var menuCell by remember { mutableStateOf(false) }
    var tabMenu by remember { mutableStateOf<Int?>(null) }
    var renaming by remember { mutableStateOf<Int?>(null) }
    var gotoDialog by remember { mutableStateOf(false) }
    var filterCol by remember { mutableStateOf<Pair<CellRange, List<String>>?>(null) }
    var confirmDeleteSheet by remember { mutableStateOf<Int?>(null) }

    val sel = vm.selection
    val active = vm.anchor
    LaunchedEffect(active, vm.version, vm.sheetIndex) {
        if (!editing) editValue = TextFieldValue(vm.input(active.first, active.second))
    }

    fun toast(msg: String, error: Boolean = false) = toaster(ToastMessage(msg, isError = error))

    fun select(r: Int, c2: Int, extend: Boolean = false) {
        if (extend) {
            val (ar, ac) = vm.anchor
            vm.selection = CellRange(minOf(ar, r), minOf(ac, c2), maxOf(ar, r), maxOf(ac, c2))
        } else {
            // A merged cell selects its whole area.
            val m = vm.mergedRegions().firstOrNull { r in it.r1..it.r2 && c2 in it.c1..it.c2 }
            vm.anchor = (m?.r1 ?: r) to (m?.c1 ?: c2)
            vm.selection = if (m != null) CellRange(m.r1, m.c1, m.r2, m.c2) else CellRange.single(r, c2)
        }
    }

    fun commit(moveR: Int = 1, moveC: Int = 0) {
        if (!editing) return
        val (r, col) = vm.anchor
        val err = vm.commit(r, col, editValue.text)
        if (err != null) { toast(err, true); return }
        save.markDirty()
        editing = false
        val nr = (r + moveR).coerceIn(0, MAX_ROWS - 1); val nc = (col + moveC).coerceIn(0, MAX_COLS - 1)
        select(nr, nc)
        grid.reveal(nr, nc)
        editValue = TextFieldValue(vm.input(nr, nc))
    }

    fun startEdit(initial: String? = null) {
        val (r, col) = vm.anchor
        val text = initial ?: vm.input(r, col)
        editValue = TextFieldValue(text, TextRange(text.length))
        editing = true
        focus.requestFocus()
        keyboard?.show()
    }

    fun cancelEdit() {
        editing = false
        editValue = TextFieldValue(vm.input(vm.anchor.first, vm.anchor.second))
        focusManager.clearFocus()
    }

    fun insertAtCursor(s: String) {
        val v = editValue
        val t = v.text.replaceRange(v.selection.min, v.selection.max, s)
        editValue = TextFieldValue(t, TextRange(v.selection.min + s.length))
    }

    // ---------------- clipboard ----------------
    fun copy(cut: Boolean) {
        val cells = (sel.r1..sel.r2).map { r -> (sel.c1..sel.c2).map { col -> vm.input(r, col) } }
        SheetClipboard.cells = cells; SheetClipboard.origin = sel.r1 to sel.c1
        SheetClipboard.cut = if (cut) sel else null; SheetClipboard.cutSheet = vm.sheetIndex
        val tsv = (sel.r1..sel.r2).joinToString("\n") { r -> (sel.c1..sel.c2).joinToString("\t") { col -> vm.cell(r, col).text } }
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Paper", tsv))
        toast(if (cut) tr("已剪切 %s", sel.ref()) else tr("已复制 %s", sel.ref()))
    }

    fun paste() {
        val (r0, c0) = vm.anchor
        val sys = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        val internalTsv = SheetClipboard.cells.joinToString("\n") { row -> row.joinToString("\t") }
        val useInternal = SheetClipboard.cells.isNotEmpty() && (sys == null || sys.isEmpty() || sys.lines().size == SheetClipboard.cells.size)
        val data: List<List<String>> = if (useInternal) SheetClipboard.cells else (sys ?: "").trimEnd('\n').split('\n').map { it.trimEnd('\r').split('\t') }
        if (data.isEmpty() || data.all { row -> row.all { it.isEmpty() } } && !useInternal) { toast(tr("剪贴板为空")); return }
        val dr = r0 - SheetClipboard.origin.first; val dc = c0 - SheetClipboard.origin.second
        var errors = 0
        vm.edit { d, s ->
            SheetClipboard.cut?.takeIf { useInternal && SheetClipboard.cutSheet == s }?.let { d.clear(s, it) }
            data.forEachIndexed { i, row -> row.forEachIndexed { j, v ->
                val text = if (useInternal && v.startsWith("=")) shiftFormula(v, dr, dc) else v
                if (d.setInput(s, r0 + i, c0 + j, text) != null) { d.setInput(s, r0 + i, c0 + j, "'" + text); errors++ }
            } }
        }
        if (SheetClipboard.cut != null) { SheetClipboard.cut = null; SheetClipboard.cells = emptyList() }
        vm.selection = CellRange(r0, c0, r0 + data.size - 1, c0 + (data.maxOfOrNull { it.size } ?: 1) - 1)
        save.markDirty()
        if (errors > 0) toast(tr("%s 个公式无法粘贴，已作为文本粘贴", errors), true)
        @Suppress("UNUSED_VARIABLE") val u = internalTsv
    }

    fun autoSum() {
        if (sel.rows > 1 || sel.cols > 1) {
            vm.edit { d, s ->
                for (col in sel.c1..sel.c2) {
                    val ref = CellRange(sel.r1, col, sel.r2, col).ref()
                    d.setInput(s, sel.r2 + 1, col, "=SUM($ref)")
                }
            }
            save.markDirty(); select(sel.r2 + 1, sel.c1)
        } else {
            // Sum the numbers directly above, Excel-style.
            val (r, col) = vm.anchor
            var top = r - 1
            while (top >= 0 && vm.cell(top, col).numeric) top--
            if (top + 1 <= r - 1) startEdit("=SUM(${CellRange(top + 1, col, r - 1, col).ref()})") else startEdit("=SUM()").also { editValue = editValue.copy(selection = TextRange(5)) }
        }
    }

    val gridColors = GridColors(
        accent = c.accent.toArgb(), header = (if (c.isDark) Color(0xFF1C1C1E) else Color(0xFFF2F2F5)).toArgb(),
        headerText = c.text3.toArgb(), headerSel = c.accentSoft.toArgb(), headerLine = c.hairline.toArgb(), bg = c.bg.toArgb(),
    )
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val look: CellLook = vm.cell(active.first, active.second).look ?: CellLook()
    val frozen = runCatching { doc.freeze(vm.sheetIndex) }.getOrDefault(0 to 0).let { it.first > 0 || it.second > 0 }

    if (isNew) LaunchedEffect(Unit) { delay(200) }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Spacer(Modifier.height(topInset + 52.dp))
            val notes = buildList {
                session.locationNote?.let { add(it) }
                if (native == null) add(tr("%s 将另存为 XLSX 副本，原文件不会被修改", session.format.label))
                addAll(doc.notes)
                if (vm.undoDisabled) add(tr("表格较大，已关闭撤销以节省内存"))
            }
            notes.forEach { NoticeBanner(it) }
            // Formula bar
            Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (sel.rows > 1 || sel.cols > 1) sel.ref() else CellReference(active.first, active.second).formatAsString(),
                    style = PaperType.subhead.copy(fontWeight = FontWeight.SemiBold), color = c.accentLink, textAlign = TextAlign.Center, maxLines = 1,
                    modifier = Modifier.widthIn(min = 64.dp).clip(RoundedCornerShape(8.dp)).background(c.surface2).clickable { gotoDialog = true }.padding(horizontal = 8.dp, vertical = 8.dp),
                )
                IconAction(PaperIcons.Function, tr("插入函数"), { sheet = "functions" })
                Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (editing) c.surface2 else Color.Transparent).padding(horizontal = 8.dp, vertical = 9.dp)) {
                    BasicTextField(
                        value = editValue,
                        onValueChange = { editValue = it; if (!editing) editing = true },
                        singleLine = true,
                        textStyle = PaperType.body.copy(color = c.text, fontFamily = if (editValue.text.startsWith("=")) FontFamily.Monospace else FontFamily.Default),
                        cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { commit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused && !editing) editing = true },
                    )
                    if (editValue.text.isEmpty() && !editing) Text(tr("输入内容或 = 公式"), style = PaperType.body, color = c.text4)
                }
                if (editing) {
                    IconAction(PaperIcons.Close, tr("取消输入"), { cancelEdit() })
                    IconAction(PaperIcons.Check, tr("确认输入"), { commit(); focusManager.clearFocus() }, tint = c.accent)
                }
            }
            Hairline()
            SheetGrid(
                vm, grid, gridColors, editingCell = if (editing) active else null,
                modifier = Modifier.weight(1f).fillMaxWidth().glassSource(haze),
                onTap = { r, col ->
                    if (editing && editValue.text.startsWith("=")) {
                        insertAtCursor(CellReference(r, col).formatAsString())
                    } else {
                        if (editing) commit(0, 0)
                        focusManager.clearFocus()
                        select(r, col)
                    }
                },
                onDoubleTap = { r, col -> select(r, col); startEdit() },
                onLongPress = { r, col -> if (!sel.contains(r, col)) select(r, col); menuCell = true },
                onColumnHeader = { col ->
                    val last = maxOf(doc.lastRow(vm.sheetIndex), 99)
                    vm.anchor = 0 to col; vm.selection = CellRange(0, col, last, col)
                },
                onRowHeader = { r ->
                    val last = maxOf(doc.lastCol(vm.sheetIndex), 25)
                    vm.anchor = r to 0; vm.selection = CellRange(r, 0, r, last)
                },
                onResized = { save.markDirty() },
            )
            // Sheet tabs + toolbar
            GlassBottomBar(haze) {
                Column {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        for (i in 0 until doc.sheetCount) {
                            val selected = i == vm.sheetIndex
                            Text(
                                doc.sheetName(i), style = PaperType.subhead.copy(fontWeight = if (selected) FontWeight.SemiBold else null), color = if (selected) c.accentLink else c.text2, maxLines = 1,
                                modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(8.dp)).background(if (selected) c.accentSoft else Color.Transparent)
                                    .combinedClickable(onClick = { if (editing) commit(0, 0); vm.selectSheet(i); grid.scrollX = 0f; grid.scrollY = 0f }, onLongClick = { tabMenu = i })
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                        IconAction(PaperIcons.Plus, tr("新建工作表"), { vm.addSheet(); save.markDirty(); grid.scrollX = 0f; grid.scrollY = 0f }, size = 20.dp)
                    }
                    if (!editing) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconAction(PaperIcons.Undo, tr("撤销"), { vm.undo(); save.markDirty() }, enabled = vm.canUndo)
                        IconAction(PaperIcons.Redo, tr("重做"), { vm.redo(); save.markDirty() }, enabled = vm.canRedo)
                        IconAction(PaperIcons.Bold, tr("加粗"), { vm.style(StyleChange(bold = !look.bold)); save.markDirty() }, active = look.bold)
                        IconAction(PaperIcons.Italic, tr("倾斜"), { vm.style(StyleChange(italic = !look.italic)); save.markDirty() }, active = look.italic)
                        IconAction(PaperIcons.PaintBucket, tr("单元格格式"), { sheet = "format" })
                        IconAction(PaperIcons.Columns, tr("行和列"), { sheet = "rowcol" })
                        IconAction(PaperIcons.Filter, tr("数据"), { sheet = "data" })
                        IconAction(PaperIcons.Chart, tr("图表"), { sheet = "charts" })
                        Text("Σ", style = PaperType.headline, color = c.text, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(50)).clickable { autoSum() }.padding(top = 10.dp), textAlign = TextAlign.Center)
                        IconAction(PaperIcons.Copy, tr("复制"), { copy(false) })
                        IconAction(PaperIcons.FileText, tr("粘贴"), { paste() })
                    }
                    Spacer(Modifier.height(if (WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp) 0.dp else navInset))
                }
            }
        }

        EditorTopBar(
            title = session.displayName, state = haze, save = save, onBack = { if (editing) commit(0, 0); save.requestExit() },
            actions = {
                IconAction(PaperIcons.Search, tr("查找与替换"), { finding = !finding })
                IconAction(PaperIcons.More, tr("更多"), { sheet = "more" })
            },
        )
        if (finding) Box(Modifier.align(Alignment.TopCenter).padding(top = topInset + 52.dp)) {
            SheetFindBar(vm, onClose = { finding = false }, onJump = { s, r, col -> if (s != vm.sheetIndex) vm.selectSheet(s); select(r, col); grid.reveal(r, col) }, onChanged = { save.markDirty() })
        }
    }

    // ---------------- sheets & dialogs ----------------
    when (sheet) {
        "format" -> CellFormatSheet(
            look, merged = vm.mergedRegions().any { it.r1 <= sel.r2 && it.r2 >= sel.r1 && it.c1 <= sel.c2 && it.c2 >= sel.c1 },
            onStyle = { vm.style(it); save.markDirty() },
            onMerge = {
                val isMerged = vm.mergedRegions().any { it.r1 <= sel.r2 && it.r2 >= sel.r1 && it.c1 <= sel.c2 && it.c2 >= sel.c1 }
                var err: String? = null
                vm.edit { d, s -> if (isMerged) d.unmerge(s, sel) else err = d.merge(s, sel) }
                err?.let { toast(it, true) } ?: save.markDirty()
            },
            onDismiss = { sheet = null },
        )
        "rowcol" -> RowColSheet(
            onInsertRowAbove = { vm.edit { d, s -> d.insertRows(s, sel.r1, sel.rows) }; save.markDirty(); sheet = null },
            onInsertRowBelow = { vm.edit { d, s -> d.insertRows(s, sel.r2 + 1, sel.rows) }; save.markDirty(); sheet = null },
            onDeleteRows = { vm.edit { d, s -> d.deleteRows(s, sel.r1, sel.rows) }; save.markDirty(); select(sel.r1, sel.c1); sheet = null },
            onInsertColLeft = { vm.edit { d, s -> d.insertCols(s, sel.c1, sel.cols) }; save.markDirty(); sheet = null },
            onInsertColRight = { vm.edit { d, s -> d.insertCols(s, sel.c2 + 1, sel.cols) }; save.markDirty(); sheet = null },
            onDeleteCols = { vm.edit { d, s -> d.deleteCols(s, sel.c1, sel.cols) }; save.markDirty(); select(sel.r1, sel.c1); sheet = null },
            onColWidth = { f -> vm.edit { d, s -> for (col in sel.c1..sel.c2) d.setColWidthPx(s, col, d.colWidthPx(s, col) * f) }; save.markDirty() },
            onRowHeight = { f -> vm.edit { d, s -> for (r in sel.r1..sel.r2) d.setRowHeightPt(s, r, d.rowHeightPt(s, r).coerceAtLeast(8f) * f) }; save.markDirty() },
            onHideRows = { vm.edit { d, s -> for (r in sel.r1..sel.r2) d.setRowHeightPt(s, r, d.rowHeightPt(s, r)).also { d.sheet(s).getRow(r)?.zeroHeight = true } }; save.markDirty(); sheet = null },
            onHideCols = { vm.edit { d, s -> for (col in sel.c1..sel.c2) d.sheet(s).setColumnHidden(col, true) }; save.markDirty(); sheet = null },
            onUnhideAll = { vm.edit { d, s -> d.clearFilter(s); for (col in 0..maxOf(0, d.lastCol(s)) + 50) if (d.isColHidden(s, col)) d.sheet(s).setColumnHidden(col, false) }; save.markDirty(); sheet = null },
            onDismiss = { sheet = null },
        )
        "data" -> {
            val region = remember(sel, vm.version) { vm.dataRegion() }
            val guessHeader = remember(region) { (region.c1..region.c2).all { !vm.cell(region.r1, it).numeric && vm.cell(region.r1, it).text.isNotEmpty() } && region.rows > 1 }
            DataSheet(
                rangeLabel = region.ref(), guessHeader = guessHeader,
                onSort = { asc, header ->
                    vm.edit { d, s -> d.sort(s, region, active.second.coerceIn(region.c1, region.c2), asc, header) }
                    save.markDirty(); sheet = null; toast(tr("已按 %s 列%s排序", SheetDoc.colName(active.second), if (asc) tr("升序") else tr("降序")))
                },
                onFilter = {
                    val col = active.second.coerceIn(region.c1, region.c2)
                    val values = doc.distinctValues(vm.sheetIndex, col, region.r1 + 1, region.r2).take(1000)
                    filterCol = region to values; sheet = null
                },
                onClearFilter = { vm.edit { d, s -> d.clearFilter(s) }; save.markDirty(); sheet = null },
                onFreezeHere = { vm.edit { d, s -> d.setFreeze(s, active.first, active.second) }; save.markDirty(); sheet = null },
                onFreezeRow = { vm.edit { d, s -> d.setFreeze(s, 1, 0) }; save.markDirty(); sheet = null },
                onFreezeCol = { vm.edit { d, s -> d.setFreeze(s, 0, 1) }; save.markDirty(); sheet = null },
                onUnfreeze = { vm.edit { d, s -> d.setFreeze(s, 0, 0) }; save.markDirty(); sheet = null },
                frozen = frozen,
                onCharts = { sheet = "charts" },
                onFind = { sheet = null; finding = true },
                onDismiss = { sheet = null },
            )
        }
        "charts" -> {
            val charts = remember(vm.version, vm.sheetIndex) { vm.charts() }
            ChartsSheet(charts, canCreate = doc.isXssf && session.format != DocFormat.CSV, selectionLabel = sel.ref(),
                onCreate = { kind, title ->
                    if (sel.rows < 2 || sel.cols < 2) { toast(tr("请先选择至少两行两列的数据（首列为分类、首行为系列名）"), true); return@ChartsSheet }
                    val err = vm.createChart(kind, title)
                    if (err != null) toast(err, true) else { save.markDirty(); toast(tr("已插入%s", kind.label)); sheet = null }
                }, onDismiss = { sheet = null })
        }
        "functions" -> FunctionSheet(onPick = { fn ->
            sheet = null
            val arg = if (sel.rows > 1 || sel.cols > 1) sel.ref() else ""
            val text = "=$fn($arg)"
            startEdit(text)
            editValue = TextFieldValue(text, TextRange(text.length - 1))
        }, onDismiss = { sheet = null })
        "more" -> PaperSheet(onDismiss = { sheet = null }) {
            SheetAction(tr("导出当前工作表为 PDF"), PaperIcons.Pdf) {
                sheet = null
                save.export("pdf", "PDF", onDone = { f -> toaster(ToastMessage(tr("已导出 %s", f.name), tr("打开"), onAction = { nav.open(f) })) }) { out, p -> vm.exportPdf(out, p) }
            }
            SheetAction(tr("另存为…"), PaperIcons.Download) { sheet = null; save.saveAsReason = tr("选择新文件的名称、格式与位置。") }
            SheetAction(tr("分享"), PaperIcons.Share, detail = if (save.dirty) tr("分享已保存的版本") else null) { sheet = null; Sharing.share(context, listOf(session.file)) }
            SheetAction(tr("缩小"), PaperIcons.Minus, detail = "${(grid.zoom * 100).toInt()}%") { grid.zoom = (grid.zoom - 0.15f).coerceAtLeast(0.4f); grid.clamp() }
            SheetAction(tr("放大"), PaperIcons.ZoomIn) { grid.zoom = (grid.zoom + 0.15f).coerceAtMost(3f); grid.clamp() }
            SheetAction(tr("定位单元格…"), PaperIcons.Search) { sheet = null; gotoDialog = true }
            SheetAction(tr("清除所选内容"), PaperIcons.Eraser) { vm.clearSelection(); save.markDirty(); sheet = null }
        }
    }

    if (menuCell) PaperSheet(onDismiss = { menuCell = false }, title = sel.ref()) {
        SheetAction(tr("剪切"), PaperIcons.Move) { copy(true); menuCell = false }
        SheetAction(tr("复制"), PaperIcons.Copy) { copy(false); menuCell = false }
        SheetAction(tr("粘贴"), PaperIcons.FileText) { paste(); menuCell = false }
        SheetAction(tr("清除内容"), PaperIcons.Eraser) { vm.clearSelection(); save.markDirty(); menuCell = false }
        Hairline(startIndent = 20.dp)
        SheetAction(tr("在上方插入行"), PaperIcons.Plus) { vm.edit { d, s -> d.insertRows(s, sel.r1, sel.rows) }; save.markDirty(); menuCell = false }
        SheetAction(tr("在左侧插入列"), PaperIcons.Plus) { vm.edit { d, s -> d.insertCols(s, sel.c1, sel.cols) }; save.markDirty(); menuCell = false }
        SheetAction(tr("删除行"), PaperIcons.Trash, destructive = true) { vm.edit { d, s -> d.deleteRows(s, sel.r1, sel.rows) }; save.markDirty(); menuCell = false }
        SheetAction(tr("删除列"), PaperIcons.Trash, destructive = true) { vm.edit { d, s -> d.deleteCols(s, sel.c1, sel.cols) }; save.markDirty(); menuCell = false }
        Hairline(startIndent = 20.dp)
        SheetAction(tr("单元格格式…"), PaperIcons.PaintBucket) { menuCell = false; sheet = "format" }
        SheetAction(tr("编辑单元格"), PaperIcons.Pencil) { menuCell = false; startEdit() }
    }

    tabMenu?.let { i ->
        PaperSheet(onDismiss = { tabMenu = null }, title = doc.sheetName(i)) {
            SheetAction(tr("重命名"), PaperIcons.Pencil) { tabMenu = null; renaming = i }
            SheetAction(tr("删除工作表"), PaperIcons.Trash, destructive = true, enabled = doc.sheetCount > 1) { tabMenu = null; confirmDeleteSheet = i }
        }
    }
    renaming?.let { i ->
        TextInputDialog(tr("重命名工作表"), initial = doc.sheetName(i), label = tr("名称"), onDismiss = { renaming = null }, onConfirm = { n ->
            renaming = null
            vm.renameSheet(i, n)?.let { toast(it, true) } ?: save.markDirty()
        })
    }
    confirmDeleteSheet?.let { i ->
        PaperDialog(tr("删除工作表“%s”？", doc.sheetName(i)), message = tr("其中的所有数据将被删除（保存前可撤销）。"), onDismiss = { confirmDeleteSheet = null },
            confirmText = tr("删除"), destructive = true, onConfirm = {
                confirmDeleteSheet = null
                vm.deleteSheet(i)?.let { toast(it, true) } ?: save.markDirty()
            })
    }
    if (gotoDialog) TextInputDialog(tr("定位到单元格"), initial = "", label = tr("单元格地址"), placeholder = tr("例如 B12"), onDismiss = { gotoDialog = false },
        validate = { v -> if (Regex("^[A-Za-z]{1,3}[1-9]\\d{0,6}$").matches(v.trim())) null else tr("请输入如 A1、C25 的地址") },
        onConfirm = { v ->
            gotoDialog = false
            val ref = CellReference(v.trim().uppercase())
            val r = ref.row.coerceIn(0, MAX_ROWS - 1); val col = ref.col.toInt().coerceIn(0, MAX_COLS - 1)
            if (r > (grid.geo?.nRows ?: 0) - 10) grid.extraRows = r + 50
            if (col > (grid.geo?.nCols ?: 0) - 5) grid.extraCols = col + 10
            select(r, col)
            grid.reveal(r, col)
        })
    filterCol?.let { (region, values) ->
        val col = active.second.coerceIn(region.c1, region.c2)
        FilterSheet(SheetDoc.colName(col), values, onApply = { keep ->
            filterCol = null
            vm.edit { d, s -> d.applyFilter(s, region.r1, region.r2, col, keep, region.c1, region.c2) }
            save.markDirty()
            toast(tr("已筛选：显示 %s 个值", keep.size))
        }, onDismiss = { filterCol = null })
    }
    @Suppress("UNUSED_VARIABLE") val unused = InputMethodManager::class to density
}

private val Functions = listOf(
    "SUM" to tr("求和"), "AVERAGE" to tr("平均值"), "COUNT" to tr("数值个数"), "COUNTA" to tr("非空个数"), "MAX" to tr("最大值"), "MIN" to tr("最小值"),
    "IF" to tr("条件判断 IF(条件, 真值, 假值)"), "SUMIF" to tr("条件求和 SUMIF(范围, 条件, [求和范围])"), "COUNTIF" to tr("条件计数 COUNTIF(范围, 条件)"),
    "VLOOKUP" to tr("查找 VLOOKUP(值, 区域, 列号, FALSE)"), "ROUND" to tr("四舍五入 ROUND(数值, 位数)"), "AVERAGEIF" to tr("条件平均"),
    "IFERROR" to tr("错误时返回指定值"), "AND" to tr("全部为真"), "OR" to tr("任一为真"), "CONCATENATE" to tr("连接文本"), "LEFT" to tr("左侧字符"), "RIGHT" to tr("右侧字符"),
    "MID" to tr("中间字符"), "LEN" to tr("文本长度"), "TRIM" to tr("去除空格"), "TODAY" to tr("今天日期"), "NOW" to tr("当前时间"), "YEAR" to tr("年份"), "MONTH" to tr("月份"), "DAY" to tr("日"),
    "ABS" to tr("绝对值"), "INT" to tr("取整"), "MOD" to tr("求余"), "POWER" to tr("乘方"), "SQRT" to tr("平方根"), "RANK" to tr("排名"), "INDEX" to tr("按位置取值"), "MATCH" to tr("查找位置"),
)

@Composable
private fun FunctionSheet(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    PaperSheet(onDismiss = onDismiss, title = tr("插入函数")) {
        SearchField(q, { q = it }, Modifier.padding(horizontal = 16.dp), placeholder = tr("搜索函数"))
        LazyColumn(Modifier.heightIn(max = 440.dp).padding(top = 6.dp)) {
            items(Functions.filter { q.isBlank() || it.first.contains(q, true) || it.second.contains(q) }) { (fn, d) ->
                SheetAction(fn, PaperIcons.Function, detail = d) { onPick(fn) }
            }
        }
        Text(tr("提示：编辑公式时点按单元格可插入其地址。"), style = PaperType.caption, color = Paper.colors.text3, modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun SheetFindBar(vm: SheetViewModel, onClose: () -> Unit, onJump: (Int, Int, Int) -> Unit, onChanged: () -> Unit) {
    val c = Paper.colors
    var q by remember { mutableStateOf("") }
    var rep by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    var allSheets by remember { mutableStateOf(false) }
    var matchCase by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<SheetDoc.Hit>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(q, allSheets, matchCase, vm.version) {
        delay(200)
        hits = vm.doc?.find(q, matchCase, allSheets, vm.sheetIndex).orEmpty()
        index = index.coerceIn(0, maxOf(0, hits.size - 1))
    }
    fun jump(i: Int) { if (hits.isEmpty()) return; index = ((i % hits.size) + hits.size) % hits.size; hits[index].let { onJump(it.sheet, it.row, it.col) } }
    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth().then(com.paper.core.design.component.floatingPanel()).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SearchField(q, { q = it }, Modifier.weight(1f), placeholder = tr("查找"), onSearch = { jump(index) }, autoFocus = true)
            Text(if (hits.isEmpty()) (if (q.isEmpty()) "" else "0") else "${index + 1}/${hits.size}", style = PaperType.meta, color = c.text3, modifier = Modifier.padding(horizontal = 6.dp))
            IconAction(PaperIcons.ChevronUp, tr("上一个"), { jump(index - 1) }, enabled = hits.isNotEmpty())
            IconAction(PaperIcons.ChevronDown, tr("下一个"), { jump(index + 1) }, enabled = hits.isNotEmpty())
            IconAction(PaperIcons.Close, tr("关闭"), onClose)
        }
        Row(Modifier.padding(top = 4.dp)) {
            SChip(tr("替换"), replacing) { replacing = !replacing }
            SChip(tr("所有工作表"), allSheets) { allSheets = !allSheets }
            SChip(tr("区分大小写"), matchCase) { matchCase = !matchCase }
        }
        if (replacing) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchField(rep, { rep = it }, Modifier.weight(1f), placeholder = tr("替换为"))
            Text(tr("替换"), style = PaperType.subhead, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = hits.isNotEmpty()) {
                val h = hits[index]
                val cur = vm.input(h.row, h.col)
                if (cur.startsWith("=")) return@clickable
                if (h.sheet != vm.sheetIndex) vm.selectSheet(h.sheet)
                vm.commit(h.row, h.col, cur.replace(q, rep, !matchCase)); onChanged()
            }.padding(10.dp))
            Text(tr("全部"), style = PaperType.subhead, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = hits.isNotEmpty()) {
                var n = 0
                vm.edit { d, s -> val sheets = if (allSheets) (0 until d.sheetCount).toList() else listOf(s); sheets.forEach { n += d.replaceAll(q, rep, matchCase, it) } }
                onChanged()
            }.padding(10.dp))
        }
        Text(tr("替换仅作用于文本单元格，公式不会被修改。"), style = PaperType.caption, color = c.text4, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
    }
}

/** Shifts relative A1 references in a formula by (dr, dc), Excel copy/paste semantics. */
fun shiftFormula(f: String, dr: Int, dc: Int): String {
    if (dr == 0 && dc == 0) return f
    val parts = f.split('"')
    val ref = Regex("(\\$?)([A-Za-z]{1,3})(\\$?)(\\d{1,7})")
    return parts.mapIndexed { i, part ->
        if (i % 2 == 1) part else ref.replace(part) { m ->
            val s = m.range.first; val e = m.range.last + 1
            val before = if (s > 0) part[s - 1] else ' '
            val after = if (e < part.length) part[e] else ' '
            if (before.isLetterOrDigit() || before == '_' || before == '.' || after == '(' || after.isLetterOrDigit() || after == '_') return@replace m.value
            val colAbs = m.groupValues[1] == "$"; val rowAbs = m.groupValues[3] == "$"
            val col = runCatching { CellReference.convertColStringToIndex(m.groupValues[2].uppercase()) }.getOrDefault(-1)
            val row = m.groupValues[4].toInt() - 1
            if (col < 0 || col >= MAX_COLS) return@replace m.value
            val nc = if (colAbs) col else col + dc
            val nr = if (rowAbs) row else row + dr
            if (nc < 0 || nr < 0 || nc >= MAX_COLS || nr >= MAX_ROWS) "#REF!"
            else m.groupValues[1] + CellReference.convertNumToColString(nc) + m.groupValues[3] + (nr + 1)
        }
    }.joinToString("\"")
}

@Suppress("unused") private fun keepW() = Modifier.width(0.dp).border(0.dp, Color.Transparent)
