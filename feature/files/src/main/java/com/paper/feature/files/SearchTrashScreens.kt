package com.paper.feature.files

import com.paper.core.common.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.paper.core.common.FileKind
import com.paper.core.common.Fmt
import com.paper.core.database.TrashEntity
import com.paper.core.design.component.EmptyState
import com.paper.core.design.component.FileTypeIcon
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LargeTitleScaffold
import com.paper.core.design.component.LoadingState
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.PanelRow
import com.paper.core.design.component.SearchField
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.Routes
import com.paper.core.storage.FileItem
import com.paper.core.storage.PaperServices
import com.paper.core.common.DocFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Search by file name (MediaStore index + private workspace), with kind filters. */
@Composable
fun SearchScreen() {
    val nav = LocalNavigator.current
    val c = Paper.colors
    val repo = PaperServices.get().files
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<FileKind?>(null) }
    var results by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val favorites by repo.observeFavoritePaths().collectAsState(initial = emptyList())

    LaunchedEffect(query) {
        if (query.isBlank()) { results = emptyList(); return@LaunchedEffect }
        delay(250) // debounce
        searching = true
        results = runCatching { repo.search(query) }.getOrDefault(emptyList())
        searching = false
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val shown = results.filter { filter == null || it.kind == filter }

    Column(Modifier.fillMaxSize().background(c.bg).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchField(query, { query = it }, Modifier.weight(1f), placeholder = tr("搜索文件名"), autoFocusRequester = focus)
            Text(tr("取消"), style = PaperType.body, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { nav.back() }.padding(12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 6.dp)) {
            val chips = listOf(null to tr("全部"), FileKind.WORD to tr("文档"), FileKind.SPREADSHEET to tr("表格"), FileKind.PRESENTATION to tr("演示"), FileKind.PDF to "PDF", FileKind.ARCHIVE to tr("压缩包"), FileKind.IMAGE to tr("图片"))
            androidx.compose.foundation.lazy.LazyRow {
                items(chips) { (k, l) ->
                    val sel = filter == k
                    Text(l, style = PaperType.subhead.copy(fontWeight = if (sel) FontWeight.SemiBold else null), color = if (sel) c.accentLink else c.text2,
                        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(if (sel) c.accentSoft else c.surface).clickable { filter = k }.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }
        Hairline()
        when {
            query.isBlank() -> EmptyState(PaperIcons.Search, tr("搜索本机文件"), tr("按文件名搜索内部存储与 Paper 空间（完全离线）。"))
            searching && results.isEmpty() -> LoadingState(tr("正在搜索…"))
            shown.isEmpty() -> EmptyState(PaperIcons.Search, tr("无结果"), tr("没有找到名称包含“%s”的文件。", query))
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
                items(shown, key = { it.path }) { item ->
                    FileRow(item, false, false, item.path in favorites, true,
                        onClick = { if (item.isDirectory) nav.navigate(Routes.browse(item.path)) else nav.open(item.file) },
                        onLongClick = {}, onMore = { nav.navigate(Routes.browse(item.file.parent)) },
                        subtitleOverride = "${item.file.parent?.substringAfterLast('/') ?: ""} · ${item.meta()}")
                    Hairline(startIndent = 69.dp)
                }
            }
        }
    }
}

/** Recycle bin: restore, delete permanently (confirmed), empty. Shows deletion time. */
@Composable
fun TrashScreen() {
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val c = Paper.colors
    val repo = PaperServices.get().files
    val items by repo.observeTrash().collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var menuFor by remember { mutableStateOf<TrashEntity?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<TrashEntity?>(null) }

    LargeTitleScaffold(
        title = tr("回收站"),
        subtitle = tr("项目会在删除 30 天后自动彻底删除"),
        navigationIcon = { IconAction(PaperIcons.ChevronLeft, tr("返回"), { nav.back() }) },
        actions = {
            if (!items.isNullOrEmpty()) Text(tr("清空"), style = PaperType.body, color = c.danger, modifier = Modifier.clip(RoundedCornerShape(50)).clickable { confirmEmpty = true }.padding(12.dp))
        },
    ) {
        val list = items
        when {
            list == null -> item { Box(Modifier.fillMaxWidth().padding(top = 80.dp)) { LoadingState(tr("正在读取…")) } }
            list.isEmpty() -> item { EmptyState(PaperIcons.Trash, tr("回收站为空"), tr("删除的文件会先移到这里，可随时恢复。")) }
            else -> items(list, key = { it.id }) { e ->
                val kind = if (e.isDirectory) FileKind.FOLDER else DocFormat.fromName(e.name).kind
                PanelRow(
                    e.name, subtitle = tr("删除于 %s · %s · 原位置 %s", Fmt.fullDate(e.deletedAt), Fmt.size(e.size), File(e.originalPath).parentFile?.name ?: ""),
                    leading = { FileTypeIcon(kind, size = 40.dp) },
                    trailing = { IconAction(PaperIcons.Restore, tr("恢复"), { scope.launch { runCatching { repo.restore(e.id) }.onSuccess { toaster(ToastMessage(tr("已恢复到 %s", it.parentFile?.name))) }.onFailure { toaster(ToastMessage(it.message ?: tr("恢复失败"), isError = true)) } } }) },
                    onClick = { menuFor = e },
                )
                Hairline(startIndent = 69.dp)
            }
        }
    }
    menuFor?.let { e ->
        PaperSheet(onDismiss = { menuFor = null }, title = e.name) {
            Text(tr("原位置：%s", e.originalPath), style = PaperType.meta, color = c.text3, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp))
            SheetAction(tr("恢复"), PaperIcons.Restore) {
                menuFor = null
                scope.launch { runCatching { repo.restore(e.id) }.onSuccess { toaster(ToastMessage(tr("已恢复"))) }.onFailure { toaster(ToastMessage(it.message ?: tr("恢复失败"), isError = true)) } }
            }
            SheetAction(tr("彻底删除"), PaperIcons.Trash, destructive = true) { menuFor = null; confirmDelete = e }
        }
    }
    confirmDelete?.let { e ->
        PaperDialog(
            title = tr("彻底删除“%s”？", e.name), message = tr("此操作无法撤销。"), destructive = true, confirmText = tr("彻底删除"),
            onDismiss = { confirmDelete = null },
            onConfirm = { confirmDelete = null; scope.launch { repo.deleteForever(e.id); toaster(ToastMessage(tr("已彻底删除"))) } },
        )
    }
    if (confirmEmpty) PaperDialog(
        title = tr("清空回收站？"), message = tr("将彻底删除 %s 个项目，此操作无法撤销。", items?.size ?: 0), destructive = true, confirmText = tr("清空"),
        onDismiss = { confirmEmpty = false },
        onConfirm = { confirmEmpty = false; scope.launch { repo.emptyTrash(); toaster(ToastMessage(tr("回收站已清空"))) } },
    )
}


