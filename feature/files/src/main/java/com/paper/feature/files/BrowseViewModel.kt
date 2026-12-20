package com.paper.feature.files

import com.paper.core.common.tr
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.paper.core.common.DocFormat
import com.paper.core.design.component.ToastMessage
import com.paper.core.engine.archive.ArchiveEngine
import com.paper.core.engine.archive.Cancel
import com.paper.core.storage.AppSettings
import com.paper.core.storage.Category
import com.paper.core.storage.FileItem
import com.paper.core.storage.PaperServices
import com.paper.core.storage.SortBy
import com.paper.core.storage.ViewMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Files cut/copied for pasting into another folder (Finder-style). */
object FileClipboard {
    val files = MutableStateFlow<List<File>>(emptyList())
    val isCut = MutableStateFlow(false)
    fun set(list: List<File>, cut: Boolean) { files.value = list; isCut.value = cut }
    fun clear() { files.value = emptyList() }
}

data class OpProgress(val title: String, val fraction: Float?, val detail: String?, val cancel: (() -> Unit)?)

/**
 * One folder or category listing. Mutations go through FileRepository; trash operations are
 * undoable from the toast.
 */
class BrowseViewModel(val path: String?, val category: Category?) : ViewModel() {
    private val s = PaperServices.get()
    private val repo = s.files

    val dir: File? = if (category == null || category == Category.ALL) File(path?.takeIf { it.isNotEmpty() } ?: repo.browseRoot.absolutePath) else null

    val settings: StateFlow<AppSettings> = s.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val favorites: StateFlow<Set<String>> = repo.observeFavoritePaths().map { it.toSet() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val raw = MutableStateFlow<List<FileItem>>(emptyList())
    val loading = MutableStateFlow(true)
    val error = MutableStateFlow<String?>(null)
    val selection = MutableStateFlow<Set<String>>(emptySet())
    val progress = MutableStateFlow<OpProgress?>(null)
    val toast = MutableStateFlow<ToastMessage?>(null)

    /** Sorted per settings (categories keep recency order unless the user changes sort). */
    val items: StateFlow<List<FileItem>> = combine(raw, settings) { list, st ->
        if (category == Category.RECENT) list else repo.sort(list, st.sortBy, st.sortAscending, st.foldersFirst)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var loadJob: Job? = null

    init {
        if (category == Category.FAVORITES) viewModelScope.launch {
            repo.observeFavorites().collect { favs -> raw.value = favs.map { File(it.path) }.filter { it.exists() }.map { FileItem.of(it, true) }; loading.value = false }
        } else if (category == Category.RECENT) viewModelScope.launch {
            repo.observeRecents().collect { rec -> raw.value = rec.mapNotNull { r -> r.path?.let { File(it) }?.takeIf { it.exists() && r.uri == null } }.map { FileItem.of(it) }; loading.value = false }
        } else refresh()
        dir?.let { d -> viewModelScope.launch { runCatching { repo.recordFolder(d) } } }
    }

    fun refresh() {
        if (category == Category.FAVORITES || category == Category.RECENT) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            loading.value = raw.value.isEmpty()
            error.value = null
            runCatching {
                if (dir != null) repo.list(dir, settings.value.showHidden, settings.value.sortBy, settings.value.sortAscending, settings.value.foldersFirst)
                else repo.category(category!!)
            }.onSuccess { raw.value = it }.onFailure { error.value = it.message ?: tr("无法读取") }
            loading.value = false
            selection.value = selection.value.filter { p -> raw.value.any { it.path == p } }.toSet()
        }
    }

    // ---------- selection ----------
    fun toggle(item: FileItem) { selection.value = selection.value.let { if (item.path in it) it - item.path else it + item.path } }
    fun selectAll() { selection.value = if (selection.value.size == items.value.size) emptySet() else items.value.map { it.path }.toSet() }
    fun clearSelection() { selection.value = emptySet() }
    fun selectedFiles(): List<File> = items.value.filter { it.path in selection.value }.map { it.file }

    // ---------- settings ----------
    fun setViewMode(v: ViewMode) = viewModelScope.launch { s.settings.setViewMode(v) }
    fun setSort(by: SortBy, asc: Boolean) = viewModelScope.launch { s.settings.setSort(by, asc) }
    fun setFoldersFirst(v: Boolean) = viewModelScope.launch { s.settings.setFoldersFirst(v) }

    // ---------- operations ----------
    private fun run(title: String, block: suspend ((Long, Long, String) -> Unit) -> String?) {
        viewModelScope.launch {
            progress.value = OpProgress(title, null, null, null)
            val msg = runCatching { block { done, total, name -> progress.value = OpProgress(title, if (total > 0) done.toFloat() / total else null, name, null) } }
            progress.value = null
            msg.onSuccess { m -> if (m != null) toast.value = ToastMessage(m) }.onFailure { toast.value = ToastMessage(it.message ?: tr("操作失败"), isError = true) }
            clearSelection()
            refresh()
        }
    }

    fun createFolder(name: String, onCreated: (File) -> Unit = {}) = viewModelScope.launch {
        runCatching { repo.createFolder(dir ?: return@launch, name) }
            .onSuccess { refresh(); onCreated(it) }.onFailure { toast.value = ToastMessage(it.message ?: tr("创建失败"), isError = true) }
    }

    fun rename(item: FileItem, name: String) = viewModelScope.launch {
        runCatching { repo.rename(item.file, name) }.onSuccess { refresh() }.onFailure { toast.value = ToastMessage(it.message ?: tr("重命名失败"), isError = true) }
    }

    fun trash(files: List<File>) = viewModelScope.launch {
        runCatching { repo.moveToTrash(files) }
            .onSuccess { ids ->
                toast.value = ToastMessage(tr("已移到回收站（%s 项）", ids.size), tr("撤销"), onAction = { undoTrash(ids) })
                clearSelection(); refresh()
            }
            .onFailure { toast.value = ToastMessage(it.message ?: tr("删除失败"), isError = true); refresh() }
    }

    private fun undoTrash(ids: List<Long>) = viewModelScope.launch {
        ids.forEach { runCatching { repo.restore(it) } }
        refresh()
    }

    fun copyTo(files: List<File>, dest: File) = run(tr("正在拷贝…")) { p -> val r = repo.copy(files, dest, progress = p); tr("已拷贝 %s 项到 %s", r.size, dest.name) }
    fun moveTo(files: List<File>, dest: File) = run(tr("正在移动…")) { p -> val r = repo.move(files, dest, progress = p); tr("已移动 %s 项到 %s", r.size, dest.name) }

    fun paste() {
        val d = dir ?: return
        val files = FileClipboard.files.value.filter { it.exists() }
        if (files.isEmpty()) return
        if (FileClipboard.isCut.value) { moveTo(files, d); FileClipboard.clear() } else copyTo(files, d)
    }

    fun duplicate(item: FileItem) = run(tr("正在创建副本…")) { p ->
        val r = repo.copy(listOf(item.file), item.file.parentFile!!, progress = p); tr("已创建 %s", r.firstOrNull()?.name ?: tr("副本"))
    }

    fun setFavorite(files: List<File>, fav: Boolean) = viewModelScope.launch {
        files.forEach { repo.setFavorite(it, fav) }
        toast.value = ToastMessage(if (fav) tr("已收藏") else tr("已取消收藏"))
        clearSelection()
    }

    /** Compresses into "<name>.zip" (or "归档.zip") next to the sources. */
    fun compress(files: List<File>) {
        val parent = files.first().parentFile ?: return
        val base = if (files.size == 1) files.first().nameWithoutExtension.ifEmpty { files.first().name } else tr("归档")
        val target = repo.uniqueFile(parent, "$base.zip")
        val cancel = Cancel()
        viewModelScope.launch {
            progress.value = OpProgress(tr("正在压缩…"), 0f, target.name) { cancel.cancelled = true }
            val r = runCatching {
                withContext(Dispatchers.IO) { ArchiveEngine.createZip(target, files, null, cancel) { f -> progress.value = OpProgress(tr("正在压缩…"), f, target.name) { cancel.cancelled = true } } }
            }
            progress.value = null
            r.onSuccess { repo.scan(target); toast.value = ToastMessage(tr("已压缩为 %s", target.name)) }
                .onFailure { target.delete(); toast.value = ToastMessage(if (cancel.cancelled) tr("已取消压缩") else tr("压缩失败：%s", it.message), isError = !cancel.cancelled) }
            clearSelection(); refresh()
        }
    }

    suspend fun sizeOf(item: FileItem): Long = withContext(Dispatchers.IO) { repo.sizeOf(item.file) }

    fun isArchive(item: FileItem) = item.format.kind == com.paper.core.common.FileKind.ARCHIVE && item.format != DocFormat.UNKNOWN
}
