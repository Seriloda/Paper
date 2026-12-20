package com.paper.core.design.component

import com.paper.core.common.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Motion
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bottom sheet (glisse Sheet): a piece of glass that floats up from the bottom edge, inset from
 * the sides, with a grabber; drag it down or tap outside to close. A [title] is centred in a bar
 * along its top with a close button at the far corner.
 */
@Composable
fun PaperSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    skipPartiallyExpanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Paper.colors
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded)
    val scope = rememberCoroutineScope()
    val shape = GlassShape(Radius.floating)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = Color.Transparent,
        contentColor = c.text,
        scrimColor = c.scrim,
        shape = RoundedCornerShape(0.dp),
        dragHandle = null,
        tonalElevation = 0.dp,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Column(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                .shadow(24.dp, shape, ambientColor = c.shadow, spotColor = c.shadow)
                .clip(shape)
                .background(c.surface) // own window: no backdrop to blur, so opaque rather than muddy
                .glassRim(shape, c)
                .padding(bottom = 12.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 7.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 5.dp).clip(CircleShape).background(c.faint))
            }
            if (title != null) {
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(title, style = PaperType.headline, color = c.text, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.padding(horizontal = 48.dp))
                    Box(
                        Modifier.align(Alignment.CenterEnd).size(44.dp).clip(CircleShape)
                            .clickable { scope.launch { state.hide() }.invokeOnCompletion { onDismiss() } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(30.dp).clip(CircleShape).background(c.fill), contentAlignment = Alignment.Center) {
                            Icon(PaperIcons.Close, tr("关闭"), tint = c.text2, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            } else Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

/** A row in an action sheet / context menu. Full-width, ≥ 52dp, icon leading. */
@Composable
fun SheetAction(
    text: String,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    detail: String? = null,
    onClick: () -> Unit,
) {
    val c = Paper.colors
    val color = when {
        !enabled -> c.text4
        destructive -> c.danger
        else -> c.text
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = if (destructive) c.danger else if (enabled) c.text2 else c.text4, modifier = Modifier.size(22.dp))
        Text(text, style = PaperType.body, color = color, modifier = Modifier.weight(1f))
        if (detail != null) Text(detail, style = PaperType.meta, color = c.text3)
    }
}

/** Lighter dim behind dialogs (Apple dims a little), and a plain fade for the window itself. */
@Composable
private fun DialogWindowLook(dim: Float) {
    val view = LocalView.current
    SideEffect {
        (view.parent as? DialogWindowProvider)?.window?.let { w ->
            w.setDimAmount(dim)
            w.setWindowAnimations(android.R.style.Animation_Toast)
        }
    }
}

/** A dialog card that swells into place on glisse's dialog spring (0.92 → 1, fading in early). */
@Composable
private fun DialogCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Paper.colors
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, Motion.dialogIn()) }
    val shape = RoundedCornerShape(Radius.hero)
    DialogWindowLook(c.scrim.alpha)
    Column(
        modifier
            .graphicsLayer {
                val v = appear.value
                val s = 0.92f + 0.08f * v
                scaleX = s; scaleY = s
                alpha = (v / 0.6f).coerceIn(0f, 1f)
            }
            .shadow(28.dp, shape, ambientColor = c.shadow, spotColor = c.shadow)
            .clip(shape)
            .background(c.surface) // own window: no backdrop to blur, so opaque rather than muddy
            .glassRim(shape, c),
        content = content,
    )
}

/** Alert (glisse Dialog): asks or says one thing; the button to press last sits at the end. */
@Composable
fun PaperDialog(
    title: String,
    onDismiss: () -> Unit,
    message: String? = null,
    confirmText: String = tr("好"),
    onConfirm: (() -> Unit)? = null,
    dismissText: String? = tr("取消"),
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val c = Paper.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard(Modifier.padding(horizontal = 32.dp).widthIn(max = 420.dp).fillMaxWidth()) {
            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 16.dp)) {
                Text(title, style = PaperType.headline, color = c.text, textAlign = TextAlign.Start)
                if (message != null) Text(message, style = PaperType.subhead, color = c.text2, modifier = Modifier.padding(top = 8.dp))
                if (content != null) {
                    Spacer(Modifier.height(14.dp))
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), content = content)
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (dismissText != null) PaperButton(dismissText, onDismiss, Modifier.weight(1f), style = ButtonStyle.Secondary)
                PaperButton(
                    confirmText, { onConfirm?.invoke() ?: onDismiss() }, Modifier.weight(1f),
                    style = if (destructive) ButtonStyle.Destructive else ButtonStyle.Primary, enabled = confirmEnabled,
                )
            }
        }
    }
}

/** Single text input dialog with inline validation (rename, new folder, password …). */
@Composable
fun TextInputDialog(
    title: String,
    initial: String = "",
    label: String = "",
    placeholder: String = "",
    confirmText: String = tr("完成"),
    message: String? = null,
    isPassword: Boolean = false,
    selectBaseName: Boolean = false,
    validate: (String) -> String? = { null },
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    val error = if (value == initial && initial.isEmpty()) null else validate(value)
    val focus = remember { FocusRequester() }
    PaperDialog(
        title = title, message = message, onDismiss = onDismiss, confirmText = confirmText,
        confirmEnabled = error == null && value.isNotEmpty(), onConfirm = { if (error == null) onConfirm(value) },
    ) {
        Box(Modifier.focusRequester(focus)) {
            LabeledField(label, value, { value = it }, placeholder = placeholder, isPassword = isPassword, error = error, keyboardOptions = keyboardOptions)
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/**
 * Activity indicator (glisse Spinner, as on Apple platforms): spokes that light in turn.
 * It keeps turning under Reduce Motion — it is the only sign that work is going on.
 */
@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = Paper.colors.text2, label: String = tr("正在处理")) {
    val t = rememberInfiniteTransition(label = "spinner")
    val turn by t.animateFloat(0f, 8f, infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Restart), label = "spokes")
    Canvas(modifier.size(size).semantics { contentDescription = label }) {
        val lead = turn.toInt() % 8
        val r = this.size.minDimension / 2
        val w = r * 0.22f
        for (i in 0 until 8) {
            val a = (i * 45.0 - 90.0) * PI / 180.0
            val age = (lead - i + 8) % 8
            val alpha = 1f - age * 0.11f
            val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
            drawLine(color.copy(alpha = color.alpha * alpha), center + dir * (r * 0.45f), center + dir * (r - w / 2), strokeWidth = w, cap = StrokeCap.Round)
        }
    }
}

/** Determinate/indeterminate progress overlay with optional cancel. Never blocks silently. */
@Composable
fun ProgressDialog(
    title: String,
    progress: Float? = null,
    detail: String? = null,
    onCancel: (() -> Unit)? = null,
) {
    val c = Paper.colors
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        DialogCard(Modifier.padding(horizontal = 48.dp).widthIn(max = 380.dp).fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = PaperType.headline, color = c.text, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                if (progress == null) {
                    Spinner(size = 30.dp, label = title)
                } else {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) }, color = c.accent, trackColor = c.track,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), drawStopIndicator = {}, gapSize = 0.dp,
                    )
                    Text("${(progress * 100).toInt()}%", style = PaperType.meta, color = c.text3, modifier = Modifier.padding(top = 8.dp))
                }
                if (detail != null) Text(detail, style = PaperType.meta, color = c.text3, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                if (onCancel != null) {
                    Spacer(Modifier.height(14.dp))
                    PaperButton(tr("取消"), onCancel, style = ButtonStyle.Secondary, fill = true)
                }
            }
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String? = null,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val c = Paper.colors
    Column(
        modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = c.faint, modifier = Modifier.size(48.dp))
        Text(title, style = PaperType.title3, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
        if (message != null) Text(message, style = PaperType.subhead, color = c.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            PaperButton(actionText, onAction, style = ButtonStyle.Secondary)
        }
    }
}

@Composable
fun ErrorState(title: String, message: String?, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) =
    EmptyState(PaperIcons.Alert, title, message, modifier, if (onRetry != null) tr("重试") else null, onRetry)

@Composable
fun LoadingState(text: String = tr("正在打开…"), modifier: Modifier = Modifier) {
    val c = Paper.colors
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Spinner(size = 28.dp, label = text)
        Text(text, style = PaperType.subhead, color = c.text3, modifier = Modifier.padding(top = 14.dp))
    }
}

/** Message shown in the glass toast host. */
data class ToastMessage(
    val text: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val isError: Boolean = false,
    val id: Long = System.nanoTime(),
)

/** Floating glass capsule toast (bottom), with optional action such as 撤销 (undo). */
@Composable
fun ToastHost(message: ToastMessage?, onDismissed: () -> Unit, modifier: Modifier = Modifier, bottomOffset: Dp = 96.dp) {
    val c = Paper.colors
    LaunchedEffect(message?.id) {
        if (message != null) {
            delay(if (message.actionLabel != null) 5000 else 2600)
            onDismissed()
        }
    }
    // Keep the last message so the capsule still has its text while it leaves.
    var shown by remember { mutableStateOf(message) }
    if (message != null) shown = message
    Box(modifier.fillMaxSize().padding(bottom = bottomOffset), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn(Motion.fade()) + slideInVertically(Motion.offsetDialog()) { it / 2 } + scaleIn(Motion.dialogIn(), initialScale = 0.92f),
            exit = fadeOut(tween(160)) + slideOutVertically(Motion.offsetDialog()) { it / 3 } + scaleOut(Motion.dialogOut(), targetScale = 0.92f),
        ) {
            val m = shown ?: return@AnimatedVisibility
            val shape = RoundedCornerShape(50)
            Row(
                Modifier.padding(horizontal = 20.dp).widthIn(max = 520.dp)
                    .glassSurface(shape, LocalHazeState.current, strong = true, elevation = 14.dp)
                    .padding(start = 18.dp, end = if (m.actionLabel != null) 6.dp else 18.dp, top = 6.dp, bottom = 6.dp)
                    .heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (m.isError) Icon(PaperIcons.Alert, null, tint = c.heat, modifier = Modifier.padding(end = 8.dp).size(18.dp))
                Text(m.text, style = PaperType.subhead, color = c.text, modifier = Modifier.weight(1f, fill = false))
                if (m.actionLabel != null) {
                    Text(
                        m.actionLabel, style = PaperType.subhead.copy(fontWeight = FontWeight.SemiBold), color = c.accentLink,
                        modifier = Modifier.padding(start = 10.dp).clip(RoundedCornerShape(50)).clickable { m.onAction?.invoke(); onDismissed() }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}
