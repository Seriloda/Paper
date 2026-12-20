package com.paper.feature.home

import com.paper.core.common.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.paper.core.common.DocFormat
import com.paper.core.common.FileKind
import com.paper.core.common.Fmt
import com.paper.core.database.ExternalSessionEntity
import com.paper.core.database.RecentFileEntity
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.EmptyState
import com.paper.core.design.component.FileTypeIcon
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LargeTitleScaffold
import com.paper.core.design.component.Panel
import com.paper.core.design.component.PanelRow
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.SectionHeader
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.component.icon
import com.paper.core.design.component.pressable
import com.paper.core.design.component.tint
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalStorageAccess
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.Routes
import com.paper.core.storage.Category
import com.paper.core.storage.PaperServices
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun HomeScreen() {
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val access = LocalStorageAccess.current
    val c = Paper.colors
    val s = PaperServices.get()
    val repo = s.files
    val recents by repo.observeRecents().collectAsState(initial = null)
    val favorites by repo.observeFavorites().collectAsState(initial = emptyList())
    var unsaved by remember { mutableStateOf<List<ExternalSessionEntity>>(emptyList()) }
    var menuFor by remember { mutableStateOf<RecentFileEntity?>(null) }
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf(repo.stats()) }

    LifecycleResumeEffect(Unit) {
        scope.launch { unsaved = s.external.unsavedSessions(); stats = repo.stats() }
        onPauseOrDispose { }
    }

    fun openRecent(r: RecentFileEntity) {
        scope.launch {
            val path = r.path
            if (path == null || !File(path).exists()) {
                toaster(ToastMessage(tr("文件已不存在或来自其他应用的临时授权已失效"), isError = true)); repo.removeRecent(r.key); return@launch
            }
            val session = if (r.uri != null) s.external.findByWorkingPath(path)?.id else null
            nav.open(File(path), session)
        }
    }

    LargeTitleScaffold(
        title = tr("首页"),
        subtitle = tr("完全离线 · 文件只保存在本机"),
        actions = { IconAction(PaperIcons.Search, tr("搜索"), { nav.navigate(Routes.SEARCH) }) },
    ) {
        if (unsaved.isNotEmpty()) item(key = "recover") {
            Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(PaperIcons.Alert, null, tint = Color(0xFFFF9F0A), modifier = Modifier.size(20.dp))
                        Text(tr("有未保存的编辑"), style = PaperType.headline, color = c.text, modifier = Modifier.padding(start = 8.dp))
                    }
                    Text(tr("以下来自其他应用的文件在 Paper 中有未另存的修改，已安全保留。"), style = PaperType.subhead, color = c.text2, modifier = Modifier.padding(top = 4.dp))
                }
                unsaved.forEach { u ->
                    PanelRow(
                        u.displayName, subtitle = tr("修改于 %s", Fmt.date(u.modifiedAt)),
                        leading = { FileTypeIcon(DocFormat.fromName(u.displayName).kind, size = 36.dp) },
                        trailing = {
                            Text(tr("丢弃"), style = PaperType.subhead, color = c.danger, modifier = Modifier.clip(RoundedCornerShape(50)).pressable({ scope.launch { s.external.discard(u.id); unsaved = s.external.unsavedSessions() } }).padding(10.dp))
                        },
                        showChevron = true,
                        onClick = { nav.open(File(u.workingPath), u.id) },
                    )
                }
            }
        }
        item(key = "quick") {
            SectionHeader(tr("新建"))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickCreate(tr("文档"), FileKind.WORD, Modifier.weight(1f)) { nav.navigate(Routes.CREATE + "?type=docx") }
                QuickCreate(tr("表格"), FileKind.SPREADSHEET, Modifier.weight(1f)) { nav.navigate(Routes.CREATE + "?type=xlsx") }
                QuickCreate(tr("演示"), FileKind.PRESENTATION, Modifier.weight(1f)) { nav.navigate(Routes.CREATE + "?type=pptx") }
                QuickCreate("PDF", FileKind.PDF, Modifier.weight(1f)) { nav.navigate(Routes.CREATE + "?type=pdf") }
            }
        }
        if (favorites.isNotEmpty()) item(key = "favs") {
            SectionHeader(tr("收藏"), action = tr("全部"), onAction = { nav.navigate(Routes.browse(null, Category.FAVORITES.name)) })
            LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(favorites.take(12), key = { it.path }) { f ->
                    val kind = if (f.isDirectory) FileKind.FOLDER else DocFormat.fromName(f.name).kind
                    Column(
                        Modifier.width(96.dp).clip(RoundedCornerShape(Radius.card)).background(c.surface)
                            .pressable({ val file = File(f.path); if (f.isDirectory) nav.navigate(Routes.browse(f.path)) else nav.open(file) }).padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        FileTypeIcon(kind, size = 44.dp)
                        Text(f.name, style = PaperType.caption, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
        item(key = "recentHeader") {
            SectionHeader(tr("最近使用"), action = if (!recents.isNullOrEmpty()) tr("全部") else null, onAction = { nav.navigate(Routes.browse(null, Category.RECENT.name)) })
        }
        val list = recents
        if (list != null && list.isEmpty()) item(key = "noRecent") {
            EmptyState(PaperIcons.Clock, tr("还没有最近使用的文件"), tr("打开或新建的文档会显示在这里。"), actionText = tr("浏览文件"), onAction = { nav.navigate(Routes.FILES) })
        }
        if (!list.isNullOrEmpty()) item(key = "recentList") {
            Panel(Modifier.padding(horizontal = 16.dp)) {
                val shown = list.take(8)
                shown.forEachIndexed { i, r ->
                    val fmt = runCatching { DocFormat.valueOf(r.format) }.getOrDefault(DocFormat.fromName(r.name))
                    PanelRow(
                        r.name,
                        subtitle = "${Fmt.date(r.lastOpened)}" + (if (r.uri != null) tr(" · 来自其他应用") else r.parent?.let { " · ${File(it).name}" } ?: ""),
                        leading = { FileTypeIcon(fmt.kind, size = 36.dp) },
                        onLongClick = { menuFor = r },
                        onClick = { openRecent(r) },
                    )
                    if (i < shown.lastIndex) Hairline(startIndent = 65.dp)
                }
            }
        }
        item(key = "storage") {
            SectionHeader(tr("存储空间"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    val used = if (stats.total > 0) stats.used.toFloat() / stats.total else 0f
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(Fmt.size(stats.used), style = PaperType.title, color = c.text)
                        Text(" / ${Fmt.size(stats.total)}", style = PaperType.subhead, color = c.text3, modifier = Modifier.padding(bottom = 3.dp))
                    }
                    Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(c.track)) {
                        Box(Modifier.fillMaxWidth(used.coerceIn(0.02f, 1f)).height(8.dp).clip(CircleShape).background(if (used > 0.9f) c.danger else c.accent))
                    }
                    Text(if (access.granted) tr("可用 %s", Fmt.size(stats.free)) else tr("未授予文件访问权限：仅显示 Paper 空间所在分区"),
                        style = PaperType.meta, color = c.text3, modifier = Modifier.padding(top = 8.dp))
                    if (!access.granted) { Spacer(Modifier.height(10.dp)); PaperButton(tr("授予文件访问权限"), { access.request() }, style = ButtonStyle.Secondary) }
                }
            }
        }
    }
    menuFor?.let { r ->
        PaperSheet(onDismiss = { menuFor = null }, title = r.name) {
            SheetAction(tr("打开"), PaperIcons.External) { menuFor = null; openRecent(r) }
            r.parent?.let { p -> SheetAction(tr("在文件夹中显示"), PaperIcons.Folder) { menuFor = null; nav.navigate(Routes.browse(p)) } }
            SheetAction(tr("从最近使用中移除"), PaperIcons.Close) { menuFor = null; scope.launch { repo.removeRecent(r.key) } }
        }
    }
    LaunchedEffect(Unit) { }
}

@Composable
private fun QuickCreate(label: String, kind: FileKind, modifier: Modifier, onClick: () -> Unit) {
    val c = Paper.colors
    val tint = kind.tint(c.isDark)
    Column(
        modifier.clip(RoundedCornerShape(Radius.card)).background(c.surface).pressable(onClick).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(Radius.thumb)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(kind.icon(), null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(PaperIcons.Plus, null, tint = c.text3, modifier = Modifier.size(12.dp))
            Text(label, style = PaperType.caption, color = c.text)
        }
    }
}
