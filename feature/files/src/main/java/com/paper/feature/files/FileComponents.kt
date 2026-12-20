package com.paper.feature.files

import com.paper.core.common.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.paper.core.common.FileKind
import com.paper.core.common.Fmt
import com.paper.core.common.displayName
import com.paper.core.design.component.FileTypeIcon
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.SegmentedControl
import com.paper.core.design.component.SheetAction
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Motion
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.storage.FileItem
import com.paper.core.storage.SortBy
import com.paper.core.storage.Thumbnails
import com.paper.core.storage.ViewMode
import java.io.File

/** Loads a thumbnail (images, video frames, PDF first page, OOXML preview) off the main thread. */
@Composable
fun rememberThumbnail(file: File, kind: FileKind, size: Dp, enabled: Boolean): ImageBitmap? {
    if (!enabled || kind !in setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.PDF, FileKind.WORD, FileKind.SPREADSHEET, FileKind.PRESENTATION)) return null
    val px = with(LocalDensity.current) { size.roundToPx() }
    var bmp by remember(file.absolutePath, file.lastModified()) { mutableStateOf(Thumbnails.cached(file, px)?.asImageBitmap()) }
    LaunchedEffect(file.absolutePath, file.lastModified()) {
        if (bmp == null) bmp = runCatching { Thumbnails.load(file, px)?.asImageBitmap() }.getOrNull()
    }
    return bmp
}

fun FileItem.meta(): String = if (isDirectory) {
    val n = if (childCount >= 0) tr("%s 项", childCount) else tr("文件夹")
    "${Fmt.date(modified)} · $n"
} else "${Fmt.date(modified)} · ${Fmt.size(size)}"

@Composable
private fun SelectionMark(selected: Boolean, modifier: Modifier = Modifier) {
    val c = Paper.colors
    Box(
        modifier.size(24.dp).clip(CircleShape)
            .background(if (selected) c.accent else Color.Transparent)
            .border(1.5.dp, if (selected) c.accent else c.faint, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(PaperIcons.Check, null, tint = Color.White, modifier = Modifier.size(15.dp))
    }
}

/** List row: icon/thumbnail · name · meta · favourite star · more button. */
@Composable
fun FileRow(
    item: FileItem,
    selecting: Boolean,
    selected: Boolean,
    favorite: Boolean,
    thumbnails: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
    subtitleOverride: String? = null,
) {
    val c = Paper.colors
    val thumb = rememberThumbnail(item.file, item.kind, 40.dp, thumbnails)
    val bg = if (selected) c.accentSoft else Color.Transparent
    Row(
        Modifier.fillMaxWidth().background(bg).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(selecting, enter = fadeIn() + scaleIn(initialScale = 0.6f), exit = fadeOut() + scaleOut(targetScale = 0.6f)) {
            SelectionMark(selected, Modifier.padding(end = 12.dp))
        }
        FileTypeIcon(item.kind, size = 40.dp, thumbnail = thumb)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, style = PaperType.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitleOverride ?: item.meta(), style = PaperType.meta, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        if (favorite) Icon(PaperIcons.StarFilled, tr("已收藏"), tint = Color(0xFFFFB340), modifier = Modifier.padding(horizontal = 4.dp).size(15.dp))
        if (!selecting) IconAction(PaperIcons.More, tr("更多操作"), onMore, tint = c.text3, size = 20.dp)
        else Spacer(Modifier.width(12.dp))
    }
}

/** Grid cell (Finder icon view). */
@Composable
fun FileCell(
    item: FileItem,
    selecting: Boolean,
    selected: Boolean,
    favorite: Boolean,
    thumbnails: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val c = Paper.colors
    val thumb = rememberThumbnail(item.file, item.kind, 84.dp, thumbnails)
    val scale by animateFloatAsState(if (selected) 0.94f else 1f, Motion.small(), label = "cellSel")
    Column(
        Modifier.clip(RoundedCornerShape(Radius.thumb)).background(if (selected) c.accentSoft else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.15f).graphicsLayer { scaleX = scale; scaleY = scale }, contentAlignment = Alignment.Center) {
            FileTypeIcon(item.kind, size = 76.dp, thumbnail = thumb)
            if (selecting) SelectionMark(selected, Modifier.align(Alignment.BottomEnd))
            if (favorite) Icon(PaperIcons.StarFilled, tr("已收藏"), tint = Color(0xFFFFB340), modifier = Modifier.align(Alignment.TopEnd).size(14.dp))
        }
        Text(item.name, style = PaperType.subhead, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        Text(if (item.isDirectory) (if (item.childCount >= 0) tr("%s 项", item.childCount) else "") else Fmt.size(item.size), style = PaperType.caption, color = c.text3, maxLines = 1)
    }
}

/** View options: list/grid + sort field + direction + folders first. */
@Composable
fun ViewOptionsSheet(
    viewMode: ViewMode, sortBy: SortBy, ascending: Boolean, foldersFirst: Boolean,
    onViewMode: (ViewMode) -> Unit, onSort: (SortBy, Boolean) -> Unit, onFoldersFirst: (Boolean) -> Unit, onDismiss: () -> Unit,
) {
    val c = Paper.colors
    PaperSheet(onDismiss = onDismiss, title = tr("显示选项")) {
        SegmentedControl(listOf(ViewMode.LIST to tr("列表"), ViewMode.GRID to tr("图标")), viewMode, onViewMode, Modifier.padding(horizontal = 20.dp).fillMaxWidth())
        Spacer(Modifier.padding(6.dp))
        Text(tr("排序方式"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 2.dp))
        val labels = listOf(SortBy.NAME to tr("名称"), SortBy.MODIFIED to tr("修改时间"), SortBy.SIZE to tr("大小"), SortBy.TYPE to tr("类型"))
        labels.forEach { (s, l) ->
            SheetAction(l, if (sortBy == s) PaperIcons.Check else null, detail = if (sortBy == s) (if (ascending) tr("升序") else tr("降序")) else null) {
                onSort(s, if (sortBy == s) !ascending else (s == SortBy.NAME || s == SortBy.TYPE))
            }
        }
        Hairline(startIndent = 20.dp)
        SheetAction(tr("文件夹置顶"), if (foldersFirst) PaperIcons.Check else null) { onFoldersFirst(!foldersFirst) }
    }
}

/** Details ("显示简介"): name, kind, size, location, modified, permissions. */
@Composable
fun DetailsSheet(item: FileItem, sizeOverride: Long?, onDismiss: () -> Unit) {
    val c = Paper.colors
    PaperSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val thumb = rememberThumbnail(item.file, item.kind, 96.dp, true)
            FileTypeIcon(item.kind, size = 88.dp, thumbnail = thumb)
            Text(item.name, style = PaperType.headline, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
            Text(if (item.isDirectory) tr("文件夹") else "${item.format.label} ${item.kind.displayName()}", style = PaperType.subhead, color = c.text3)
        }
        Spacer(Modifier.padding(8.dp))
        val rows = listOf(
            tr("大小") to (sizeOverride?.let { Fmt.size(it) + if (item.isDirectory) tr("（%s 项）", item.childCount.coerceAtLeast(0)) else "" } ?: tr("正在计算…")),
            tr("位置") to (item.file.parent ?: ""),
            tr("修改时间") to Fmt.fullDate(item.modified),
            tr("权限") to listOfNotNull(tr("可读").takeIf { item.file.canRead() }, tr("可写").takeIf { item.file.canWrite() }).joinToString(" · ").ifEmpty { tr("无") },
        )
        rows.forEachIndexed { i, (k, v) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 11.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(k, style = PaperType.body, color = c.text3)
                Spacer(Modifier.width(24.dp))
                Text(v, style = PaperType.body, color = c.text, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
            if (i < rows.lastIndex) Hairline(startIndent = 20.dp)
        }
    }
}
