package com.paper.feature.files

import com.paper.core.common.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paper.core.common.validateFileName
import com.paper.core.design.component.EmptyState
import com.paper.core.design.component.ErrorState
import com.paper.core.design.component.GlassBottomBar
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LargeTitleScaffold
import com.paper.core.design.component.LoadingState
import com.paper.core.design.component.LocalHazeState
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.ProgressDialog
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.TextInputDialog
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.navigation.FolderPickerSheet
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.Routes
import com.paper.core.storage.Category
import com.paper.core.storage.FileItem
import com.paper.core.storage.PaperServices
import com.paper.core.storage.Sharing
import com.paper.core.storage.ViewMode
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun BrowseScreen(path: String?, categoryName: String?) {
    val category = categoryName?.takeIf { it.isNotEmpty() }?.let { runCatching { Category.valueOf(it) }.getOrNull() }
    val vm: BrowseViewModel = viewModel(key = "browse:$path:$categoryName") { BrowseViewModel(path, category) }
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val c = Paper.colors
    val repo = PaperServices.get().files

    val items by vm.items.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val selection by vm.selection.collectAsState()
    val settings by vm.settings.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val progress by vm.progress.collectAsState()
    val toast by vm.toast.collectAsState()
    val clipboard by FileClipboard.files.collectAsState()
    val clipCut by FileClipboard.isCut.collectAsState()

    LifecycleResumeEffect(vm) { vm.refresh(); onPauseOrDispose { } }
    LaunchedEffect(toast) { toast?.let { toaster(it); vm.toast.value = null } }

    val selecting = selection.isNotEmpty()
    var menuFor by remember { mutableStateOf<FileItem?>(null) }
    var detailsFor by remember { mutableStateOf<Pair<FileItem, Long?>?>(null) }
    var renameFor by remember { mutableStateOf<FileItem?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var viewOptions by remember { mutableStateOf(false) }
    var pickFor by remember { mutableStateOf<Pair<List<File>, Boolean>?>(null) } // files, isMove
    var confirmDelete by remember { mutableStateOf<List<File>?>(null) }
    val scope = rememberCoroutineScope()

    val dir = vm.dir
    val title = category?.label ?: dir?.let { d -> if (d.absolutePath == repo.browseRoot.absolutePath) repo.displayPath(d).firstOrNull()?.first ?: d.name else d.name } ?: ""

    fun openItem(item: FileItem) {
        if (selecting) { vm.toggle(item); return }
        if (item.isDirectory) nav.navigate(Routes.browse(item.path)) else nav.open(item.file)
    }

    fun requestDelete(files: List<File>) { if (settings.confirmDelete) confirmDelete = files else vm.trash(files) }

    val haze = remember { HazeState() }
    androidx.compose.runtime.CompositionLocalProvider(LocalHazeState provides haze) {
        LargeTitleScaffold(
            title = if (selecting) tr("已选择 %s 项", selection.size) else title,
            navigationIcon = {
                if (selecting) Text(tr("全选"), style = PaperType.body, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { vm.selectAll() }.padding(horizontal = 12.dp, vertical = 12.dp))
                else IconAction(PaperIcons.ChevronLeft, tr("返回"), { nav.back() })
            },
            actions = {
                if (selecting) {
                    Text(tr("完成"), style = PaperType.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.accentLink,
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { vm.clearSelection() }.padding(horizontal = 12.dp, vertical = 12.dp))
                } else {
                    IconAction(PaperIcons.Search, tr("搜索"), { nav.navigate(Routes.SEARCH) })
                    if (dir != null && dir.canWrite()) IconAction(PaperIcons.FolderPlus, tr("新建文件夹"), { newFolder = true })
                    IconAction(if (settings.viewMode == ViewMode.GRID) PaperIcons.Grid else PaperIcons.List, tr("显示选项"), { viewOptions = true })
                }
            },
            subtitle = if (!selecting && dir != null) null else null,
            overlay = {
                // Selection action bar (glass, bottom)
                AnimatedVisibility(selecting, modifier = Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                    GlassBottomBar(haze, floating = true) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceAround) {
                            val files = vm.selectedFiles()
                            IconAction(PaperIcons.Share, tr("分享"), { Sharing.share(context, files.filter { it.isFile }) }, enabled = files.any { it.isFile })
                            IconAction(PaperIcons.Copy, tr("拷贝到"), { pickFor = files to false })
                            IconAction(PaperIcons.Move, tr("移动到"), { pickFor = files to true })
                            IconAction(PaperIcons.Archive, tr("压缩"), { vm.compress(files) })
                            IconAction(PaperIcons.Star, tr("收藏"), { vm.setFavorite(files, !files.all { it.absolutePath in favorites }) })
                            IconAction(PaperIcons.Trash, tr("删除"), { requestDelete(files) }, tint = c.danger)
                        }
                    }
                }
            },
        ) {
            if (dir != null && !selecting) item(key = "__crumbs") { Breadcrumbs(repo.displayPath(dir)) { nav.navigate(Routes.browse(it.absolutePath)) } }
            if (dir != null && clipboard.isNotEmpty() && !selecting) item(key = "__paste") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(Radius.thumb)).background(c.accentSoft)
                        .padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(PaperIcons.Copy, null, tint = c.accentLink, modifier = Modifier.size(18.dp))
                    Text(tr("%s了 %s 项", if (clipCut) tr("剪切") else tr("拷贝"), clipboard.size), style = PaperType.subhead, color = c.textBody, modifier = Modifier.weight(1f).padding(start = 10.dp))
                    Text(tr("取消"), style = PaperType.subhead, color = c.text3, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { FileClipboard.clear() }.padding(12.dp))
                    Text(tr("粘贴到此处"), style = PaperType.subhead, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { vm.paste() }.padding(12.dp))
                }
            }
            when {
                loading -> item { Box(Modifier.fillMaxWidth().heightIn(min = 300.dp)) { LoadingState(tr("正在读取…")) } }
                error != null -> item { ErrorState(tr("无法打开"), error, onRetry = { vm.refresh() }) }
                items.isEmpty() -> item {
                    EmptyState(
                        if (category != null) PaperIcons.File else PaperIcons.Folder,
                        if (category == Category.FAVORITES) tr("还没有收藏") else if (category != null) tr("没有%s", category.label) else tr("文件夹为空"),
                        if (category == Category.FAVORITES) tr("在文件的“更多”菜单中选择“收藏”。") else null,
                    )
                }
                settings.viewMode == ViewMode.GRID -> {
                    val rows = items.chunked(3)
                    items(rows, key = { r -> r.first().path }) { row ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { item ->
                                Box(Modifier.weight(1f)) {
                                    FileCell(item, selecting, item.path in selection, item.path in favorites, settings.thumbnails,
                                        onClick = { openItem(item) }, onLongClick = { if (selecting) menuFor = item else vm.toggle(item) })
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                else -> {
                    item(key = "__top") { Spacer(Modifier.padding(top = 4.dp)) }
                    items(items, key = { it.path }) { item ->
                        Column(Modifier.animateItem()) {
                            FileRow(
                                item, selecting, item.path in selection, item.path in favorites, settings.thumbnails,
                                onClick = { openItem(item) }, onLongClick = { vm.toggle(item) }, onMore = { menuFor = item },
                                subtitleOverride = if (category != null && dir == null) "${item.parentName} · ${item.meta()}" else null,
                            )
                            Hairline(startIndent = 69.dp)
                        }
                    }
                }
            }
        }
    }

    menuFor?.let { item ->
        FileContextSheet(
            item = item, favorite = item.path in favorites, isArchive = vm.isArchive(item),
            onDismiss = { menuFor = null },
            onOpen = { openItem(item) },
            onOpenWith = { Sharing.openWith(context, item.file) },
            onShare = { Sharing.share(context, listOf(item.file)) },
            onRename = { renameFor = item },
            onDuplicate = { vm.duplicate(item) },
            onCopyTo = { pickFor = listOf(item.file) to false },
            onMoveTo = { pickFor = listOf(item.file) to true },
            onClipboard = { cut -> FileClipboard.set(listOf(item.file), cut); toaster(com.paper.core.design.component.ToastMessage(if (cut) tr("已剪切，前往目标文件夹粘贴") else tr("已拷贝，前往目标文件夹粘贴"))) },
            onCompress = { vm.compress(listOf(item.file)) },
            onFavorite = { vm.setFavorite(listOf(item.file), item.path !in favorites) },
            onDetails = { detailsFor = item to null; scope.launch { val s = vm.sizeOf(item); if (detailsFor?.first == item) detailsFor = item to s } },
            onSelect = { vm.toggle(item) },
            onDelete = { requestDelete(listOf(item.file)) },
        )
    }
    detailsFor?.let { (item, size) -> DetailsSheet(item, size) { detailsFor = null } }
    renameFor?.let { item ->
        TextInputDialog(
            title = tr("重命名"), initial = item.name, selectBaseName = true,
            validate = { n -> validateFileName(n) ?: if (n != item.name && File(item.file.parentFile, n).exists()) tr("已存在同名项目") else null },
            onDismiss = { renameFor = null }, onConfirm = { n -> renameFor = null; if (n != item.name) vm.rename(item, n) },
        )
    }
    if (newFolder) TextInputDialog(
        title = tr("新建文件夹"), initial = "", placeholder = tr("未命名文件夹"),
        validate = { n -> validateFileName(n) ?: if (dir != null && File(dir, n).exists()) tr("已存在同名项目") else null },
        onDismiss = { newFolder = false }, onConfirm = { n -> newFolder = false; vm.createFolder(n) },
    )
    if (viewOptions) ViewOptionsSheet(
        settings.viewMode, settings.sortBy, settings.sortAscending, settings.foldersFirst,
        onViewMode = { vm.setViewMode(it) }, onSort = { b, a -> vm.setSort(b, a) }, onFoldersFirst = { vm.setFoldersFirst(it) }, onDismiss = { viewOptions = false },
    )
    pickFor?.let { (files, isMove) ->
        FolderPickerSheet(
            title = if (isMove) tr("移动到") else tr("拷贝到"), start = dir ?: repo.browseRoot, confirmText = if (isMove) tr("移动到此处") else tr("拷贝到此处"),
            onDismiss = { pickFor = null },
            onPick = { d -> pickFor = null; if (isMove) vm.moveTo(files, d) else vm.copyTo(files, d) },
        )
    }
    confirmDelete?.let { files ->
        PaperDialog(
            title = if (files.size == 1) tr("将“%s”移到回收站？", files.first().name) else tr("将 %s 个项目移到回收站？", files.size),
            message = tr("可在“回收站”中恢复，30 天后自动彻底删除。"),
            onDismiss = { confirmDelete = null }, confirmText = tr("移到回收站"), destructive = true,
            onConfirm = { confirmDelete = null; vm.trash(files) },
        )
    }
    progress?.let { ProgressDialog(it.title, it.fraction, it.detail, it.cancel) }
}

@Composable
fun Breadcrumbs(parts: List<Pair<String, File>>, onClick: (File) -> Unit) {
    val c = Paper.colors
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        parts.forEachIndexed { i, (name, f) ->
            val last = i == parts.lastIndex
            Text(name, style = PaperType.subhead, color = if (last) c.text else c.accentLink, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = !last) { onClick(f) }.padding(horizontal = 6.dp, vertical = 8.dp))
            if (!last) Icon(PaperIcons.ChevronRight, null, tint = c.faint, modifier = Modifier.size(14.dp))
        }
    }
}

/** Context menu (bottom sheet) for one item. */
@Composable
fun FileContextSheet(
    item: FileItem, favorite: Boolean, isArchive: Boolean,
    onDismiss: () -> Unit, onOpen: () -> Unit, onOpenWith: () -> Unit, onShare: () -> Unit, onRename: () -> Unit,
    onDuplicate: () -> Unit, onCopyTo: () -> Unit, onMoveTo: () -> Unit, onClipboard: (Boolean) -> Unit, onCompress: () -> Unit,
    onFavorite: () -> Unit, onDetails: () -> Unit, onSelect: () -> Unit, onDelete: () -> Unit,
) {
    val c = Paper.colors
    fun act(f: () -> Unit): () -> Unit = { onDismiss(); f() }
    PaperSheet(onDismiss = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            com.paper.core.design.component.FileTypeIcon(item.kind, size = 44.dp, thumbnail = rememberThumbnail(item.file, item.kind, 44.dp, true))
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(item.name, style = PaperType.headline, color = c.text, maxLines = 2)
                Text(item.meta(), style = PaperType.meta, color = c.text3)
            }
        }
        Hairline(Modifier.padding(top = 8.dp))
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            SheetAction(if (isArchive) tr("浏览压缩包") else tr("打开"), PaperIcons.External, onClick = act(onOpen))
            if (!item.isDirectory) SheetAction(tr("用其他应用打开"), PaperIcons.Layers, onClick = act(onOpenWith))
            if (!item.isDirectory) SheetAction(tr("分享"), PaperIcons.Share, onClick = act(onShare))
            SheetAction(tr("重命名"), PaperIcons.Pencil, onClick = act(onRename))
            SheetAction(tr("创建副本"), PaperIcons.Copy, onClick = act(onDuplicate))
            SheetAction(tr("拷贝到…"), PaperIcons.Copy, onClick = act(onCopyTo))
            SheetAction(tr("移动到…"), PaperIcons.Move, onClick = act(onMoveTo))
            SheetAction(tr("剪切"), PaperIcons.Move, onClick = act { onClipboard(true) })
            SheetAction(tr("拷贝（稍后粘贴）"), PaperIcons.Copy, onClick = act { onClipboard(false) })
            SheetAction(tr("压缩为 ZIP"), PaperIcons.Archive, onClick = act(onCompress))
            SheetAction(if (favorite) tr("取消收藏") else tr("收藏"), if (favorite) PaperIcons.StarFilled else PaperIcons.Star, onClick = act(onFavorite))
            SheetAction(tr("显示简介"), PaperIcons.Info, onClick = act(onDetails))
            SheetAction(tr("选择"), PaperIcons.CheckCircle, onClick = act(onSelect))
            Hairline(startIndent = 20.dp)
            SheetAction(tr("移到回收站"), PaperIcons.Trash, destructive = true, onClick = act(onDelete))
        }
    }
}

