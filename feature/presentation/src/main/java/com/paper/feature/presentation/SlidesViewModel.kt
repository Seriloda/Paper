package com.paper.feature.presentation

import com.paper.core.common.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.paper.core.common.DocFormat
import com.paper.core.engine.slides.Box
import com.paper.core.engine.slides.PptxDoc
import com.paper.core.engine.slides.SlideData
import com.paper.core.engine.slides.SlideElement
import com.paper.core.engine.slides.SlideRenderer
import com.paper.core.navigation.DocumentSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

class SlidesViewModel(private val path: String, private val sessionId: String?) : ViewModel() {
    var session by mutableStateOf<DocumentSession?>(null); private set
    var doc by mutableStateOf<PptxDoc?>(null); private set
    var renderer by mutableStateOf<SlideRenderer?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var draftFound by mutableStateOf<File?>(null)
    var restoredFromDraft = false; private set

    var version by mutableIntStateOf(0); private set
    var current by mutableIntStateOf(0)
    var selectedId by mutableStateOf<Int?>(null)

    private val undo = ArrayDeque<ByteArray>()
    private val redo = ArrayDeque<ByteArray>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    private var undoDepth = 20
    var undoNote by mutableStateOf<String?>(null); private set

    @Volatile var pendingBytes: ByteArray? = null

    private val cache = HashMap<Int, SlideData>()
    private var cacheVersion = -1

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

    private fun friendly(t: Throwable) = com.paper.core.navigation.OpenErrors.describe(t, tr("演示文稿"))

    private suspend fun open(file: File, format: DocFormat) {
        val d = withContext(Dispatchers.IO) { PptxDoc.load(file, format) }
        val size = file.length()
        undoDepth = when { size < 8_000_000 -> 20; size < 40_000_000 -> 4; else -> 0 }
        if (undoDepth == 0) undoNote = tr("演示文稿较大，已关闭撤销以节省内存")
        install(d)
    }

    private fun install(d: PptxDoc) {
        doc?.let { old -> if (old !== d) old.close() }
        doc = d
        renderer = SlideRenderer(d)
        current = current.coerceIn(0, maxOf(0, d.slideCount - 1))
        version++
    }

    fun resolveDraft(restore: Boolean) {
        val s = session ?: return
        val d = draftFound ?: return
        draftFound = null
        viewModelScope.launch {
            runCatching {
                if (restore) { open(d, DocFormat.PPTX); restoredFromDraft = true }
                else { s.clearDraft(); open(s.file, s.format) }
            }.onFailure { error = friendly(it) }
        }
    }

    fun slide(i: Int): SlideData {
        if (cacheVersion != version) { cache.clear(); cacheVersion = version }
        return cache.getOrPut(i) { runCatching { doc!!.read(i) }.getOrElse { SlideData(i, com.paper.core.engine.slides.Background(0xFFFFFFFF.toInt(), null, false), emptyList(), "", false) } }
    }

    fun selected(): SlideElement? = selectedId?.let { id -> slide(current).elements.firstOrNull { it.id == id } }

    /** Model change with undo checkpoint. [structural] clears the renderer's picture cache. */
    fun edit(structural: Boolean = false, block: (PptxDoc) -> Unit) {
        val d = doc ?: return
        if (undoDepth > 0) runCatching { d.snapshot() }.onSuccess { undo.addLast(it); while (undo.size > undoDepth) undo.removeFirst(); redo.clear() }
        block(d)
        if (structural) renderer?.clearCache()
        canUndo = undo.isNotEmpty(); canRedo = false
        version++
    }

    fun undo() {
        val d = doc ?: return
        val prev = undo.removeLastOrNull() ?: return
        runCatching { d.snapshot() }.onSuccess { redo.addLast(it) }
        install(PptxDoc.fromBytes(prev, d.sourceFormat))
        selectedId = null
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
    }

    fun redo() {
        val d = doc ?: return
        val next = redo.removeLastOrNull() ?: return
        runCatching { d.snapshot() }.onSuccess { undo.addLast(it) }
        install(PptxDoc.fromBytes(next, d.sourceFormat))
        selectedId = null
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
    }

    fun moveElement(id: Int, box: Box) = edit { it.setBox(current, id, box) }

    fun prepareWrite() { pendingBytes = doc?.snapshot() }

    fun write(out: OutputStream) { out.write(pendingBytes ?: error(tr("没有可保存的快照"))) }

    fun exportPdf(out: OutputStream, onProgress: (Float) -> Unit) {
        val bytes = pendingBytes ?: error(tr("没有可导出的快照"))
        val copy = PptxDoc.fromBytes(bytes, DocFormat.PPTX)
        try { SlideRenderer(copy).exportPdf(out, onProgress) } finally { copy.close() }
    }

    override fun onCleared() { doc?.close() }
}

/** Returns a copy of [e] placed at [box]. */
fun SlideElement.withBox(box: Box): SlideElement = when (this) {
    is SlideElement.Shape -> copy(box = box)
    is SlideElement.Picture -> copy(box = box)
    is SlideElement.Table -> copy(box = box)
    is SlideElement.Line -> copy(box = box)
    is SlideElement.Group -> copy(box = box)
    is SlideElement.Unsupported -> copy(box = box)
}
