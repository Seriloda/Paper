package com.paper.feature.spreadsheet

import com.paper.core.common.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.paper.core.common.DocFormat
import com.paper.core.engine.sheet.CellLook
import com.paper.core.engine.sheet.CellRange
import com.paper.core.engine.sheet.ChartInfo
import com.paper.core.engine.sheet.ChartKind
import com.paper.core.engine.sheet.Charts
import com.paper.core.engine.sheet.CsvCodec
import com.paper.core.engine.sheet.HAlign
import com.paper.core.engine.sheet.Merged
import com.paper.core.engine.sheet.SheetDoc
import com.paper.core.engine.sheet.StyleChange
import com.paper.core.navigation.DocumentSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** Cached render info for one cell. */
class CellView(val text: String, val look: CellLook?, val numeric: Boolean)

class SheetViewModel(private val path: String, private val sessionId: String?) : ViewModel(), CellSource {
    var session by mutableStateOf<DocumentSession?>(null); private set
    var doc by mutableStateOf<SheetDoc?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var draftFound by mutableStateOf<File?>(null)
    var restoredFromDraft = false; private set

    /** Bumps on every model change: the grid re-reads cells. */
    var version by mutableIntStateOf(0); private set
    var sheetIndex by mutableIntStateOf(0); private set
    var selection by mutableStateOf(CellRange.single(0, 0))
    /** Anchor of the current selection (where the user started). */
    var anchor by mutableStateOf(0 to 0)

    private val undo = ArrayDeque<ByteArray>()
    private val redo = ArrayDeque<ByteArray>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    var undoDisabled = false; private set

    @Volatile var pendingBytes: ByteArray? = null

    // ---- per-sheet caches (rebuilt on version change) ----
    private val cellCache = HashMap<Long, CellView>()
    private var cacheVersion = -1
    private var cacheSheet = -1
    var mergedCache: List<Merged> = emptyList(); private set

    fun load() {
        if (doc != null || error != null) return
        viewModelScope.launch {
            runCatching {
                val s = DocumentSession.open(path, sessionId)
                session = s
                val draft = s.pendingDraft()
                if (draft != null) { draftFound = draft; return@runCatching }
                open(s.file, s.format)
            }.onFailure { error = friendly(it) }
        }
    }

    private fun friendly(t: Throwable): String = com.paper.core.navigation.OpenErrors.describe(t, tr("表格"))

    private suspend fun open(file: File, format: DocFormat) {
        val d = withContext(Dispatchers.IO) {
            try { SheetDoc.load(file, format) } catch (e: OutOfMemoryError) { throw IllegalStateException(tr("表格过大，超出可用内存")) }
        }
        undoDisabled = withContext(Dispatchers.Default) { d.approxCells() > 300_000 }
        sheetIndex = d.activeSheet
        doc = d
        version++
    }

    fun resolveDraft(restore: Boolean) {
        val s = session ?: return
        val d = draftFound ?: return
        draftFound = null
        viewModelScope.launch {
            runCatching {
                if (restore) {
                    val fmt = writeFormatFor(s.format)
                    open(d, fmt); restoredFromDraft = true
                } else { s.clearDraft(); open(s.file, s.format) }
            }.onFailure { error = friendly(it) }
        }
    }

    // ---------------- reading ----------------

    override fun cell(r: Int, c: Int): CellView {
        val d = doc!!
        if (cacheVersion != version || cacheSheet != sheetIndex) {
            cellCache.clear(); cacheVersion = version; cacheSheet = sheetIndex
            mergedCache = runCatching { d.merged(sheetIndex) }.getOrDefault(emptyList())
        }
        val key = (r.toLong() shl 20) or c.toLong()
        return cellCache.getOrPut(key) {
            val text = d.display(sheetIndex, r, c)
            CellView(text, d.look(sheetIndex, r, c), text.isNotEmpty() && d.isNumeric(sheetIndex, r, c))
        }
    }

    override fun mergedRegions(): List<Merged> { if (doc != null) cell(0, 0); return mergedCache }

    fun input(r: Int, c: Int) = doc?.input(sheetIndex, r, c).orEmpty()

    // ---------------- history ----------------

    private fun checkpoint() {
        val d = doc ?: return
        if (undoDisabled) return
        runCatching { d.snapshot() }.onSuccess { undo.addLast(it); if (undo.size > 30) undo.removeFirst(); redo.clear() }
        canUndo = undo.isNotEmpty(); canRedo = false
    }

    /** Runs a model change with an undo checkpoint and a redraw. */
    fun edit(block: (SheetDoc, Int) -> Unit) {
        val d = doc ?: return
        checkpoint()
        block(d, sheetIndex)
        version++
    }

    fun undo() {
        val d = doc ?: return
        val prev = undo.removeLastOrNull() ?: return
        runCatching { d.snapshot() }.onSuccess { redo.addLast(it) }
        d.restore(prev); sheetIndex = sheetIndex.coerceAtMost(d.sheetCount - 1)
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty(); version++
    }

    fun redo() {
        val d = doc ?: return
        val next = redo.removeLastOrNull() ?: return
        runCatching { d.snapshot() }.onSuccess { undo.addLast(it) }
        d.restore(next); sheetIndex = sheetIndex.coerceAtMost(d.sheetCount - 1)
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty(); version++
    }

    // ---------------- edits ----------------

    /** Commits typed text to a cell. Returns an error message. */
    fun commit(r: Int, c: Int, text: String): String? {
        val d = doc ?: return null
        if (d.input(sheetIndex, r, c) == text) return null
        checkpoint()
        val err = d.setInput(sheetIndex, r, c, text)
        if (err != null) { undo.removeLastOrNull(); canUndo = undo.isNotEmpty() }
        version++
        return err
    }

    fun style(ch: StyleChange) = edit { d, s -> d.applyStyle(s, selection, ch) }

    fun clearSelection() = edit { d, s -> d.clear(s, selection) }

    fun selectSheet(i: Int) {
        val d = doc ?: return
        if (i !in 0 until d.sheetCount) return
        d.activeSheet = i; sheetIndex = i
        selection = CellRange.single(0, 0); anchor = 0 to 0
        version++
    }

    fun addSheet() { edit { d, _ -> val i = d.addSheet("Sheet${d.sheetCount + 1}"); d.activeSheet = i; sheetIndex = i } }
    fun renameSheet(i: Int, name: String): String? { var e: String? = null; edit { d, _ -> e = d.renameSheet(i, name) }; return e }
    fun deleteSheet(i: Int): String? { var e: String? = null; edit { d, _ -> e = d.deleteSheet(i); sheetIndex = d.activeSheet }; return e }

    fun charts(): List<ChartInfo> = doc?.let { runCatching { Charts.read(it, sheetIndex) }.getOrDefault(emptyList()) }.orEmpty()

    fun createChart(kind: ChartKind, title: String): String? {
        var e: String? = null
        edit { d, s -> e = Charts.create(d, s, selection, kind, title) }
        return e
    }

    /** Automatic data region around the selection (for sort / filter when one cell is selected). */
    fun dataRegion(): CellRange {
        val d = doc ?: return selection
        if (selection.rows > 1 || selection.cols > 1) return selection
        val s = sheetIndex
        val lastCol = maxOf(0, d.lastCol(s)); val lastRow = maxOf(0, d.lastRow(s))
        fun empty(r: Int, c: Int) = d.display(s, r, c).isEmpty()
        var r1 = selection.r1; var r2 = selection.r1; var c1 = selection.c1; var c2 = selection.c1
        while (r1 > 0 && !empty(r1 - 1, c1)) r1--
        while (r2 < lastRow && !empty(r2 + 1, c1)) r2++
        while (c1 > 0 && (r1..r2).any { !empty(it, c1 - 1) }) c1--
        while (c2 < lastCol && (r1..r2).any { !empty(it, c2 + 1) }) c2++
        return CellRange(r1, c1, r2, c2)
    }

    // ---------------- persistence ----------------

    /** Formats Paper can write for this source. */
    fun writeFormatFor(f: DocFormat): DocFormat = when (f) { DocFormat.XLS -> DocFormat.XLS; DocFormat.CSV -> DocFormat.CSV; else -> DocFormat.XLSX }

    fun prepareWrite() {
        val d = doc ?: return
        runCatching { d.evaluator.evaluateAll() }
        pendingBytes = d.snapshot()
        pendingSheet = sheetIndex
    }
    @Volatile private var pendingSheet = 0

    fun exportPdf(out: OutputStream, onProgress: (Float) -> Unit) {
        val bytes = pendingBytes ?: error(tr("没有可导出的快照"))
        val copy = SheetDoc.fromBytes(bytes, doc!!.isXssf, DocFormat.XLSX)
        try { exportSheetPdf(copy, pendingSheet, copy.sheetName(pendingSheet), out, onProgress) } finally { copy.close() }
    }

    fun write(fmt: DocFormat, out: OutputStream) {
        val bytes = pendingBytes ?: error(tr("没有可保存的快照"))
        val d = doc!!
        when (fmt) {
            DocFormat.CSV -> { val copy = SheetDoc.fromBytes(bytes, d.isXssf, fmt); try { CsvCodec.write(copy, pendingSheet, out, d.textDialect ?: com.paper.core.engine.word.TextDialect.CSV_DEFAULT) } finally { copy.close() } }
            DocFormat.XLSX, DocFormat.XLS -> out.write(bytes)
            else -> error(tr("不支持写入 %s", fmt.label))
        }
    }

    override fun onCleared() { doc?.close() }
}

@Suppress("unused") private fun keepAlign(a: HAlign) = a
