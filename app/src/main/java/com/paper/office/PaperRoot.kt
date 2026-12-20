package com.paper.office

import com.paper.core.common.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.paper.core.common.DocFormat
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.GlassTab
import com.paper.core.design.component.GlassTabBar
import com.paper.core.design.component.GlassTabBarHeight
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.LocalBottomBarPadding
import com.paper.core.design.component.LocalHazeState
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperDialog
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.ProgressDialog
import com.paper.core.design.component.ToastHost
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.component.pressable
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Motion
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperTheme
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.ThemeMode
import com.paper.core.engine.detect.FormatDetector
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalStorageAccess
import com.paper.core.navigation.LocalToaster
import com.paper.core.navigation.Navigator
import com.paper.core.navigation.Routes
import com.paper.core.storage.AppSettings
import com.paper.core.storage.PaperServices
import com.paper.core.storage.ThemePref
import com.paper.core.design.theme.PaperA11y
import com.paper.feature.archive.ArchiveScreen
import com.paper.feature.document.DocumentEditorScreen
import com.paper.feature.files.BrowseScreen
import com.paper.feature.files.FilesHomeScreen
import com.paper.feature.files.ImageViewerScreen
import com.paper.feature.files.MediaScreen
import com.paper.feature.files.SearchScreen
import com.paper.feature.files.TrashScreen
import com.paper.feature.files.UnsupportedScreen
import com.paper.feature.home.CreateScreen
import com.paper.feature.home.HomeScreen
import com.paper.feature.pdf.PdfScreen
import com.paper.feature.presentation.PresentationScreen
import com.paper.feature.settings.AboutScreen
import com.paper.feature.settings.AssociationsScreen
import com.paper.feature.settings.MeScreen
import com.paper.feature.settings.SettingsScreen
import com.paper.feature.spreadsheet.SpreadsheetScreen
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class Tab(val route: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

private val tabs = listOf(
    Tab(Routes.HOME, tr("首页"), PaperIcons.Home, PaperIcons.HomeFilled),
    Tab(Routes.FILES, com.paper.core.common.zhEn("文件", "Files"), PaperIcons.Folder, PaperIcons.FolderFilled),
    Tab("create?type={type}", tr("创建"), PaperIcons.Plus, PaperIcons.Plus),
    Tab(Routes.ME, tr("我的"), PaperIcons.User, PaperIcons.UserFilled),
)

@Composable
fun PaperRoot(activity: MainActivity) {
    val settings by PaperServices.get().settings.settings.collectAsState(initial = null)
    val mode = when (settings?.theme) { ThemePref.LIGHT -> ThemeMode.LIGHT; ThemePref.DARK -> ThemeMode.DARK; else -> ThemeMode.SYSTEM }
    val a11y = PaperA11y(
        reduceTransparency = settings?.reduceTransparency == true,
        increaseContrast = settings?.increaseContrast == true,
        reduceMotion = settings?.reduceMotion == true,
    )
    PaperTheme(mode, a11y) {
        if (activity.pickMode != null) {
            CompositionLocalProvider(LocalStorageAccess provides activity) {
                PickerScreen(activity.pickMode!!, onPick = { activity.deliverPick(it) }, onCancel = { activity.cancelPick() })
            }
        } else {
            AppShell(activity, settings)
        }
    }
}

@Composable
private fun AppShell(activity: MainActivity, settings: AppSettings?) {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    var toast by remember { mutableStateOf<ToastMessage?>(null) }
    val haze = remember { HazeState() }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val onTab = tabs.any { it.route == route }

    val navigator = remember(nav) {
        object : Navigator {
            override fun open(file: File, sessionId: String?) {
                scope.launch {
                    val s = PaperServices.get()
                    val ext = sessionId?.let { s.external.session(it) }
                    val fmt = withContext(Dispatchers.IO) {
                        if (file.isDirectory) null else runCatching { FormatDetector.detect(file, ext?.displayName, ext?.mime).format }.getOrDefault(DocFormat.UNKNOWN)
                    }
                    if (fmt == null) { nav.navigate(Routes.browse(file.absolutePath)); return@launch }
                    if (sessionId == null) runCatching { s.files.recordOpened(file) }
                    nav.navigate(Routes.editorFor(file, fmt, sessionId))
                }
            }
            override fun openNew(file: File, format: DocFormat) {
                scope.launch { runCatching { PaperServices.get().files.recordOpened(file) } }
                nav.navigate(Routes.editorFor(file, format, null, isNew = true))
            }
            override fun navigate(route: String) {
                if (route == Routes.FILES || route == Routes.HOME || route == Routes.ME) switchTab(nav, route) else nav.navigate(route)
            }
            override fun back() { if (!nav.popBackStack()) activity.moveTaskToBack(true) }
            override fun finishEditor() { if (!nav.popBackStack()) switchTab(nav, Routes.HOME) }
        }
    }

    // Consume intents from other apps.
    val incoming = activity.incoming
    LaunchedEffect(incoming) {
        when (val inc = incoming) {
            is Incoming.Open -> {
                activity.incoming = null
                navigator.open(inc.file, inc.sessionId)
                if (inc.restored) toast = ToastMessage(tr("已恢复上次未保存的编辑"))
            }
            is Incoming.Folder -> { activity.incoming = null; nav.navigate(Routes.browse(inc.dir.absolutePath)); toast = ToastMessage(inc.message) }
            null -> {}
        }
    }

    val c = Paper.colors
    val bottomPad = GlassTabBarHeight + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    CompositionLocalProvider(
        LocalNavigator provides navigator,
        LocalToaster provides { m -> toast = m },
        LocalStorageAccess provides activity,
        LocalHazeState provides haze,
        LocalBottomBarPadding provides bottomPad,
    ) {
        Box(Modifier.fillMaxSize().background(c.bg)) {
            NavHost(
                nav, startDestination = Routes.HOME,
                // iOS push/pop: the new screen slides in from the trailing edge while the old one
                // drifts a quarter of the way back; tabs crossfade. Reduce Motion: crossfade only.
                enterTransition = { if (isTabSwitch() || Motion.reduced) fadeIn(Motion.fade()) else slideInHorizontally(Motion.enter()) { it } },
                exitTransition = { if (isTabSwitch() || Motion.reduced) fadeOut(Motion.fade()) else slideOutHorizontally(Motion.enter()) { -it / 4 } + fadeOut(Motion.enter(), targetAlpha = 0.6f) },
                popEnterTransition = { if (isTabSwitch() || Motion.reduced) fadeIn(Motion.fade()) else slideInHorizontally(Motion.exit()) { -it / 4 } + fadeIn(Motion.exit(), initialAlpha = 0.6f) },
                popExitTransition = { if (isTabSwitch() || Motion.reduced) fadeOut(Motion.fade()) else slideOutHorizontally(Motion.exit()) { it } },
            ) {
                composable(Routes.HOME) { HomeScreen() }
                composable(Routes.FILES) { FilesHomeScreen() }
                composable("create?type={type}", arguments = listOf(navArgument("type") { type = NavType.StringType; defaultValue = "" })) { e -> CreateScreen(e.arg("type")) }
                composable(Routes.ME) { MeScreen() }
                composable(Routes.SETTINGS) { SettingsScreen() }
                composable(Routes.ABOUT) { AboutScreen() }
                composable(Routes.ASSOCIATIONS) { AssociationsScreen() }
                composable(Routes.TRASH) { TrashScreen() }
                composable(Routes.SEARCH) { SearchScreen() }
                composable(Routes.BROWSE, arguments = args("path", "cat")) { e -> BrowseScreen(e.arg("path"), e.arg("cat")) }
                composable(Routes.DOCUMENT, arguments = args("path", "session", "new")) { e -> DocumentEditorScreen(e.arg("path").orEmpty(), e.arg("session"), e.arg("new") == "1") }
                composable(Routes.SHEET, arguments = args("path", "session", "new")) { e -> SpreadsheetScreen(e.arg("path").orEmpty(), e.arg("session"), e.arg("new") == "1") }
                composable(Routes.SLIDES, arguments = args("path", "session", "new")) { e -> PresentationScreen(e.arg("path").orEmpty(), e.arg("session"), e.arg("new") == "1") }
                composable(Routes.PDF, arguments = args("path", "session")) { e -> PdfScreen(e.arg("path").orEmpty(), e.arg("session")) }
                composable(Routes.ARCHIVE, arguments = args("path", "session")) { e -> ArchiveScreen(e.arg("path").orEmpty(), e.arg("session")) }
                composable(Routes.IMAGE, arguments = args("path")) { e -> ImageViewerScreen(e.arg("path").orEmpty()) }
                composable(Routes.MEDIA, arguments = args("path")) { e -> MediaScreen(e.arg("path").orEmpty()) }
                composable(Routes.UNSUPPORTED, arguments = args("path", "session")) { e -> UnsupportedScreen(e.arg("path").orEmpty()) }
            }

            AnimatedVisibility(onTab, modifier = Modifier.align(Alignment.BottomCenter), enter = slideInVertically(Motion.offsetSheet()) { it } + fadeIn(Motion.fade()), exit = slideOutVertically(Motion.offsetSheet()) { it } + fadeOut(Motion.fade())) {
                TabBar(haze, route) { t -> switchTab(nav, if (t.route.startsWith("create")) "create?type=" else t.route) }
            }
            ToastHost(toast, onDismissed = { toast = null }, bottomOffset = if (onTab) bottomPad + 12.dp else 96.dp)
        }

        activity.opening?.let { (t, p) -> ProgressDialog(t, p, detail = tr("正在复制到 Paper 的工作区，原文件不会被修改"), onCancel = { activity.cancelOpening() }) }
        activity.openError?.let { msg -> PaperDialog(title = tr("无法打开文件"), message = msg, onDismiss = { activity.openError = null }, dismissText = null) }
        if (settings != null && !settings.onboardingDone) Onboarding(activity) { scope.launch { PaperServices.get().settings.setOnboardingDone(true) } }
    }
}

private fun androidx.compose.animation.AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch(): Boolean {
    val a = initialState.destination.route; val b = targetState.destination.route
    return tabs.any { it.route == a } && tabs.any { it.route == b }
}

/**
 * Switches tabs keeping each tab's own stack. Home is the start destination: going there only pops
 * back to it. (Navigating to it with restoreState would restore the stack that the popUpTo just saved
 * under its id, which is the tab being left, so Create would keep coming back.) Create always opens
 * fresh, without the sheet a previous "create?type=…" left open.
 */
private fun switchTab(nav: NavHostController, route: String) {
    val start = nav.graph.findStartDestination().id
    if (route == Routes.HOME) {
        // Saved, so the tab being left (a folder open in Files) comes back as it was.
        if (!nav.popBackStack(start, inclusive = false, saveState = true)) nav.navigate(Routes.HOME) { launchSingleTop = true }
        return
    }
    val create = route.startsWith("create")
    nav.navigate(route) {
        popUpTo(start) { saveState = !create }
        launchSingleTop = true
        restoreState = !create
    }
}

private fun args(vararg names: String) = names.map { n -> navArgument(n) { type = NavType.StringType; nullable = true; defaultValue = null } }
private fun NavBackStackEntry.arg(name: String): String? = arguments?.getString(name)?.takeIf { it.isNotEmpty() }

/** Floating glass tab bar: 4 destinations, the selection a pill that springs between them. */
@Composable
private fun TabBar(haze: HazeState, route: String?, onSelect: (Tab) -> Unit) {
    val items = remember { tabs.map { GlassTab(it.label, it.icon, it.selectedIcon) } }
    GlassTabBar(items, tabs.indexOfFirst { it.route == route }, { i -> onSelect(tabs[i]) }, haze)
}

/** First launch: what Paper is, that it is offline, and the optional storage permission. */
@Composable
private fun Onboarding(activity: MainActivity, onDone: () -> Unit) {
    val c = Paper.colors
    PaperSheet(onDismiss = onDone) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp)) {
            Text(tr("欢迎使用 Paper"), style = PaperType.largeTitle, color = c.text)
            Spacer(Modifier.height(16.dp))
            listOf(
                Triple(PaperIcons.FileText, tr("文档 · 表格 · 演示 · PDF"), tr("打开和编辑 Word、Excel、PowerPoint 与 PDF，解压 ZIP、RAR、7Z。")),
                Triple(PaperIcons.Lock, tr("完全离线"), tr("没有网络权限、没有账号和云端。所有处理都在本机完成。")),
                Triple(PaperIcons.Folder, tr("文件管理"), tr("授予“所有文件访问权限”即可整理手机中的文件；也可以先跳过。")),
            ).forEach { (i, t, d) ->
                Row(Modifier.padding(vertical = 9.dp)) {
                    Icon(i, null, tint = c.accent, modifier = Modifier.size(28.dp))
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(t, style = PaperType.headline, color = c.text)
                        Text(d, style = PaperType.subhead, color = c.text2)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            if (!activity.granted) PaperButton(tr("授予文件访问权限"), { onDone(); activity.request() }, fill = true)
            Spacer(Modifier.height(8.dp))
            PaperButton(if (activity.granted) tr("开始使用") else tr("稍后"), onDone, style = ButtonStyle.Secondary, fill = true)
        }
    }
}
