package com.paper.feature.files

import com.paper.core.common.tr
import android.content.Context
import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.paper.core.common.FileKind
import com.paper.core.common.Fmt
import com.paper.core.design.component.GroupLabel
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LargeTitleScaffold
import com.paper.core.design.component.Panel
import com.paper.core.design.component.PanelRow
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.icon
import com.paper.core.design.component.pressable
import com.paper.core.design.component.tint
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalStorageAccess
import com.paper.core.navigation.Routes
import com.paper.core.storage.Category
import com.paper.core.storage.PaperServices
import java.io.File

/** Storage volumes (internal + SD/USB) derived from app-specific dirs. */
fun storageVolumes(context: Context): List<Pair<String, File>> {
    val out = ArrayList<Pair<String, File>>()
    out += tr("内部存储") to Environment.getExternalStorageDirectory()
    context.getExternalFilesDirs(null).drop(1).filterNotNull().forEach { f ->
        val root = f.absolutePath.substringBefore("/Android/")
        if (root.isNotEmpty()) out += tr("外部存储（%s）", File(root).name) to File(root)
    }
    return out
}

@Composable
fun FilesHomeScreen() {
    val nav = LocalNavigator.current
    val access = LocalStorageAccess.current
    val context = LocalContext.current
    val c = Paper.colors
    val repo = PaperServices.get().files
    val recentFolders by repo.observeRecentFolders().collectAsState(initial = emptyList())
    val trash by repo.observeTrash().collectAsState(initial = emptyList())
    val favs by repo.observeFavorites().collectAsState(initial = emptyList())

    LargeTitleScaffold(
        title = tr("文件"),
        actions = { IconAction(PaperIcons.Search, tr("搜索"), { nav.navigate(Routes.SEARCH) }) },
    ) {
        item(key = "search") {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(Radius.thumb))
                    .background(if (c.isDark) c.surface2 else Color(0x0F767680)).pressable({ nav.navigate(Routes.SEARCH) }, scaleTo = 0.99f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(PaperIcons.Search, null, tint = c.text3, modifier = Modifier.size(18.dp))
                Text(tr("搜索文件名"), style = PaperType.body, color = c.text4, modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (!access.granted) item(key = "access") {
            Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(tr("访问手机中的文件"), style = PaperType.headline, color = c.text)
                    Text(tr("授予“所有文件访问权限”后，Paper 才能浏览、整理内部存储中的文档。权限仅用于本地文件管理，Paper 不联网。未授权时仍可使用 Paper 空间与系统文件选择器。"),
                        style = PaperType.subhead, color = c.text2, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
                    PaperButton(tr("授予权限"), { access.request() })
                }
            }
        }
        item(key = "loc") {
            GroupLabel(tr("位置"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                val vols = if (access.granted) storageVolumes(context) else emptyList()
                vols.forEachIndexed { i, (name, f) ->
                    val st = remember(f) { repo.stats(f) }
                    PanelRow(name, icon = PaperIcons.Drive, iconTint = c.accent, subtitle = if (st.total > 0) tr("可用 %s，共 %s", Fmt.size(st.free), Fmt.size(st.total)) else null, showChevron = true) { nav.navigate(Routes.browse(f.absolutePath)) }
                    Hairline(startIndent = 51.dp)
                }
                if (access.granted) {
                    PanelRow(tr("下载"), icon = PaperIcons.Download, iconTint = c.accent, showChevron = true) { nav.navigate(Routes.browse(repo.downloadsDir.absolutePath)) }
                    Hairline(startIndent = 51.dp)
                    PanelRow(tr("文稿 · Paper"), icon = PaperIcons.FolderFilled, iconTint = c.accent, showChevron = true) { nav.navigate(Routes.browse(repo.defaultSaveDir().absolutePath)) }
                    Hairline(startIndent = 51.dp)
                }
                PanelRow(tr("Paper 空间"), subtitle = tr("应用私有目录，无需权限"), icon = PaperIcons.Paper, iconTint = c.accent, showChevron = true) { nav.navigate(Routes.browse(repo.appWorkspace.absolutePath)) }
            }
        }
        item(key = "cats") {
            GroupLabel(tr("分类"))
            val cats = listOf(
                Triple(Category.DOCUMENTS, FileKind.WORD, Category.DOCUMENTS.label), Triple(Category.SPREADSHEETS, FileKind.SPREADSHEET, Category.SPREADSHEETS.label),
                Triple(Category.PRESENTATIONS, FileKind.PRESENTATION, com.paper.core.common.zhEn("演示", "Presentations")), Triple(Category.PDF, FileKind.PDF, "PDF"),
                Triple(Category.ARCHIVES, FileKind.ARCHIVE, Category.ARCHIVES.label), Triple(Category.IMAGES, FileKind.IMAGE, Category.IMAGES.label),
                Triple(Category.AUDIO, FileKind.AUDIO, Category.AUDIO.label), Triple(Category.VIDEO, FileKind.VIDEO, Category.VIDEO.label),
            )
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                cats.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { (cat, kind, label) ->
                            CategoryTile(label, kind.icon(), kind.tint(c.isDark), Modifier.weight(1f)) { nav.navigate(Routes.browse(null, cat.name)) }
                        }
                    }
                }
            }
        }
        item(key = "lib") {
            GroupLabel(tr("资料库"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("最近使用"), icon = PaperIcons.Clock, iconTint = c.accent, showChevron = true) { nav.navigate(Routes.browse(null, Category.RECENT.name)) }
                Hairline(startIndent = 51.dp)
                PanelRow(tr("收藏"), icon = PaperIcons.Star, iconTint = Color(0xFFFFB340), subtitle = if (favs.isNotEmpty()) tr("%s 项", favs.size) else null, showChevron = true) { nav.navigate(Routes.browse(null, Category.FAVORITES.name)) }
                Hairline(startIndent = 51.dp)
                PanelRow(tr("回收站"), icon = PaperIcons.Trash, iconTint = c.text3, subtitle = if (trash.isNotEmpty()) tr("%s 项", trash.size) else tr("空"), showChevron = true) { nav.navigate(Routes.TRASH) }
            }
        }
        if (recentFolders.isNotEmpty()) item(key = "recentFolders") {
            GroupLabel(tr("最近访问的文件夹"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                val list = recentFolders.filter { File(it.path).isDirectory }.take(6)
                list.forEachIndexed { i, f ->
                    PanelRow(f.name, icon = PaperIcons.FolderFilled, iconTint = FileKind.FOLDER.tint(c.isDark), subtitle = File(f.path).parent, showChevron = true) { nav.navigate(Routes.browse(f.path)) }
                    if (i < list.lastIndex) Hairline(startIndent = 51.dp)
                }
            }
        }
        item { Spacer(Modifier.padding(12.dp)) }
    }
}

@Composable
fun CategoryTile(label: String, icon: ImageVector, tint: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Paper.colors
    Column(
        modifier.clip(RoundedCornerShape(Radius.card)).background(c.surface).pressable(onClick).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(Radius.thumb)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Text(label, style = PaperType.caption, color = c.text, modifier = Modifier.padding(top = 7.dp))
    }
}

@Suppress("unused") private val keepStyle = ButtonStyle.Primary
