package com.paper.office

import com.paper.core.common.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.paper.core.common.DocFormat
import com.paper.core.design.component.EmptyState
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.PaperButton
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.navigation.LocalStorageAccess
import com.paper.core.storage.FileItem
import com.paper.core.storage.PaperServices
import com.paper.core.storage.SortBy
import com.paper.feature.files.Breadcrumbs
import com.paper.feature.files.FileRow
import java.io.File

/** Paper as a document picker for other apps (ACTION_GET_CONTENT): browse and return one file. */
@Composable
fun PickerScreen(mime: String, onPick: (File) -> Unit, onCancel: () -> Unit) {
    val c = Paper.colors
    val repo = PaperServices.get().files
    val access = LocalStorageAccess.current
    val root = repo.browseRoot
    var dir by remember { mutableStateOf(root) }
    var items by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    fun accepts(f: FileItem): Boolean {
        if (f.isDirectory || mime == "*/*") return true
        val m = f.format.mime
        val (t, sub) = mime.split('/').let { it.first() to it.getOrElse(1) { "*" } }
        return if (sub == "*") m.startsWith("$t/") || (t == "application" && f.format != DocFormat.UNKNOWN) else m == mime
    }

    LaunchedEffect(dir, access.granted) {
        runCatching { repo.list(dir, false, SortBy.NAME, true) }.onSuccess { items = it.filter(::accepts); error = null }.onFailure { error = it.message }
    }
    BackHandler { if (dir.absolutePath != root.absolutePath) dir = dir.parentFile ?: root else onCancel() }

    Column(Modifier.fillMaxSize().background(c.bg).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("取消"), style = PaperType.body, color = c.accentLink, modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onCancel).padding(12.dp))
            Text(tr("选择文件"), style = PaperType.navTitle, color = c.text, modifier = Modifier.weight(1f).padding(start = 8.dp))
            if (dir.absolutePath != root.absolutePath) IconAction(PaperIcons.ArrowUp, tr("上一级"), { dir = dir.parentFile ?: root })
        }
        Breadcrumbs(repo.displayPath(dir)) { dir = it }
        Hairline()
        if (!access.granted) Box(Modifier.padding(16.dp)) { PaperButton(tr("授予文件访问权限以浏览全部文件"), { access.request() }) }
        when {
            error != null -> EmptyState(PaperIcons.Alert, tr("无法读取"), error)
            items.isEmpty() -> EmptyState(PaperIcons.Folder, tr("没有可选择的文件"))
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
                items(items, key = { it.path }) { item ->
                    FileRow(item, false, false, false, true,
                        onClick = { if (item.isDirectory) dir = item.file else onPick(item.file) }, onLongClick = {}, onMore = { if (!item.isDirectory) onPick(item.file) else dir = item.file })
                    Hairline(startIndent = 69.dp)
                }
            }
        }
    }
}
