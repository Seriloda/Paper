package com.paper.feature.pdf

import com.paper.core.common.tr
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.paper.core.engine.pdf.DisplayAnnot
import com.paper.core.engine.pdf.FormField
import com.paper.core.engine.pdf.NRect
import com.paper.core.engine.pdf.OutlineItem
import com.paper.core.engine.pdf.PdfEdit
import com.paper.core.engine.pdf.PdfEngine
import com.paper.core.engine.pdf.PdfPasswordException
import com.paper.core.engine.pdf.SearchHit
import com.paper.core.navigation.DocumentSession
import com.paper.core.storage.PaperServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Executors

/** Wraps the system PdfRenderer (single-threaded by contract) with a bitmap cache. */
class PageRenderer(file: File) : Closeable {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)
    private val executor = Executors.newSingleThreadExecutor()
    private val dispatcher = executor.asCoroutineDispatcher()
    private val lock = Mutex()
    val count: Int = renderer.pageCount
    /** Page sizes in points (as displayed, rotation applied); 0 until measured. */
    val widths = FloatArray(count)
    val heights = FloatArray(count)
    private val cache = object : LruCache<String, Bitmap>(64 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    @Volatile private var closed = false

    suspend fun measureAll() = withContext(dispatcher) {
        lock.withLock {
            for (i in 0 until count) {
                if (closed) return@withLock
                if (widths[i] > 0) continue
                renderer.openPage(i).use { p -> widths[i] = p.width.toFloat(); heights[i] = p.height.toFloat() }
            }
        }
    }

    fun ratio(i: Int): Float {
        val w = widths.getOrElse(i) { 0f }; val h = heights.getOrElse(i) { 0f }
        if (w > 0 && h > 0) return h / w
        val firstW = widths.firstOrNull { it > 0 } ?: return 1.4142f
        return heights[widths.indexOfFirst { it == firstW }] / firstW
    }

    fun cached(i: Int, widthPx: Int): Bitmap? = cache.get("$i:$widthPx")

    suspend fun render(i: Int, widthPx: Int): Bitmap? = withContext(dispatcher) {
        cache.get("$i:$widthPx")?.let { return@withContext it }
        lock.withLock {
            if (closed) return@withLock null
            runCatching {
                renderer.openPage(i).use { p ->
                    widths[i] = p.width.toFloat(); heights[i] = p.height.toFloat()
                    val w = widthPx.coerceIn(16, 4096)
                    val h = (w * p.height.toFloat() / p.width).toInt().coerceIn(16, 6000)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    cache.put("$i:$widthPx", bmp)
                    bmp
                }
            }.getOrNull()
        }
    }

    override fun close() {
        closed = true
        // Close on the render thread so an in-flight render finishes first.
        executor.execute { runCatching { renderer.close() }; runCatching { pfd.close() } }
        executor.shutdown()
        cache.evictAll()
    }
}

enum class ViewMode { CONTINUOUS, SINGLE, DOUBLE }
enum class Tool { NONE, HIGHLIGHT, UNDERLINE, STRIKE, INK, TEXT, TEXTBOX, SIGNATURE, IMAGE }

class PdfViewModel(private val path: String, private val sessionId: String?) : ViewModel() {
    var session by mutableStateOf<DocumentSession?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var needPassword by mutableStateOf(false); private set
    var passwordError by mutableStateOf<String?>(null); private set
    var password: String? = null; private set
    var draftFound by mutableStateOf<File?>(null)
    var restoredFromDraft = false; private set

    private var current: File? = null
    var renderer by mutableStateOf<PageRenderer?>(null); private set
    var gen by mutableIntStateOf(0); private set
    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<Pair<String, Boolean>?>(null)
    var dirtyTick by mutableIntStateOf(0); private set

    val pending = mutableStateListOf<PdfEdit>()
    private val undoFiles = ArrayDeque<File>()
    var canUndoFile by mutableStateOf(false); private set

    var outline by mutableStateOf<List<OutlineItem>?>(null); private set
    var fields by mutableStateOf<List<FormField>>(emptyList()); private set
    private val annots = HashMap<Int, List<DisplayAnnot>>()
    private var annotsGen = -1
    private val charCache = HashMap<Int, List<NRect>>()
    var hits by mutableStateOf<List<SearchHit>>(emptyList()); private set
    var searching by mutableStateOf<String?>(null); private set

    private val temps = ArrayList<File>()
    private fun temp(): File = File(PaperServices.get().tempDir, "pdf-${System.nanoTime()}.pdf").also { synchronized(temps) { temps += it } }

    val pageCount get() = renderer?.count ?: 0

    fun load() {
        if (session != null || error != null) return
        viewModelScope.launch {
            runCatching {
                val s = DocumentSession.open(path, sessionId)
                session = s
                val draft = s.pendingDraft()
                if (draft != null) { draftFound = draft; return@runCatching }
                start(s.file)
            }.onFailure { error = com.paper.core.navigation.OpenErrors.describe(it, "PDF") }
        }
    }

    fun resolveDraft(restore: Boolean) {
        val s = session ?: return
        val d = draftFound ?: return
        draftFound = null
        viewModelScope.launch {
            runCatching {
                if (restore) { start(d); restoredFromDraft = true } else { s.clearDraft(); start(s.file) }
            }.onFailure { error = com.paper.core.navigation.OpenErrors.describe(it, "PDF") }
        }
    }

    private suspend fun start(src: File) {
        val t = temp()
        withContext(Dispatchers.IO) {
            src.copyTo(t, true)
            // Minimal sanity check: header within first KB.
            val head = t.inputStream().use { val b = ByteArray(1024); val n = it.read(b); String(b, 0, maxOf(0, n), Charsets.ISO_8859_1) }
            if (!head.contains("%PDF")) error(tr("文件不是有效的 PDF 或已损坏"))
        }
        current = t
        val encrypted = withContext(Dispatchers.IO) { PdfEngine.isEncrypted(t) }
        if (encrypted) { needPassword = true; return }
        refreshDisplay()
    }

    fun submitPassword(pw: String) {
        val f = current ?: return
        viewModelScope.launch {
            passwordError = null
            val out = temp()
            val r = runCatching { withContext(Dispatchers.IO) { PdfEngine.decrypt(f, pw, out) } }
            r.onSuccess { password = pw; needPassword = false; openRenderer(out) }
                .onFailure { passwordError = if (it is PdfPasswordException) tr("密码不正确") else (it.message ?: tr("无法解密")) }
        }
    }

    /** Re-opens the system renderer on the current file (decrypting to a temp copy if needed). */
    private suspend fun refreshDisplay() {
        val f = current ?: return
        val pw = password
        val display = if (pw != null) temp().also { out -> withContext(Dispatchers.IO) { PdfEngine.decrypt(f, pw, out) } } else f
        openRenderer(display)
    }

    private var displayFile: File? = null

    private suspend fun openRenderer(display: File) {
        val r = try {
            withContext(Dispatchers.IO) { PageRenderer(display) }
        } catch (e: Exception) {
            error = tr("系统 PDF 渲染器无法打开此文件（可能已损坏或使用了不支持的特性）"); return
        }
        renderer?.close()
        displayFile = display
        renderer = r
        annots.clear(); charCache.clear(); outline = null; hits = emptyList()
        gen++
        viewModelScope.launch { r.measureAll(); gen++ }
        viewModelScope.launch { fields = withContext(Dispatchers.IO) { PdfEngine.formFields(display) } }
    }

    // ---------------- reading helpers ----------------

    fun annotations(page: Int, onReady: () -> Unit): List<DisplayAnnot> {
        if (annotsGen != gen) { annots.clear(); annotsGen = gen }
        annots[page]?.let { return it }
        val f = displayFile ?: return emptyList()
        annots[page] = emptyList()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { PdfEngine.displayAnnotations(f, page) }
            annots[page] = list
            if (list.isNotEmpty()) onReady()
        }
        return emptyList()
    }

    suspend fun charRects(page: Int): List<NRect> {
        charCache[page]?.let { return it }
        val f = displayFile ?: return emptyList()
        val r = withContext(Dispatchers.IO) { PdfEngine.charRects(f, page) }
        charCache[page] = r
        return r
    }

    fun loadOutline() {
        if (outline != null) return
        val f = displayFile ?: return
        viewModelScope.launch { outline = withContext(Dispatchers.IO) { PdfEngine.outline(f) } }
    }

    fun search(q: String) {
        val f = displayFile ?: return
        if (q.isBlank()) { hits = emptyList(); return }
        viewModelScope.launch {
            searching = tr("正在搜索…")
            hits = runCatching { withContext(Dispatchers.IO) { PdfEngine.search(f, q) { p -> searching = tr("正在搜索第 %s 页…", p + 1) } } }.getOrDefault(emptyList())
            searching = null
        }
    }

    // ---------------- editing ----------------

    fun addEdit(e: PdfEdit) { pending += e; dirtyTick++ }

    fun undo() {
        if (pending.isNotEmpty()) { pending.removeAt(pending.lastIndex); dirtyTick++; return }
        val prev = undoFiles.removeLastOrNull() ?: return
        current = prev
        canUndoFile = undoFiles.isNotEmpty()
        viewModelScope.launch { refreshDisplay(); dirtyTick++ }
    }

    val canUndo get() = pending.isNotEmpty() || canUndoFile

    /**
     * Runs a whole-file operation (pending markup is flushed into the file first, so page
     * numbers stay valid). The result becomes the working document; undo restores the previous one.
     */
    fun op(label: String, done: String? = null, block: (inFile: File, out: File, password: String?) -> Unit, after: (() -> Unit)? = null) {
        val src = current ?: return
        val edits = pending.toList()
        val pw = password
        viewModelScope.launch {
            busy = label
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val base = if (edits.isEmpty()) src else temp().also { PdfEngine.applyEdits(src, it, edits, pw) }
                    val out = temp()
                    block(base, out, pw)
                    out
                }
            }
            busy = null
            r.onSuccess { out ->
                undoFiles.addLast(src); while (undoFiles.size > 15) undoFiles.removeFirst()
                canUndoFile = true
                pending.clear()
                current = out
                after?.invoke()
                refreshDisplay()
                dirtyTick++
                done?.let { message = it to false }
            }.onFailure { message = ((if (it is PdfPasswordException) it.message else null) ?: tr("操作失败：%s", it.message)) to true }
        }
    }

    /** Operation producing separate files (split / extract); the working document is unchanged. */
    fun export(label: String, block: (inFile: File, password: String?) -> String) {
        val src = current ?: return
        val edits = pending.toList()
        val pw = password
        viewModelScope.launch {
            busy = label
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val base = if (edits.isEmpty()) src else temp().also { PdfEngine.applyEdits(src, it, edits, pw) }
                    block(base, pw)
                }
            }
            busy = null
            message = r.fold({ it to false }, { tr("操作失败：%s", it.message) to true })
        }
    }

    fun setPasswordAfterProtect(pw: String?) { password = pw }

    // ---------------- persistence ----------------

    @Volatile private var snapEdits: List<PdfEdit> = emptyList()
    @Volatile private var snapFile: File? = null
    @Volatile private var lastWritten: Pair<File, Int>? = null

    fun prepareWrite() { snapEdits = pending.toList(); snapFile = current }

    fun write(out: OutputStream) {
        val src = snapFile ?: error(tr("没有可保存的文件"))
        val edits = snapEdits
        val file = if (edits.isEmpty()) src else temp().also { PdfEngine.applyEdits(src, it, edits, password) }
        lastWritten = file to edits.size
        file.inputStream().use { it.copyTo(out) }
    }

    /** After a successful save the applied markup becomes part of the working file. */
    fun onSaved() {
        val (file, n) = lastWritten ?: return
        lastWritten = null
        if (n == 0 || file == current) return
        current = file
        repeat(minOf(n, pending.size)) { pending.removeAt(0) }
        viewModelScope.launch { refreshDisplay() }
    }

    fun currentFile(): File? = current
    fun displayed(): File? = displayFile

    override fun onCleared() {
        renderer?.close()
        synchronized(temps) { temps.forEach { runCatching { it.delete() } } }
    }
}
