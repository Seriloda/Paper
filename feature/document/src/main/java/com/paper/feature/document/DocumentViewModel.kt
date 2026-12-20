package com.paper.feature.document

import com.paper.core.common.tr
import android.text.Editable
import android.text.SpannableStringBuilder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.paper.core.common.DocFormat
import com.paper.core.engine.word.Block
import com.paper.core.engine.word.PageSetup
import com.paper.core.engine.word.SpanCodec
import com.paper.core.engine.word.WordDocument
import com.paper.core.engine.word.WordIO
import com.paper.core.navigation.DocumentSession
import com.paper.core.storage.PaperServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** One visual section of the document: a run of paragraphs (one EditText) or a single block. */
sealed class Section {
    abstract val id: Long
    class Text(override val id: Long, val editable: Editable) : Section()
    class Table(override val id: Long, val block: Block.Table, val cells: MutableList<MutableList<String>>) : Section()
    class Image(override val id: Long, val block: Block.Image) : Section()
    class Break(override val id: Long, val block: Block.PageBreak) : Section()
    class Locked(override val id: Long, val block: Block.Locked) : Section()
}

class DocumentViewModel(private val path: String, private val sessionId: String?) : ViewModel() {
    private val ids = AtomicLong(1)

    var session by mutableStateOf<DocumentSession?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var loading by mutableStateOf(true); private set
    var draftFound by mutableStateOf<File?>(null)
    val sections = mutableStateListOf<Section>()
    var page by mutableStateOf(PageSetup()); private set
    var notes by mutableStateOf<List<String>>(emptyList()); private set
    var defaultSize = 11f; private set
    private var defaultFont: String? = null
    private var textDialect: com.paper.core.engine.word.TextDialect? = null
    /** Rebuild counter: bumps when sections are recreated (EditTexts must be recreated). */
    var generation by mutableIntStateOf(0); private set

    /** Private copy of the file as loaded: DOCX saves copy untouched XML from here. */
    private var base: File? = null
    var format: DocFormat = DocFormat.DOCX; private set

    /** Model captured on the main thread right before a save/export (read on the IO thread). */
    @Volatile var pendingModel: WordDocument? = null

    var pxPerPt = 2f; private set
    var textColor = 0xFF1D1D1F.toInt(); private set

    // undo/redo: whole-model snapshots (coalesced while typing)
    private val undo = ArrayDeque<WordDocument>()
    private val redo = ArrayDeque<WordDocument>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    private var lastSnapshot: WordDocument? = null

    fun load(pxPerPt: Float) {
        if (session != null || error != null) return
        this.pxPerPt = pxPerPt
        viewModelScope.launch {
            runCatching {
                val s = DocumentSession.open(path, sessionId)
                session = s
                format = s.format
                val draft = s.pendingDraft()
                if (draft != null) { draftFound = draft; return@runCatching }
                loadFrom(s.file, s.format)
            }.onFailure { error = com.paper.core.navigation.OpenErrors.describe(it, tr("文档")); loading = false }
        }
    }

    fun resolveDraft(restore: Boolean) {
        val s = session ?: return
        val d = draftFound ?: return
        draftFound = null
        viewModelScope.launch {
            if (restore) {
                // The draft is in the editor's writable format (or DOCX for converted formats).
                val fmt = if (s.format in WordIO.writable) s.format else DocFormat.DOCX
                runCatching { loadFrom(d, fmt) }.onFailure { error = tr("恢复草稿失败：%s", it.message); loading = false }
                restoredFromDraft = true
            } else {
                s.clearDraft()
                runCatching { loadFrom(s.file, s.format) }.onFailure { error = com.paper.core.navigation.OpenErrors.describe(it, tr("文档")); loading = false }
            }
        }
    }

    var restoredFromDraft = false; private set

    private suspend fun loadFrom(file: File, fmt: DocFormat) {
        val b = withContext(Dispatchers.IO) {
            File(PaperServices.get().tempDir, "base-${System.nanoTime()}.${file.extension.ifEmpty { "bin" }}").also { file.copyTo(it, true) }
        }
        base = b
        format = fmt
        val doc = withContext(Dispatchers.IO) { WordIO.load(b, fmt) }
        page = doc.page
        notes = doc.notes
        defaultSize = doc.defaultSizePt
        defaultFont = doc.defaultFont
        textDialect = doc.textDialect
        setDocument(doc)
        lastSnapshot = doc
        loading = false
    }

    private fun setDocument(doc: WordDocument) {
        sections.clear()
        val run = ArrayList<Block.Paragraph>()
        fun flush() {
            if (run.isNotEmpty()) {
                sections += Section.Text(ids.getAndIncrement(), SpanCodec.toSpannable(run.toList(), pxPerPt, textColor, defaultSize))
                run.clear()
            }
        }
        for (b in doc.blocks) {
            when (b) {
                is Block.Paragraph -> run += b
                is Block.Table -> { flush(); sections += Section.Table(ids.getAndIncrement(), b, b.rows.map { r -> if (b.merged) r.toMutableList() else MutableList(b.cols) { i -> r.getOrElse(i) { "" } } }.toMutableList()) }
                is Block.Image -> { flush(); sections += Section.Image(ids.getAndIncrement(), b) }
                is Block.PageBreak -> { flush(); sections += Section.Break(ids.getAndIncrement(), b) }
                is Block.Locked -> { flush(); sections += Section.Locked(ids.getAndIncrement(), b) }
            }
        }
        flush()
        // Always keep an editable text section at the end so the user can type after a table/image.
        if (sections.lastOrNull() !is Section.Text) sections += Section.Text(ids.getAndIncrement(), SpanCodec.toSpannable(listOf(emptyPara()), pxPerPt, textColor, defaultSize))
        if (sections.firstOrNull() !is Section.Text) sections.add(0, Section.Text(ids.getAndIncrement(), SpanCodec.toSpannable(listOf(emptyPara()), pxPerPt, textColor, defaultSize)))
        generation++
    }

    private fun emptyPara() = Block.Paragraph(listOf(com.paper.core.engine.word.TextRun("")), com.paper.core.engine.word.ParaStyle(baseSizePt = defaultSize))

    /** Builds the document model from the live editors (main thread). */
    fun buildModel(dropSynthetic: Boolean = true): WordDocument {
        val blocks = ArrayList<Block>()
        for ((i, s) in sections.withIndex()) {
            when (s) {
                is Section.Text -> {
                    val paras = SpanCodec.fromSpannable(s.editable, pxPerPt, defaultSize)
                    // Drop the synthetic empty paragraph we add around tables/images if it stayed empty.
                    val synthetic = dropSynthetic && paras.size == 1 && paras[0].text.isEmpty() && paras[0].sourceIndex == null && (i == 0 || i == sections.lastIndex) && sections.size > 1
                    if (!synthetic) blocks += paras
                }
                is Section.Table -> blocks += s.block.copy(rows = s.cells.map { it.toList() })
                is Section.Image -> blocks += s.block
                is Section.Break -> blocks += s.block
                is Section.Locked -> blocks += s.block
            }
        }
        if (blocks.isEmpty()) blocks += emptyPara()
        return WordDocument(blocks, page, defaultSize, defaultFont, notes, textDialect)
    }

    /** Serialises [doc] (already snapshotted on the main thread). */
    fun write(doc: WordDocument, fmt: DocFormat, out: java.io.OutputStream) {
        val source = if (fmt == DocFormat.DOCX && format == DocFormat.DOCX) base else null
        WordIO.save(doc, fmt, source, out)
    }

    // ---------------- history ----------------

    /** Call before a discrete change (formatting, insert, delete block). */
    fun checkpoint() {
        val now = buildModel()
        val last = lastSnapshot
        if (last != null && last != now) { undo.addLast(last); if (undo.size > 60) undo.removeFirst(); redo.clear() }
        lastSnapshot = now
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
    }

    /** Coalesced typing checkpoint (called after a pause in typing). */
    fun typingCheckpoint() = checkpoint()

    fun undo(): Boolean {
        checkpoint()
        val prev = undo.removeLastOrNull() ?: return false
        lastSnapshot?.let { redo.addLast(it) }
        lastSnapshot = prev
        setDocument(prev); page = prev.page
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
        return true
    }

    fun redo(): Boolean {
        val next = redo.removeLastOrNull() ?: return false
        lastSnapshot?.let { undo.addLast(it) }
        lastSnapshot = next
        setDocument(next); page = next.page
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
        return true
    }

    // ---------------- structure edits ----------------

    /** Index of the paragraph containing [offset] in section [sectionIdx], counted across all text. */
    private fun blockIndexAt(sectionIdx: Int, offset: Int): Int {
        var n = 0
        for (i in 0 until sectionIdx) n += when (val s = sections[i]) {
            is Section.Text -> SpanCodec.fromSpannable(s.editable, pxPerPt, defaultSize).size
            else -> 1
        }
        val s = sections.getOrNull(sectionIdx) as? Section.Text ?: return n
        val str = s.editable.toString()
        return n + str.substring(0, offset.coerceIn(0, str.length)).count { it == '\n' } + 1
    }

    /** Inserts a block after the paragraph holding the cursor. */
    fun insertBlock(sectionIdx: Int, offset: Int, block: Block) {
        checkpoint()
        val doc = buildModel(dropSynthetic = false)
        val at = blockIndexAt(sectionIdx, offset).coerceIn(0, doc.blocks.size)
        val list = doc.blocks.toMutableList()
        list.add(at, block)
        setDocument(doc.copy(blocks = list))
        checkpoint()
    }

    fun removeSection(id: Long) {
        checkpoint()
        val idx = sections.indexOfFirst { it.id == id }
        if (idx < 0) return
        sections.removeAt(idx)
        val doc = buildModel()
        setDocument(doc)
        checkpoint()
    }

    fun replaceImage(id: Long, newBlock: Block.Image) {
        checkpoint()
        val idx = sections.indexOfFirst { it.id == id }
        if (idx >= 0) sections[idx] = Section.Image(id, newBlock)
        checkpoint()
    }

    fun setTableCell(id: Long, r: Int, c: Int, v: String) {
        val s = sections.firstOrNull { it.id == id } as? Section.Table ?: return
        s.cells[r][c] = v
    }

    fun tableEdit(id: Long, op: String, at: Int) {
        val idx = sections.indexOfFirst { it.id == id }
        val s = sections.getOrNull(idx) as? Section.Table ?: return
        checkpoint()
        val cells = s.cells.map { it.toMutableList() }.toMutableList()
        val cols = cells.firstOrNull()?.size ?: 1
        when (op) {
            "addRow" -> cells.add((at + 1).coerceIn(0, cells.size), MutableList(cols) { "" })
            "delRow" -> if (cells.size > 1) cells.removeAt(at.coerceIn(0, cells.lastIndex))
            "addCol" -> cells.forEach { it.add((at + 1).coerceIn(0, it.size), "") }
            "delCol" -> if (cols > 1) cells.forEach { it.removeAt(at.coerceIn(0, it.lastIndex)) }
        }
        // Structure changed: this table is regenerated on save (sourceSig no longer matches).
        sections[idx] = Section.Table(ids.getAndIncrement(), s.block.copy(rows = cells.map { it.toList() }), cells)
        checkpoint()
    }

    fun changePage(p: PageSetup) { checkpoint(); page = p; checkpoint() }

    /** Rebuild all editors at a new scale (zoom) — model round-trip keeps content intact. */
    fun rescale(newPxPerPt: Float) {
        if (sections.isEmpty()) { pxPerPt = newPxPerPt; return }
        val doc = buildModel()
        pxPerPt = newPxPerPt
        setDocument(doc)
    }

    fun plainText(): String = buildModel().plainText

    override fun onCleared() {
        base?.delete()
    }
}

@Suppress("unused") private fun keep() = SpannableStringBuilder()
