package com.paper.core.design.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.paper.core.common.FileKind
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper

fun FileKind.icon(): ImageVector = when (this) {
    FileKind.FOLDER -> PaperIcons.FolderFilled
    FileKind.WORD -> PaperIcons.FileText
    FileKind.SPREADSHEET -> PaperIcons.Sheet
    FileKind.PRESENTATION -> PaperIcons.Presentation
    FileKind.PDF -> PaperIcons.Pdf
    FileKind.ARCHIVE -> PaperIcons.Archive
    FileKind.IMAGE -> PaperIcons.Image
    FileKind.AUDIO -> PaperIcons.Music
    FileKind.VIDEO -> PaperIcons.Video
    FileKind.TEXT -> PaperIcons.FileText
    FileKind.OTHER -> PaperIcons.File
}

/**
 * Document-type identity colours. Muted, low-saturation and only used on the small type tile —
 * the same role Pages/Numbers/Keynote icons play in Apple Files — never as page decoration.
 */
fun FileKind.tint(dark: Boolean): Color = when (this) {
    FileKind.FOLDER -> if (dark) Color(0xFF64A8F0) else Color(0xFF4A8FE0)
    FileKind.WORD -> if (dark) Color(0xFF7DA7E8) else Color(0xFF3A6FC4)
    FileKind.SPREADSHEET -> if (dark) Color(0xFF6CC28A) else Color(0xFF2F8A55)
    FileKind.PRESENTATION -> if (dark) Color(0xFFE8A06A) else Color(0xFFC8682A)
    FileKind.PDF -> if (dark) Color(0xFFE88080) else Color(0xFFC24444)
    FileKind.ARCHIVE -> if (dark) Color(0xFFB0A48A) else Color(0xFF7C6F55)
    FileKind.IMAGE -> if (dark) Color(0xFFB59AE0) else Color(0xFF7A5BB8)
    FileKind.AUDIO -> if (dark) Color(0xFFE88FB0) else Color(0xFFB8507A)
    FileKind.VIDEO -> if (dark) Color(0xFF8AB4C8) else Color(0xFF4A7F98)
    FileKind.TEXT, FileKind.OTHER -> if (dark) Color(0xFF9A9AA0) else Color(0xFF7A7A80)
}

/** File type tile: rounded thumb (r12) with a soft tint and the type glyph, or a real thumbnail. */
@Composable
fun FileTypeIcon(kind: FileKind, modifier: Modifier = Modifier, size: Dp = 40.dp, thumbnail: ImageBitmap? = null) {
    val c = Paper.colors
    val tint = kind.tint(c.isDark)
    val shape = RoundedCornerShape(if (size >= 64.dp) 14.dp else 10.dp)
    if (thumbnail != null) {
        Image(thumbnail, null, contentScale = ContentScale.Crop, modifier = modifier.size(size).clip(shape).background(c.surface2))
        return
    }
    if (kind == FileKind.FOLDER) {
        Box(modifier.size(size), contentAlignment = Alignment.Center) {
            Icon(kind.icon(), null, tint = tint, modifier = Modifier.size(size * 0.86f))
        }
        return
    }
    Box(
        modifier.size(size).clip(shape).background(tint.copy(alpha = if (c.isDark) 0.18f else 0.11f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(kind.icon(), null, tint = tint, modifier = Modifier.size(size * 0.52f))
    }
}
