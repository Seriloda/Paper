package com.paper.feature.archive

import com.paper.core.common.tr
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paper.core.common.DocFormat
import com.paper.core.common.FileKind
import com.paper.core.common.Fmt
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.EmptyState
import com.paper.core.design.component.ErrorState
import com.paper.core.design.component.FileTypeIcon
import com.paper.core.design.component.GlassBottomBar
import com.paper.core.design.component.GlassTopBar
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LoadingState
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.ProgressDialog
import com.paper.core.design.component.SegmentedControl
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.TextInputDialog
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.component.glassSource
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.engine.archive.ArchiveCancelled
import com.paper.core.engine.archive.ArchiveEngine
import com.paper.core.engine.archive.ArchiveEntry
import com.paper.core.engine.archive.ArchiveInfo
import com.paper.core.engine.archive.ArchivePasswordException
import com.paper.core.engine.archive.ArchiveSecurityException
import com.paper.core.engine.archive.Cancel
import com.paper.core.engine.archive.Collision
import com.paper.core.navigation.DocumentSession
import com.paper.core.navigation.FolderPickerSheet
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.NoticeBanner
import com.paper.core.navigation.Routes
import com.paper.core.storage.PaperServices
import com.paper.core.storage.Sharing
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ArchiveViewModel(private val path: String, private val sessionId: String?) : ViewModel() {
    var session by mutableStateOf<DocumentSession?>(null); private set
    var info by mutableStateOf<ArchiveInfo?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var needPassword by mutableStateOf<String?>(null)   // reason text when a password is required
    var password: String? = null; private set
    var folder by mutableStateOf("")
    var selection by mutableStateOf(setOf<String>())
    var progress by mutableStateOf<Triple<String, Float?, String?>?>(null)
    var message by mutableStateOf<ToastMessage?>(null)
    private var cancel: Cancel? = null
    /** Action to retry after the user enters a password. */
    private var retry: (() -> Unit)? = null

    val format get() = session?.format ?: DocFormat.ZIP
    /** In-place modification only for local, writable ZIP files. */
    val canModify get() = info?.canModify == true && session?.let { !it.isExternal && it.locationWritable } == true

    fun load() {
        if (session != null && info != null) return
        viewModelScope.launch {
            runCatching {
                val s = session ?: DocumentSession.open(path, sessionId).also { session = it }
                list()
            }.onFailure { error = it.message ?: tr("无法打开压缩包") }
        }
    }

    private suspend fun list() {
        val s = session ?: return
        try {
            info = withContext(Dispatchers.IO) { ArchiveEngine.list(s.file, s.format, password) }
        } catch (e: ArchivePasswordException) {
            retry = { viewModelScope.launch { list() } }
            needPassword = if (password == null) tr("此压缩包的文件名已加密，请输入密码") else tr("密码不正确，请重试")
        } catch (e: Exception) {
            error = when {
                e is OutOfMemoryError -> tr("压缩包过大")
                e.message?.contains("not", true) == true && s.format == DocFormat.RAR -> tr("无法读取此 RAR 文件（可能已损坏或为不支持的分卷格式）")
                else -> tr("无法读取压缩包：%s", e.message ?: tr("文件可能已损坏"))
            }
        }
    }

    fun submitPassword(pw: String) { password = pw; needPassword = null; retry?.invoke() }

    fun children(): List<ArchiveEntry> = info?.let { ArchiveEngine.children(it, folder) }.orEmpty()

    fun extract(selection: Set<String>, dest: File, collision: Collision, onDone: (File, Int, List<String>) -> Unit) {
        val s = session ?: return
        val inf = info ?: return
        val c = Cancel(); cancel = c
        viewModelScope.launch {
            progress = Triple(tr("正在解压…"), 0f, null)
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    ArchiveEngine.extract(s.file, inf, selection, dest, password, collision, stripPrefix = folder, cancel = c) { done, total, name ->
                        progress = Triple(tr("正在解压…"), if (total > 0) done.toFloat() / total else null, name)
                    }
                }
            }
            progress = null
            r.onSuccess { res ->
                res.files.forEach { runCatching { PaperServices.get().files.scan(it) } }
                onDone(dest, res.extracted, res.skipped)
            }.onFailure { e ->
                when (e) {
                    is ArchivePasswordException -> { retry = { extract(selection, dest, collision, onDone) }; needPassword = if (password == null) tr("此压缩包已加密，请输入密码") else tr("密码不正确，请重试") }
                    is ArchiveCancelled -> {
                        // The target folder is always a fresh one: drop it if nothing finished before the cancel.
                        val kept = withContext(Dispatchers.IO) { runCatching { if (dest.walkTopDown().none { it.isFile }) { dest.deleteRecursively(); 0 } else dest.walkTopDown().count { it.isFile } }.getOrDefault(0) }
                        message = ToastMessage(if (kept > 0) tr("已取消解压：保留已完成的 %s 个文件，未完成的文件已清理", kept) else tr("已取消解压，未写入任何文件"))
                    }
                    is ArchiveSecurityException -> message = ToastMessage(tr("已阻止：%s", e.message), isError = true)
                    else -> message = ToastMessage(tr("解压失败：%s", e.message), isError = true)
                }
            }
        }
    }

    fun preview(e: ArchiveEntry, onReady: (File) -> Unit) {
        val s = session ?: return
        val inf = info ?: return
        val c = Cancel(); cancel = c
        viewModelScope.launch {
            progress = Triple(tr("正在准备预览…"), null, e.name)
            val r = runCatching { withContext(Dispatchers.IO) { ArchiveEngine.extractOne(s.file, inf, e, PaperServices.get().tempDir, password, c) } }
            progress = null
            r.onSuccess(onReady).onFailure { ex ->
                when (ex) {
                    is ArchivePasswordException -> { retry = { preview(e, onReady) }; needPassword = if (password == null) tr("此文件已加密，请输入密码") else tr("密码不正确，请重试") }
                    is ArchiveCancelled -> {}
                    else -> message = ToastMessage(tr("无法预览：%s", ex.message), isError = true)
                }
            }
        }
    }

    fun cancelWork() { cancel?.cancelled = true }

    fun addFiles(files: List<File>, zipPassword: String?) {
        val s = session ?: return
        val c = Cancel(); cancel = c
        viewModelScope.launch {
            progress = Triple(tr("正在添加…"), 0f, null)
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    ArchiveEngine.zipAdd(s.file, files, folder, zipPassword, cancel = c) { p -> progress = Triple(tr("正在添加…"), p, null) }
                }
            }
            progress = null
            files.forEach { it.delete() }
            r.onSuccess { message = ToastMessage(tr("已添加 %s 个文件", files.size)); list() }
                .onFailure { message = ToastMessage(if (it is ArchiveCancelled) tr("已取消") else tr("添加失败：%s", it.message), isError = it !is ArchiveCancelled) }
        }
    }

    fun delete(paths: Set<String>) {
        val s = session ?: return
        viewModelScope.launch {
            progress = Triple(tr("正在删除…"), null, null)
            val r = runCatching { withContext(Dispatchers.IO) { ArchiveEngine.zipDelete(s.file, paths.toList()) } }
            progress = null
            selection = emptySet()
            r.onSuccess { message = ToastMessage(tr("已从压缩包删除 %s 项", paths.size)); list() }
                .onFailure { message = ToastMessage(tr("删除失败：%s", it.message), isError = true) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArchiveScreen(path: String, sessionId: String?) {
    val vm: ArchiveViewModel = viewModel(key = "archive:$path:$sessionId") { ArchiveViewModel(path, sessionId) }
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val haze = remember { HazeState() }
    val c = Paper.colors
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(vm.message) { vm.message?.let { toaster(it); vm.message = null } }

    var extractTarget by remember { mutableStateOf<Set<String>?>(null) }
    var pickedDest by remember { mutableStateOf<File?>(null) }
    var more by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Set<String>?>(null) }
    var addPassword by remember { mutableStateOf<List<File>?>(null) }
    val selecting = vm.selection.isNotEmpty()

    BackHandler(enabled = selecting || vm.folder.isNotEmpty()) {
        if (selecting) vm.selection = emptySet() else vm.folder = vm.folder.substringBeforeLast('/', "")
    }

    val addPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        vm.viewModelScope.launch {
            val files = withContext(Dispatchers.IO) {
                uris.mapNotNull { u ->
                    runCatching {
                        val name = com.paper.core.common.sanitizeFileName(PaperServices.get().external.queryName(u) ?: tr("文件"))
                        val dir = File(PaperServices.get().tempDir, "zip-add-${System.nanoTime()}").also { it.mkdirs() }
                        File(dir, name).also { f -> context.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } } }
                    }.getOrNull()
                }
            }
            if (vm.info?.encrypted == true) addPassword = files else vm.addFiles(files, null)
        }
    }

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val session = vm.session
    val info = vm.info

    Box(Modifier.fillMaxSize().background(c.bg)) {
        when {
            vm.error != null -> ErrorState(tr("无法打开压缩包"), vm.error, modifier = Modifier.padding(top = 120.dp))
            info == null -> LoadingState(tr("正在读取压缩包…"))
            else -> {
                val items = vm.children()
                LazyColumn(Modifier.fillMaxSize().glassSource(haze), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = topInset + 60.dp, bottom = 120.dp + navInset)) {
                    item {
                        session?.locationNote?.let { NoticeBanner(it) }
                        info.note?.let { NoticeBanner(it) }
                        if (info.encrypted) NoticeBanner(tr("此压缩包包含加密文件，解压或预览时需要密码。密码不会被保存。"))
                        // breadcrumbs
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val parts = listOf("" to (session?.displayName ?: tr("压缩包"))) + vm.folder.split('/').filter { it.isNotEmpty() }.runningReduce { a, b -> "$a/$b" }.map { it to it.substringAfterLast('/') }
                            parts.forEachIndexed { i, (p, n) ->
                                if (i > 0) Icon(PaperIcons.ChevronRight, null, tint = c.text4, modifier = Modifier.size(14.dp))
                                Text(n, style = PaperType.subhead.copy(fontWeight = if (i == parts.lastIndex) FontWeight.SemiBold else null), color = if (i == parts.lastIndex) c.text else c.accentLink,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { vm.folder = p; vm.selection = emptySet() }.padding(horizontal = 6.dp, vertical = 6.dp), maxLines = 1)
                            }
                        }
                        Text(tr("%s · %s 个文件 · 解压后约 %s", info.format.label, info.entries.count { !it.isDirectory }, Fmt.size(info.entries.sumOf { it.size.coerceAtLeast(0) })), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 22.dp, vertical = 2.dp))
                    }
                    if (items.isEmpty()) item { EmptyState(PaperIcons.Archive, tr("空文件夹"), tr("此文件夹中没有内容"), modifier = Modifier.padding(top = 60.dp)) }
                    items(items, key = { it.path }) { e ->
                        val sel = e.path in vm.selection
                        val kind = if (e.isDirectory) FileKind.FOLDER else DocFormat.fromName(e.name).kind
                        Row(
                            Modifier.fillMaxWidth().background(if (sel) c.accentSoft else Color.Transparent)
                                .combinedClickable(
                                    onClick = {
                                        when {
                                            selecting -> vm.selection = if (sel) vm.selection - e.path else vm.selection + e.path
                                            e.unsafe -> vm.message = ToastMessage(tr("此条目的路径指向压缩包之外（%s），为安全起见不会解压或预览", e.path), isError = true)
                                            e.isDirectory -> vm.folder = e.path
                                            else -> vm.preview(e) { f -> nav.open(f) }
                                        }
                                    },
                                    onLongClick = { vm.selection = vm.selection + e.path },
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (selecting) Box(Modifier.padding(end = 12.dp).size(22.dp).clip(CircleShape).background(if (sel) c.accent else Color.Transparent)
                                .then(if (!sel) Modifier.background(Color.Transparent) else Modifier), contentAlignment = Alignment.Center) {
                                if (sel) Icon(PaperIcons.Check, null, tint = Color.White, modifier = Modifier.size(14.dp)) else Icon(PaperIcons.Circle, null, tint = c.text4, modifier = Modifier.size(22.dp))
                            }
                            FileTypeIcon(kind, size = 40.dp)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(e.name, style = PaperType.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (e.encrypted) Icon(PaperIcons.Lock, tr("已加密"), tint = c.text3, modifier = Modifier.padding(start = 4.dp).size(13.dp))
                                }
                                val meta = if (e.isDirectory) tr("%s 项 · %s", ArchiveEngine.children(info, e.path).size, Fmt.size(ArchiveEngine.folderSize(info, e.path)))
                                else listOfNotNull(if (e.size >= 0) Fmt.size(e.size) else null, if (e.modified > 0) Fmt.date(e.modified) else null).joinToString(" · ")
                                if (e.unsafe) Text(tr("不安全的路径：解压时会跳过"), style = PaperType.meta, color = c.danger, maxLines = 1)
                                else Text(meta, style = PaperType.meta, color = c.text3, maxLines = 1)
                            }
                            if (e.isDirectory && !selecting) Icon(PaperIcons.ChevronRight, null, tint = c.text4, modifier = Modifier.size(16.dp))
                        }
                        Hairline(startIndent = 68.dp)
                    }
                }
            }
        }

        GlassTopBar(
            title = if (selecting) tr("已选择 %s 项", vm.selection.size) else (vm.folder.substringAfterLast('/').ifEmpty { session?.displayName ?: tr("压缩包") }),
            state = haze,
            navigationIcon = {
                IconAction(if (selecting) PaperIcons.Close else PaperIcons.ChevronLeft, if (selecting) tr("取消选择") else tr("返回"), {
                    when { selecting -> vm.selection = emptySet(); vm.folder.isNotEmpty() -> vm.folder = vm.folder.substringBeforeLast('/', ""); else -> nav.back() }
                })
            },
            actions = {
                if (info != null) {
                    if (selecting) {
                        val all = vm.children().map { it.path }.toSet()
                        Text(if (vm.selection.containsAll(all)) tr("取消全选") else tr("全选"), style = PaperType.subhead, color = c.accentLink,
                            modifier = Modifier.clip(RoundedCornerShape(50)).clickable { vm.selection = if (vm.selection.containsAll(all)) emptySet() else all }.padding(10.dp))
                    } else IconAction(PaperIcons.More, tr("更多"), { more = true })
                }
            },
        )

        if (info != null) Box(Modifier.align(Alignment.BottomCenter)) {
            GlassBottomBar(haze, floating = true) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (selecting) {
                            PaperButton(tr("解压所选"), { extractTarget = vm.selection }, Modifier.weight(1f), icon = PaperIcons.Download)
                            if (vm.canModify) PaperButton(tr("删除"), { confirmDelete = vm.selection }, Modifier.weight(1f), style = ButtonStyle.Destructive, icon = PaperIcons.Trash)
                        } else {
                            PaperButton(if (vm.folder.isEmpty()) tr("全部解压") else tr("解压此文件夹"), { extractTarget = if (vm.folder.isEmpty()) emptySet() else setOf(vm.folder) }, Modifier.weight(1f), icon = PaperIcons.Download)
                        }
                    }
                }
            }
        }
    }

    vm.progress?.let { (title, p, detail) -> ProgressDialog(title, p, detail, onCancel = { vm.cancelWork() }) }

    vm.needPassword?.let { reason ->
        TextInputDialog(tr("需要密码"), initial = "", label = tr("密码"), message = reason, isPassword = true, confirmText = tr("确定"),
            onDismiss = { vm.needPassword = null }, onConfirm = { vm.submitPassword(it) })
    }

    extractTarget?.let { sel ->
        val start = session?.let { s -> if (!s.isExternal && s.locationWritable) s.file.parentFile else null } ?: PaperServices.get().files.defaultSaveDir()
        FolderPickerSheet(tr("解压到"), start, onDismiss = { extractTarget = null }, confirmText = tr("解压到此处")) { dest ->
            extractTarget = null
            pickedDest = dest
            val folderName = (if (sel.size == 1) sel.first().substringAfterLast('/') else null) ?: session?.baseName ?: tr("解压")
            // Extract into a sub-folder named after the archive/selection to avoid scattering files.
            val target = uniqueDir(File(dest, com.paper.core.common.sanitizeFileName(if (sel.isEmpty()) session?.baseName ?: tr("解压") else folderName.substringBeforeLast('.').ifEmpty { folderName })))
            vm.extract(sel, target, Collision.RENAME) { d, n, skipped ->
                vm.selection = emptySet()
                val msg = if (skipped.isEmpty()) tr("已解压 %s 个文件到 %s", n, d.name) else tr("已解压 %s 个文件，%s 个因安全原因跳过", n, skipped.size)
                toaster(ToastMessage(msg, tr("打开"), onAction = { nav.navigate(Routes.browse(d.absolutePath)) }))
            }
        }
    }

    if (more && info != null) PaperSheet(onDismiss = { more = false }, title = session?.displayName) {
        SheetAction(tr("全部解压…"), PaperIcons.Download) { more = false; extractTarget = emptySet() }
        SheetAction(tr("选择项目"), PaperIcons.CheckCircle) { more = false; vm.children().firstOrNull()?.let { vm.selection = setOf(it.path) } }
        if (info.format == DocFormat.ZIP) {
            SheetAction(tr("添加文件…"), PaperIcons.Plus, enabled = vm.canModify, detail = if (!vm.canModify) tr("外部或只读文件不可修改，请先解压后重新压缩") else null) { more = false; addPicker.launch(arrayOf("*/*")) }
        } else {
            SheetAction(tr("添加或删除条目"), PaperIcons.Plus, enabled = false, detail = tr("%s 仅支持浏览和解压；创建压缩包请使用 ZIP", info.format.label)) {}
        }
        SheetAction(tr("分享压缩包"), PaperIcons.Share) { more = false; session?.let { Sharing.share(context, listOf(it.file)) } }
        Text(tr("安全说明：Paper 会拦截路径穿越（../）、压缩炸弹、超量条目和存储空间不足；同名文件自动重命名，绝不覆盖已有文件。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(20.dp))
    }

    confirmDelete?.let { paths ->
        PaperDialog(tr("从压缩包删除 %s 项？", paths.size), message = tr("此操作会直接修改压缩包文件，无法撤销。"), onDismiss = { confirmDelete = null }, confirmText = tr("删除"), destructive = true,
            onConfirm = { confirmDelete = null; vm.delete(paths) })
    }
    addPassword?.let { files ->
        var mode by remember { mutableStateOf(0) }
        var pw by remember { mutableStateOf("") }
        PaperDialog(tr("添加的文件是否加密？"), onDismiss = { addPassword = null; files.forEach { it.delete() } }, confirmText = tr("添加"), confirmEnabled = mode == 0 || pw.length >= 4,
            onConfirm = { addPassword = null; vm.addFiles(files, if (mode == 1) pw else null) }) {
            SegmentedControl(listOf(0 to tr("不加密"), 1 to tr("AES 加密")), mode, { mode = it }, Modifier.fillMaxWidth())
            if (mode == 1) com.paper.core.design.component.LabeledField(tr("密码"), pw, { pw = it }, Modifier.padding(top = 10.dp), isPassword = true)
        }
    }
    @Suppress("UNUSED_VARIABLE") val u = pickedDest
}

private fun uniqueDir(f: File): File {
    if (!f.exists()) return f
    var i = 2
    while (true) { val c = File(f.parentFile, "${f.name} $i"); if (!c.exists()) return c; i++ }
}
