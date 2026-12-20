package com.paper.feature.files

import com.paper.core.common.tr
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.paper.core.common.Fmt
import com.paper.core.design.component.EmptyState
import com.paper.core.design.component.ErrorState
import com.paper.core.design.component.GlassTopBar
import com.paper.core.design.component.IconAction
import com.paper.core.design.component.LoadingState
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.ButtonStyle
import com.paper.core.design.component.glassSource
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.navigation.LocalNavigator
import com.paper.core.storage.Sharing
import com.paper.core.storage.Thumbnails
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Image preview: pinch zoom, pan, double-tap zoom, share/open-with. */
@Composable
fun ImageViewerScreen(path: String) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val file = remember(path) { File(path) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var chrome by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val haze = remember { HazeState() }

    LaunchedEffect(path) {
        val r = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 28) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
                        val max = 4096
                        val s = maxOf(info.size.width, info.size.height)
                        if (s > max) d.setTargetSampleSize((s + max - 1) / max)
                        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                } else Thumbnails.decodeSampled(file, 4096) ?: BitmapFactory.decodeFile(path)
            }
        }
        r.onSuccess { bmp = it; if (it == null) error = tr("无法解码此图片") }.onFailure { error = tr("无法打开图片：%s", it.message) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.fillMaxSize().glassSource(haze)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { chrome = !chrome }, onDoubleTap = { scale = if (scale > 1f) 1f else 2.5f; if (scale == 1f) offset = Offset.Zero })
            },
            contentAlignment = Alignment.Center,
        ) {
            val b = bmp
            when {
                error != null -> ErrorState(tr("无法显示"), error)
                b == null -> LoadingState()
                else -> Image(b.asImageBitmap(), file.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y })
            }
        }
        if (chrome) GlassTopBar(
            title = file.name, state = haze, subtitle = bmp?.let { "${it.width} × ${it.height} · ${Fmt.size(file.length())}" },
            navigationIcon = { IconAction(PaperIcons.ChevronLeft, tr("返回"), { nav.back() }) },
            actions = {
                IconAction(PaperIcons.Share, tr("分享"), { Sharing.share(context, listOf(file)) })
                IconAction(PaperIcons.External, tr("用其他应用打开"), { Sharing.openWith(context, file) })
            },
        )
    }
}

/** Audio/video playback with the platform player (offline, no codecs downloaded). */
@Composable
fun MediaScreen(path: String) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val file = remember(path) { File(path) }
    val haze = remember { HazeState() }
    var failed by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!failed) AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    val mc = MediaController(ctx); mc.setAnchorView(this); setMediaController(mc)
                    setVideoURI(Uri.fromFile(file))
                    setOnPreparedListener { start(); mc.show(0) }
                    setOnErrorListener { _, _, _ -> failed = true; true }
                }
            },
            modifier = Modifier.fillMaxSize().padding(top = 80.dp).glassSource(haze),
            onRelease = { it.stopPlayback() },
        ) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ErrorState(tr("无法播放"), tr("系统播放器不支持此媒体格式。"), onRetry = null)
        }
        GlassTopBar(
            title = file.name, state = haze, subtitle = Fmt.size(file.length()),
            navigationIcon = { IconAction(PaperIcons.ChevronLeft, tr("返回"), { nav.back() }) },
            actions = { IconAction(PaperIcons.External, tr("用其他应用打开"), { Sharing.openWith(context, file) }) },
        )
    }
}

/** Formats Paper doesn't edit: honest message + open with another app / share. */
@Composable
fun UnsupportedScreen(path: String) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val c = Paper.colors
    val file = remember(path) { File(path) }
    val haze = remember { HazeState() }
    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize().padding(top = 100.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            EmptyState(PaperIcons.File, tr("Paper 无法打开此类型"), tr("“%s”（%s）不是 Paper 支持的文档、表格、演示、PDF、压缩包、图片或媒体格式。", file.name, Fmt.size(file.length())))
            PaperButton(tr("用其他应用打开"), { Sharing.openWith(context, file) }, icon = PaperIcons.External)
            Spacer(Modifier.padding(6.dp))
            PaperButton(tr("分享"), { Sharing.share(context, listOf(file)) }, style = ButtonStyle.Secondary, icon = PaperIcons.Share)
        }
        GlassTopBar(title = file.name, state = haze, navigationIcon = { IconAction(PaperIcons.ChevronLeft, tr("返回"), { nav.back() }) })
    }
    @Suppress("UNUSED_VARIABLE") val unused = PaperType.body
}
