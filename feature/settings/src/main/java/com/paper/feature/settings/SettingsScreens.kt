package com.paper.feature.settings

import com.paper.core.common.tr
import com.paper.core.design.component.PaperDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.paper.core.common.DocFormat
import com.paper.core.common.Fmt
import com.paper.core.design.component.GroupLabel
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LargeTitleScaffold
import com.paper.core.design.component.Panel
import com.paper.core.design.component.PanelRow
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.PaperSwitch
import com.paper.core.design.component.SegmentedControl
import com.paper.core.design.component.SheetAction
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalStorageAccess
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.Routes
import com.paper.core.storage.AppSettings
import com.paper.core.storage.AutoSave
import com.paper.core.storage.PaperServices
import com.paper.core.storage.SortBy
import com.paper.core.storage.ThemePref
import com.paper.core.storage.ViewMode
import kotlinx.coroutines.launch

private fun appVersion(context: Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
}.getOrDefault("1.0")

/** True when the installed package requests no network permission at all (verified at runtime). */
private fun hasNoNetworkPermission(context: Context): Boolean = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
    info.requestedPermissions?.none { it == "android.permission.INTERNET" || it == "android.permission.ACCESS_NETWORK_STATE" } ?: true
}.getOrDefault(false)

@Composable
fun MeScreen() {
    val nav = LocalNavigator.current
    val access = LocalStorageAccess.current
    val context = LocalContext.current
    val c = Paper.colors
    val s = PaperServices.get()
    val settings by s.settings.settings.collectAsState(initial = AppSettings())
    val trash by s.files.observeTrash().collectAsState(initial = emptyList())
    val favs by s.files.observeFavorites().collectAsState(initial = emptyList())
    val recents by s.files.observeRecents().collectAsState(initial = emptyList())
    val offline = remember { hasNoNetworkPermission(context) }

    LargeTitleScaffold(title = tr("我的")) {
        item(key = "card") {
            Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(Radius.card)).background(c.accent), contentAlignment = Alignment.Center) {
                        Icon(PaperIcons.Paper, null, tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text("Paper", style = PaperType.title, color = c.text)
                        Text(if (offline) tr("完全离线 · 无账号 · 无网络权限") else tr("离线办公"), style = PaperType.subhead, color = c.text3)
                    }
                }
                Hairline()
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Stat("${recents.size}", tr("最近")) { nav.navigate(Routes.browse(null, "RECENT")) }
                    Stat("${favs.size}", tr("收藏")) { nav.navigate(Routes.browse(null, "FAVORITES")) }
                    Stat("${trash.size}", tr("回收站")) { nav.navigate(Routes.TRASH) }
                }
            }
        }
        item(key = "general") {
            GroupLabel(tr("通用"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("设置"), icon = PaperIcons.Settings, iconTint = c.text2, subtitle = tr("外观、视图、自动保存、预览"), showChevron = true) { nav.navigate(Routes.SETTINGS) }
                Hairline(startIndent = 51.dp)
                PanelRow(tr("默认打开方式"), icon = PaperIcons.External, iconTint = c.text2, subtitle = tr("让其他应用中的文件用 Paper 打开"), showChevron = true) { nav.navigate(Routes.ASSOCIATIONS) }
                Hairline(startIndent = 51.dp)
                PanelRow(tr("文件访问权限"), icon = PaperIcons.Lock, iconTint = c.text2, subtitle = if (access.granted) tr("已授予所有文件访问权限") else tr("未授予 · 仅可访问 Paper 空间"),
                    trailing = { if (!access.granted) Text(tr("授予"), style = PaperType.subhead, color = c.accentLink) }) { if (!access.granted) access.request() else openAppSettings(context) }
            }
        }
        item(key = "about") {
            GroupLabel(tr("关于"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("关于 Paper"), icon = PaperIcons.Info, iconTint = c.text2, subtitle = tr("版本 %s", appVersion(context)), showChevron = true) { nav.navigate(Routes.ABOUT) }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
    @Suppress("UNUSED_VARIABLE") val u = settings
}

@Composable
private fun Stat(value: String, label: String, onClick: () -> Unit) {
    val c = Paper.colors
    Column(Modifier.clip(RoundedCornerShape(Radius.thumb)).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = PaperType.title, color = c.text)
        Text(label, style = PaperType.caption, color = c.text3)
    }
}

private fun openAppSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
fun SettingsScreen() {
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val c = Paper.colors
    val s = PaperServices.get()
    val st by s.settings.settings.collectAsState(initial = AppSettings())
    val scope = rememberCoroutineScope()
    var autoSheet by remember { mutableStateOf(false) }
    var sortSheet by remember { mutableStateOf(false) }

    LargeTitleScaffold(title = tr("设置"), navigationIcon = { IconAction(PaperIcons.ChevronLeft, tr("返回"), { nav.back() }) }) {
        item(key = "look") {
            GroupLabel(tr("外观"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(tr("主题"), style = PaperType.rowTitle, color = c.text, modifier = Modifier.padding(bottom = 10.dp))
                    SegmentedControl(listOf(ThemePref.SYSTEM to tr("跟随系统"), ThemePref.LIGHT to tr("浅色"), ThemePref.DARK to tr("深色")), st.theme, { scope.launch { s.settings.setTheme(it) } }, Modifier.fillMaxWidth())
                }
            }
        }
        item(key = "a11y") {
            GroupLabel(tr("辅助功能"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("降低透明度"), subtitle = tr("导航栏、工具栏和弹出面板改用不透明背景"), trailing = { PaperSwitch(st.reduceTransparency) { v -> scope.launch { s.settings.setReduceTransparency(v) } } })
                Hairline(startIndent = 16.dp)
                PanelRow(tr("增强对比度"), subtitle = tr("加深分隔线、边框和次要文字"), trailing = { PaperSwitch(st.increaseContrast) { v -> scope.launch { s.settings.setIncreaseContrast(v) } } })
                Hairline(startIndent = 16.dp)
                PanelRow(tr("减弱动态效果"), subtitle = tr("按压不再放大回弹，界面切换改为淡入淡出。系统“移除动画”开启时自动生效"), trailing = { PaperSwitch(st.reduceMotion) { v -> scope.launch { s.settings.setReduceMotion(v) } } })
            }
        }
        item(key = "view") {
            GroupLabel(tr("文件浏览"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(tr("默认视图"), style = PaperType.rowTitle, color = c.text, modifier = Modifier.padding(bottom = 10.dp))
                    SegmentedControl(listOf(ViewMode.LIST to tr("列表"), ViewMode.GRID to tr("图标")), st.viewMode, { scope.launch { s.settings.setViewMode(it) } }, Modifier.fillMaxWidth())
                }
                Hairline(startIndent = 16.dp)
                val sortLabel = mapOf(SortBy.NAME to tr("名称"), SortBy.MODIFIED to tr("修改时间"), SortBy.SIZE to tr("大小"), SortBy.TYPE to tr("类型"))
                PanelRow(tr("排序方式"), subtitle = "${sortLabel[st.sortBy]} · ${if (st.sortAscending) tr("升序") else tr("降序")}", showChevron = true) { sortSheet = true }
                Hairline(startIndent = 16.dp)
                PanelRow(tr("文件夹置顶"), trailing = { PaperSwitch(st.foldersFirst) { v -> scope.launch { s.settings.setFoldersFirst(v) } } })
                Hairline(startIndent = 16.dp)
                PanelRow(tr("显示隐藏文件"), subtitle = tr("以“.”开头的文件和文件夹"), trailing = { PaperSwitch(st.showHidden) { v -> scope.launch { s.settings.setShowHidden(v) } } })
                Hairline(startIndent = 16.dp)
                PanelRow(tr("删除前确认"), trailing = { PaperSwitch(st.confirmDelete) { v -> scope.launch { s.settings.setConfirmDelete(v) } } })
            }
        }
        item(key = "preview") {
            GroupLabel(tr("预览"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("显示缩略图"), subtitle = tr("图片、视频、PDF 首页与 Office 内嵌预览"), trailing = { PaperSwitch(st.thumbnails) { v -> scope.launch { s.settings.setThumbnails(v) } } })
                Hairline(startIndent = 16.dp)
                PanelRow(tr("PDF 夜间模式"), subtitle = tr("阅读 PDF 时默认反色显示"), trailing = { PaperSwitch(st.pdfDarkMode) { v -> scope.launch { s.settings.setPdfDarkMode(v) } } })
            }
        }
        item(key = "edit") {
            GroupLabel(tr("编辑"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("自动保存"), subtitle = st.autoSave.label, showChevron = true) { autoSheet = true }
            }
            Text(tr("自动保存仅作用于本机可写入的文件。来自微信、QQ 等应用的文件不会被自动写回，未保存的修改会保留为恢复草稿。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 34.dp, vertical = 8.dp))
        }
        item(key = "data") {
            GroupLabel(tr("数据"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("清除最近使用记录"), icon = null) { scope.launch { s.files.clearRecents(); toaster(ToastMessage(tr("已清除最近使用记录"))) } }
                Hairline(startIndent = 16.dp)
                PanelRow(tr("清理临时文件"), subtitle = tr("转换与预览产生的缓存（不影响你的文件）")) {
                    scope.launch {
                        val freed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val dirs = listOf(s.tempDir, java.io.File(s.context.cacheDir, "archive-preview"))
                            val size = dirs.sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
                            dirs.forEach { d -> d.listFiles()?.forEach { it.deleteRecursively() } }
                            runCatching { s.external.cleanup() }
                            size
                        }
                        toaster(ToastMessage(tr("已清理 %s", Fmt.size(freed))))
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    if (autoSheet) PaperSheet(onDismiss = { autoSheet = false }, title = tr("自动保存")) {
        AutoSave.entries.forEach { a -> SheetAction(a.label, if (a == st.autoSave) PaperIcons.Check else null) { autoSheet = false; scope.launch { s.settings.setAutoSave(a) } } }
    }
    if (sortSheet) PaperSheet(onDismiss = { sortSheet = false }, title = tr("排序方式")) {
        listOf(SortBy.NAME to tr("名称"), SortBy.MODIFIED to tr("修改时间"), SortBy.SIZE to tr("大小"), SortBy.TYPE to tr("类型")).forEach { (b, l) ->
            SheetAction(l, if (b == st.sortBy) PaperIcons.Check else null) { scope.launch { s.settings.setSort(b, st.sortAscending) } }
        }
        Hairline(startIndent = 20.dp)
        SheetAction(tr("升序"), if (st.sortAscending) PaperIcons.Check else null) { scope.launch { s.settings.setSort(st.sortBy, true) } }
        SheetAction(tr("降序"), if (!st.sortAscending) PaperIcons.Check else null) { scope.launch { s.settings.setSort(st.sortBy, false) } }
    }
}

/** Default-open settings: what Paper registers for, and how to make it the default handler. */
@Composable
fun AssociationsScreen() {
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val c = Paper.colors
    val groups = listOf(
        tr("Word 文档") to listOf(DocFormat.DOCX, DocFormat.DOC, DocFormat.ODT, DocFormat.RTF, DocFormat.TXT),
        tr("Excel 表格") to listOf(DocFormat.XLSX, DocFormat.XLS, DocFormat.CSV, DocFormat.ODS),
        tr("PowerPoint 演示") to listOf(DocFormat.PPTX, DocFormat.PPT),
        "PDF" to listOf(DocFormat.PDF),
        tr("压缩包") to listOf(DocFormat.ZIP, DocFormat.RAR, DocFormat.SEVEN_Z, DocFormat.TAR, DocFormat.GZ, DocFormat.BZ2, DocFormat.XZ),
    )
    LargeTitleScaffold(title = tr("默认打开方式"), navigationIcon = { IconAction(PaperIcons.ChevronLeft, tr("返回"), { nav.back() }) }) {
        item(key = "how") {
            Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(tr("如何设为默认"), style = PaperType.headline, color = c.text)
                    Text(
                        tr("Android 不允许应用自行把自己设为默认。请在微信、QQ、文件管理器等应用中打开文件时，于系统弹出的“打开方式”中选择 Paper，并点“始终”。若之前选过其他应用，可在系统设置中清除那个应用的默认设置。"),
                        style = PaperType.subhead, color = c.text2, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
                    )
                    PaperButton(tr("打开系统默认应用设置"), {
                        val ok = runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                        if (!ok) runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, style = ButtonStyle.Secondary)
                    Spacer(Modifier.height(8.dp))
                    PaperButton(tr("Paper 应用信息（清除默认设置）"), { openAppSettings(context) }, style = ButtonStyle.Plain)
                }
            }
        }
        item(key = "types") {
            GroupLabel(tr("Paper 可处理的类型"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                groups.forEachIndexed { i, (g, fs) ->
                    PanelRow(g, subtitle = fs.flatMap { it.extensions.take(2) }.distinct().joinToString(" ") { ".$it" }, trailing = { Icon(PaperIcons.CheckCircle, null, tint = c.live, modifier = Modifier.size(20.dp)) })
                    if (i < groups.lastIndex) Hairline(startIndent = 16.dp)
                }
            }
            Text(tr("即使来源应用给出错误或空的文件类型（如 application/octet-stream），Paper 也会按文件内容识别真实格式。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 34.dp, vertical = 8.dp))
        }
    }
    @Suppress("UNUSED_VARIABLE") val u = toaster
}

@Composable
fun AboutScreen() {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val c = Paper.colors
    val offline = remember { hasNoNetworkPermission(context) }
    val libs = listOf(
        "Apache POI 5.2.5" to tr("Apache License 2.0 · Word / Excel / PowerPoint 读写"),
        "PdfBox-Android 2.0.27" to tr("Apache License 2.0 · PDF 编辑、注释、表单、加密"),
        "Apache Commons Compress 1.27" to "Apache License 2.0 · TAR / GZ / BZ2 / XZ",
        "XZ for Java 1.10" to tr("Public Domain · XZ 解压"),
        "zip4j 2.11" to tr("Apache License 2.0 · ZIP 读写与 AES 加密"),
        "7-Zip-JBinding-4Android 16.02" to tr("LGPL 2.1 + unRAR 许可 · RAR / RAR5 / 7Z 解压（不支持创建 RAR）"),
        "Haze 1.1" to tr("Apache License 2.0 · 毛玻璃效果"),
        "AndroidX / Jetpack Compose / Room / DataStore / WorkManager" to "Apache License 2.0",
        "Lucide Icons" to tr("ISC License · 线性图标"),
        "Apple Design Skill (naplesblue)" to tr("设计规范参考（Liquid Glass 设计语言移植）"),
        "Liquid Glass Engineering / Glass HQ liquid-glass" to tr("MIT License · 玻璃光学模型、材质曲线、轮缘光与弹簧参数（见 assets/licenses）"),
    )
    LargeTitleScaffold(title = tr("关于"), navigationIcon = { IconAction(PaperIcons.ChevronLeft, tr("返回"), { nav.back() }) }) {
        item(key = "head") {
            Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(76.dp).clip(RoundedCornerShape(Radius.hero)).background(c.accent), contentAlignment = Alignment.Center) {
                    Icon(PaperIcons.Paper, null, tint = Color.White, modifier = Modifier.size(40.dp))
                }
                Text("Paper", style = PaperType.largeTitle, color = c.text, modifier = Modifier.padding(top = 10.dp))
                Text(tr("版本 %s", appVersion(context)), style = PaperType.subhead, color = c.text3)
            }
        }
        item(key = "privacy") {
            GroupLabel(tr("隐私"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("网络权限"), subtitle = if (offline) tr("已验证：本应用未申请任何网络权限") else tr("注意：检测到网络权限"), trailing = { Icon(if (offline) PaperIcons.CheckCircle else PaperIcons.Alert, null, tint = if (offline) c.live else c.danger, modifier = Modifier.size(20.dp)) })
                Hairline(startIndent = 16.dp)
                PanelRow(tr("账号与云同步"), subtitle = tr("无。不登录、不上传、不同步"))
                Hairline(startIndent = 16.dp)
                PanelRow(tr("数据收集"), subtitle = tr("无统计、无广告、无崩溃上报"))
                Hairline(startIndent = 16.dp)
                PanelRow(tr("文档处理"), subtitle = tr("全部在本机完成，可在飞行模式下使用"))
            }
        }
        item(key = "libs") {
            GroupLabel(tr("开源组件与许可证"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                libs.forEachIndexed { i, (n, l) ->
                    PanelRow(n, subtitle = l)
                    if (i < libs.lastIndex) Hairline(startIndent = 16.dp)
                }
            }
            Text(tr("RAR 解压基于 unRAR 源码，受 unRAR 许可约束：不得用于重建 RAR 压缩算法，因此 Paper 不提供 RAR 创建功能。"),
                style = PaperType.caption, color = c.text3, textAlign = TextAlign.Start, modifier = Modifier.padding(horizontal = 34.dp, vertical = 8.dp))
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    @Suppress("UNUSED_VARIABLE") val u = Build.VERSION.SDK_INT
}

@Suppress("unused") private val keepANF = ActivityNotFoundException::class
