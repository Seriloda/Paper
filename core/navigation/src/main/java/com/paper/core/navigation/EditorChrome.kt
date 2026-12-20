package com.paper.core.navigation

import com.paper.core.common.tr
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.paper.core.common.DocFormat
import com.paper.core.common.Fmt
import com.paper.core.common.sanitizeFileName
import com.paper.core.common.validateFileName
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.GlassTopBar
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LabeledField
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.ProgressDialog
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.storage.AutoSave
import com.paper.core.storage.PaperServices
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.OutputStream

/**
 * Save/exit state shared by all editors.
 * @param nativeFormat the format the editor can write back in place (null = must convert).
 * @param convertFormat the format used when the original format can't be written.
 * @param writer serialises the current document into the requested format.
 */
@Stable
class EditorSaveState(
    val session: DocumentSession,
    val nativeFormat: DocFormat?,
    val convertFormat: DocFormat,
    private val scope: CoroutineScope,
    private val toaster: (ToastMessage) -> Unit,
    private val writer: suspend (DocFormat, OutputStream) -> Unit,
) {
    var dirty by mutableStateOf(false); private set
    var saving by mutableStateOf(false); private set
    var lastSavedAt by mutableStateOf<Long?>(null); private set
    var saveAsReason by mutableStateOf<String?>(null)
    var showUnsavedDialog by mutableStateOf(false)
    var progress by mutableStateOf<Pair<String, Float?>?>(null)
    /** Called on the main thread right before any serialisation (editors snapshot their model here). */
    var beforeWrite: () -> Unit = {}
    internal var exitAfterSave = false
    internal var exit: () -> Unit = {}
    private var editCounter = 0L
    private var savedCounter = 0L

    val canSaveInPlace get() = nativeFormat != null && session.locationWritable

    val statusText: String
        get() = when {
            saving -> tr("正在保存…")
            dirty -> tr("未保存的更改")
            lastSavedAt != null -> tr("已保存 %s", Fmt.date(lastSavedAt!!))
            else -> session.format.label
        }

    fun markDirty() {
        editCounter++
        if (!dirty) { dirty = true; scope.launch { session.markDirty() } }
    }

    private fun blockingWriter(fmt: DocFormat): (OutputStream) -> Unit = { out -> kotlinx.coroutines.runBlocking { writer(fmt, out) } }

    /** Save button. Writes in place when possible, otherwise opens Save As with the reason. */
    fun save(silent: Boolean = false) {
        if (saving) return
        if (nativeFormat == null) {
            saveAsReason = tr("%s 格式无法直接写回，将另存为 %s（.%s）副本，原文件保持不变。", session.format.label, convertFormat.label, convertFormat.extensions.first())
            return
        }
        val counterAtStart = editCounter
        beforeWrite()
        saving = true
        scope.launch {
            val r = session.save(blockingWriter(nativeFormat))
            saving = false
            when (r) {
                is SaveResult.Saved -> {
                    savedCounter = counterAtStart
                    if (editCounter == counterAtStart) dirty = false
                    lastSavedAt = System.currentTimeMillis()
                    if (!silent) toaster(ToastMessage(tr("已保存")))
                    if (exitAfterSave) exit()
                }
                is SaveResult.NeedsSaveAs -> if (!silent) saveAsReason = r.reason
                is SaveResult.Failed -> toaster(ToastMessage(r.message, isError = true))
            }
        }
    }

    /** Save a new file into [dir]. */
    fun saveCopy(dir: File, name: String, fmt: DocFormat, onSaved: (File) -> Unit = {}) {
        beforeWrite()
        saving = true
        val counterAtStart = editCounter
        scope.launch {
            runCatching { session.saveCopy(dir, name, fmt.extensions.first(), blockingWriter(fmt)) }
                .onSuccess { f ->
                    if (editCounter == counterAtStart) dirty = false
                    lastSavedAt = System.currentTimeMillis()
                    saving = false
                    toaster(ToastMessage(tr("已保存到 %s/%s", dir.name, f.name)))
                    onSaved(f)
                    if (exitAfterSave) exit()
                }
                .onFailure { saving = false; toaster(ToastMessage(tr("另存失败：%s", it.message), isError = true)) }
        }
    }

    fun saveToUri(uri: android.net.Uri, fmt: DocFormat) {
        beforeWrite()
        saving = true
        val counterAtStart = editCounter
        scope.launch {
            runCatching { session.saveToUri(uri) { out -> kotlinx.coroutines.runBlocking { writer(fmt, out) } } }
                .onSuccess {
                    if (editCounter == counterAtStart) dirty = false
                    lastSavedAt = System.currentTimeMillis(); saving = false
                    toaster(ToastMessage(tr("已另存为")))
                    if (exitAfterSave) exit()
                }
                .onFailure { saving = false; toaster(ToastMessage(tr("另存失败：%s", it.message), isError = true)) }
        }
    }

    /** Export (e.g. PDF) as a new file next to the document (or Documents/Paper). */
    fun export(ext: String, label: String, onDone: (File) -> Unit, block: suspend (OutputStream, (Float) -> Unit) -> Unit) {
        beforeWrite()
        progress = tr("正在导出 %s…", label) to 0f
        scope.launch {
            runCatching {
                session.saveCopy(session.defaultSaveDir, session.baseName, ext) { out ->
                    kotlinx.coroutines.runBlocking { block(out) { p -> progress = tr("正在导出 %s…", label) to p } }
                }
            }.onSuccess { f -> progress = null; onDone(f) }
                .onFailure { progress = null; toaster(ToastMessage(tr("导出失败：%s", it.message), isError = true)) }
        }
    }

    internal suspend fun writeDraft() { if (dirty) beforeWrite(); if (dirty) session.writeDraft(blockingWriter(nativeFormat ?: convertFormat)) }

    fun requestExit() {
        if (dirty) showUnsavedDialog = true else { session.clearDraft(); exit() }
    }

    fun discardAndExit() { session.clearDraft(); dirty = false; exit() }
}

@Composable
fun rememberEditorSaveState(
    session: DocumentSession,
    nativeFormat: DocFormat?,
    convertFormat: DocFormat,
    writer: suspend (DocFormat, OutputStream) -> Unit,
): EditorSaveState {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    return remember(session) { EditorSaveState(session, nativeFormat, convertFormat, scope, toaster, writer) }
}

/**
 * Hosts the save flow UI for an editor: back interception, unsaved-changes dialog, Save As
 * sheet, autosave (local writable files) and crash-recovery drafts (always).
 */
@Composable
fun EditorSaveHost(state: EditorSaveState, onExit: () -> Unit) {
    state.exit = onExit
    val settings by PaperServices.get().settings.settings.collectAsState(initial = null)
    BackHandler(enabled = true) { state.requestExit() }

    // Crash-recovery drafts every 20 s while dirty; autosave to the file when allowed.
    LaunchedEffect(state, settings?.autoSave) {
        val auto = settings?.autoSave ?: AutoSave.OFF
        var sinceAuto = 0
        while (true) {
            delay(20_000)
            if (!state.dirty || state.saving) continue
            state.writeDraft()
            sinceAuto += 20
            if (auto != AutoSave.OFF && sinceAuto >= auto.seconds && state.canSaveInPlace && !state.session.isExternal) {
                sinceAuto = 0
                state.save(silent = true)
            }
        }
    }

    if (state.showUnsavedDialog) {
        PaperDialog(
            title = tr("保存更改？"),
            message = tr("“%s”有未保存的更改。", state.session.displayName) + (state.session.locationNote?.let { "\n$it" } ?: ""),
            onDismiss = { state.showUnsavedDialog = false },
            confirmText = tr("保存"),
            onConfirm = { state.showUnsavedDialog = false; state.exitAfterSave = true; state.save() },
            dismissText = null,
        ) {
            PaperButton(tr("不保存"), { state.showUnsavedDialog = false; state.discardAndExit() }, style = ButtonStyle.Destructive, fill = true)
            Spacer(Modifier.padding(4.dp))
            PaperButton(tr("继续编辑"), { state.showUnsavedDialog = false }, style = ButtonStyle.Secondary, fill = true)
        }
    }

    state.saveAsReason?.let { reason ->
        SaveAsSheet(state, reason, onDismiss = { state.saveAsReason = null; state.exitAfterSave = false })
    }

    if (state.saving && state.exitAfterSave) ProgressDialog(tr("正在保存…"))
    state.progress?.let { (t, p) -> ProgressDialog(t, p) }
}

/** Save As: Paper folder, original folder (if writable), or any location via the system picker. */
@Composable
fun SaveAsSheet(state: EditorSaveState, reason: String, onDismiss: () -> Unit) {
    val c = Paper.colors
    val s = state.session
    val formats = listOfNotNull(state.nativeFormat, state.convertFormat).distinct()
    var fmt by remember { mutableStateOf(formats.first()) }
    var name by remember { mutableStateOf(s.baseName) }
    var pickFolder by remember { mutableStateOf(false) }
    val nameError = validateFileName(name)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(fmt.mime)) { uri ->
        if (uri != null) { onDismiss(); state.saveToUri(uri, fmt) }
    }
    PaperSheet(onDismiss = onDismiss, title = tr("另存为")) {
        Text(reason, style = PaperType.subhead, color = c.text2, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp))
        Column(Modifier.padding(horizontal = 20.dp)) {
            LabeledField(tr("文件名"), name, { name = it }, error = nameError)
            if (formats.size > 1) {
                Spacer(Modifier.padding(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    formats.forEach { f ->
                        val sel = f == fmt
                        Text(".${f.extensions.first()}", style = PaperType.subhead, color = if (sel) c.accentLink else c.text2,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) c.accentSoft else c.surface2).clickable { fmt = f }.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
            }
        }
        Spacer(Modifier.padding(6.dp))
        val clean = sanitizeFileName(name)
        if (!s.isExternal && s.file.parentFile?.canWrite() == true) {
            SheetAction(tr("保存到原文件夹"), PaperIcons.Folder, detail = s.file.parentFile?.name, enabled = nameError == null) {
                onDismiss(); state.saveCopy(s.file.parentFile!!, clean, fmt)
            }
        }
        val paperDir = PaperServices.get().files.defaultSaveDir()
        SheetAction(tr("保存到 Paper 文件夹"), PaperIcons.FolderFilled, detail = paperDir.name, enabled = nameError == null) {
            onDismiss(); state.saveCopy(paperDir, clean, fmt)
        }
        if (PaperServices.get().files.hasFullAccess()) {
            SheetAction(tr("选择文件夹…"), PaperIcons.Move, enabled = nameError == null) { pickFolder = true }
        }
        SheetAction(tr("使用系统文件选择器…"), PaperIcons.External, enabled = nameError == null) { launcher.launch("$clean.${fmt.extensions.first()}") }
    }
    if (pickFolder) FolderPickerSheet(
        title = tr("保存到"), start = paperDir(),
        onDismiss = { pickFolder = false },
        onPick = { dir -> pickFolder = false; onDismiss(); state.saveCopy(dir, sanitizeFileName(name), fmt) },
    )
}

private fun paperDir() = PaperServices.get().files.defaultSaveDir()

/** Folder chooser (move/copy destinations, Save As, archive extraction). */
@Composable
fun FolderPickerSheet(
    title: String,
    start: File,
    onDismiss: () -> Unit,
    confirmText: String = tr("选择此文件夹"),
    onPick: (File) -> Unit,
) {
    val c = Paper.colors
    val repo = PaperServices.get().files
    val root = repo.browseRoot
    var dir by remember { mutableStateOf(if (start.absolutePath.startsWith(root.absolutePath)) start else root) }
    var newFolder by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    val folders = remember(dir, refresh) {
        (dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") } ?: emptyList()).sortedBy { it.name.lowercase() }
    }
    val scope = rememberCoroutineScope()
    PaperSheet(onDismiss = onDismiss, title = title) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(PaperIcons.ChevronLeft, tr("上一级"), { dir.parentFile?.takeIf { dir.absolutePath != root.absolutePath }?.let { dir = it } }, enabled = dir.absolutePath != root.absolutePath)
            Text(repo.displayPath(dir).joinToString(" › ") { it.first }, style = PaperType.subhead, color = c.text2, maxLines = 1, modifier = Modifier.weight(1f))
            IconAction(PaperIcons.FolderPlus, tr("新建文件夹"), { newFolder = true })
        }
        Hairline()
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
            if (folders.isEmpty()) item { Text(tr("没有子文件夹"), style = PaperType.subhead, color = c.text3, modifier = Modifier.padding(20.dp)) }
            items(folders, key = { it.absolutePath }) { f ->
                Row(Modifier.fillMaxWidth().clickable { dir = f }.heightIn(min = 52.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(PaperIcons.FolderFilled, null, tint = Color4A8, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(f.name, style = PaperType.body, color = c.text, modifier = Modifier.weight(1f), maxLines = 1)
                    Icon(PaperIcons.ChevronRight, null, tint = c.faint, modifier = Modifier.size(18.dp))
                }
            }
        }
        Hairline()
        Box(Modifier.padding(16.dp)) { PaperButton(confirmText, { onPick(dir) }, fill = true, enabled = dir.canWrite()) }
    }
    if (newFolder) com.paper.core.design.component.TextInputDialog(
        title = tr("新建文件夹"), placeholder = tr("文件夹名称"), validate = { validateFileName(it) },
        onDismiss = { newFolder = false },
        onConfirm = { n -> newFolder = false; scope.launch { runCatching { repo.createFolder(dir, n) }.onSuccess { dir = it; refresh++ } } },
    )
}

private val Color4A8 = androidx.compose.ui.graphics.Color(0xFF4A8FE0)

/** Standard editor top bar: back, title + save status, trailing actions. */
@Composable
fun EditorTopBar(
    title: String,
    state: HazeState,
    save: EditorSaveState?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    val c = Paper.colors
    GlassTopBar(
        title = title, state = state, modifier = modifier,
        subtitle = subtitle ?: save?.statusText,
        navigationIcon = { IconAction(PaperIcons.ChevronLeft, tr("返回"), onBack) },
        actions = {
            actions()
            if (save != null) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    if (save.saving) com.paper.core.design.component.Spinner(size = 20.dp, label = tr("正在保存"))
                    else IconAction(PaperIcons.Save, tr("保存"), { save.save() }, tint = if (save.dirty) c.accent else c.text3)
                }
            }
        },
    )
}

/** Thin informational banner (external source, read-only, conversion notes). */
@Composable
fun NoticeBanner(text: String, modifier: Modifier = Modifier, actionText: String? = null, onAction: (() -> Unit)? = null, onClose: (() -> Unit)? = null) {
    val c = Paper.colors
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(Radius.thumb))
            .background(c.accentSoft).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PaperIcons.Info, null, tint = c.accentLink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = PaperType.meta, color = c.textBody, modifier = Modifier.weight(1f))
        if (actionText != null && onAction != null) Text(actionText, style = PaperType.meta.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onAction).padding(horizontal = 10.dp, vertical = 8.dp))
        if (onClose != null) IconAction(PaperIcons.Close, tr("关闭"), onClose, size = 16.dp)
    }
}

/** Asks whether to restore a crash-recovery draft found at open time. */
@Composable
fun DraftRestoreDialog(draft: File, onRestore: () -> Unit, onDiscard: () -> Unit) {
    PaperDialog(
        title = tr("恢复未保存的编辑？"),
        message = tr("上次编辑在 %s 意外中断，Paper 保留了一份恢复草稿。", Fmt.fullDate(draft.lastModified())),
        onDismiss = onDiscard, confirmText = tr("恢复"), onConfirm = onRestore, dismissText = tr("丢弃"),
    )
}

@Composable
fun FadeVisible(visible: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) { content() }
