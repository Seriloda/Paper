package com.paper.feature.home

import com.paper.core.common.tr
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.paper.core.common.DocFormat
import com.paper.core.common.FileKind
import com.paper.core.common.sanitizeFileName
import com.paper.core.common.validateFileName
import com.paper.core.design.component.FileTypeIcon
import com.paper.core.design.component.GroupLabel
import com.paper.core.design.component.Hairline
import com.paper.core.design.component.LabeledField
import com.paper.core.design.component.LargeTitleScaffold
import com.paper.core.design.component.Panel
import com.paper.core.design.component.PanelRow
import com.paper.core.design.component.PaperButton
import com.paper.core.design.component.PaperSheet
import com.paper.core.design.component.ProgressDialog
import com.paper.core.design.component.ToastMessage
import com.paper.core.design.component.pressable
import com.paper.core.design.icons.PaperIcons
import com.paper.core.design.theme.Paper
import com.paper.core.design.theme.PaperType
import com.paper.core.design.theme.Radius
import com.paper.core.engine.pdf.PdfEngine
import com.paper.core.engine.sheet.SheetDoc
import com.paper.core.engine.slides.BuiltInThemes
import com.paper.core.engine.slides.PptxDoc
import com.paper.core.engine.slides.SlideTheme
import com.paper.core.engine.word.DocxCodec
import com.paper.core.engine.word.WordDocument
import com.paper.core.engine.word.WordIO
import com.paper.core.engine.word.WordPdfExporter
import com.paper.core.engine.detect.FormatDetector
import com.paper.core.navigation.FolderPickerSheet
import com.paper.core.navigation.LocalNavigator
import com.paper.core.navigation.LocalToaster
import com.paper.core.storage.AtomicFiles
import com.paper.core.storage.PaperServices
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class NewKind(val format: DocFormat, val title: String, val desc: String, val defaultName: String)

private val kinds = listOf(
    NewKind(DocFormat.DOCX, tr("Word 文档"), tr(".docx · 富文本排版"), tr("未命名文档")),
    NewKind(DocFormat.XLSX, tr("Excel 表格"), tr(".xlsx · 公式与图表"), tr("未命名表格")),
    NewKind(DocFormat.PPTX, tr("PowerPoint 演示"), tr(".pptx · 16:9 幻灯片"), tr("未命名演示")),
    NewKind(DocFormat.TXT, tr("纯文本"), ".txt · UTF-8", tr("未命名文本")),
    NewKind(DocFormat.PDF, tr("空白 PDF"), tr(".pdf · A4 页面"), tr("未命名 PDF")),
)

/** Writes a brand-new file of [format] (real, valid documents — never empty placeholders). */
suspend fun createBlankFile(target: File, format: DocFormat, theme: SlideTheme?, pages: Int = 1) = withContext(Dispatchers.IO) {
    when (format) {
        DocFormat.DOCX -> AtomicFiles.write(target) { DocxCodec.write(WordDocument.blank(), null, it) }
        DocFormat.XLSX -> { val d = SheetDoc.blank(); try { AtomicFiles.write(target) { out -> d.write(out, DocFormat.XLSX) } } finally { d.close() } }
        DocFormat.PPTX -> { val d = PptxDoc.blank(theme); try { AtomicFiles.write(target) { d.write(it) } } finally { d.close() } }
        DocFormat.TXT -> AtomicFiles.write(target) { it.write(ByteArray(0)) }
        DocFormat.PDF -> { val tmp = File(target.parentFile, ".${target.name}.tmp"); PdfEngine.createBlank(tmp, pages, PDRectangle.A4); if (!tmp.renameTo(target)) { tmp.copyTo(target, true); tmp.delete() } }
        else -> error(tr("不支持新建该格式"))
    }
    PaperServices.get().files.scan(target)
}

private fun copyUriToTemp(context: Context, uri: Uri, dir: File, index: Int): File? = runCatching {
    val name = PaperServices.get().external.queryName(uri) ?: "image$index.jpg"
    val f = File(dir, "${index}_${sanitizeFileName(name)}")
    context.contentResolver.openInputStream(uri)?.use { ins -> f.outputStream().use { ins.copyTo(it) } }
    f
}.getOrNull()

@Composable
fun CreateScreen(initialType: String?) {
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val context = LocalContext.current
    val c = Paper.colors
    val s = PaperServices.get()
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf<NewKind?>(null) }
    var busy by remember { mutableStateOf<Pair<String, Float?>?>(null) }

    // A shortcut ("+ 文档" on Home) opens its sheet once: coming back to this screen later, from the
    // editor or another tab, must not open it again.
    var shortcutUsed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialType) {
        if (!initialType.isNullOrEmpty() && !shortcutUsed) {
            shortcutUsed = true
            creating = kinds.firstOrNull { it.format.extensions.first() == initialType }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = tr("正在生成 PDF…") to 0f
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val tmp = File(s.tempDir, "img2pdf-${System.nanoTime()}").apply { mkdirs() }
                    try {
                        val imgs = uris.mapIndexedNotNull { i, u -> copyUriToTemp(context, u, tmp, i) }
                        if (imgs.isEmpty()) error(tr("无法读取所选图片"))
                        val target = s.files.uniqueFile(s.files.defaultSaveDir(), tr("图片转 PDF.pdf"))
                        val part = File(target.parentFile, ".${target.name}.tmp")
                        PdfEngine.imagesToPdf(imgs, part, fitA4 = true) { p -> busy = tr("正在生成 PDF…") to p }
                        if (!part.renameTo(target)) { part.copyTo(target, true); part.delete() }
                        s.files.scan(target); target
                    } finally { tmp.deleteRecursively() }
                }
            }
            busy = null
            r.onSuccess { toaster(ToastMessage(tr("已生成 %s", it.name))); nav.open(it) }.onFailure { toaster(ToastMessage(tr("生成失败：%s", it.message), isError = true)) }
        }
    }

    val wordPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = tr("正在转换为 PDF…") to 0f
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val tmp = File(s.tempDir, "w2p-${System.nanoTime()}").apply { mkdirs() }
                    try {
                        val src = copyUriToTemp(context, uri, tmp, 0) ?: error(tr("无法读取文件"))
                        val fmt = FormatDetector.detect(src).format
                        if (fmt.kind != FileKind.WORD && fmt != DocFormat.TXT) error(tr("所选文件不是 Word/文本文档（检测为 %s）", fmt.label))
                        val doc = WordIO.load(src, fmt)
                        val target = s.files.uniqueFile(s.files.defaultSaveDir(), src.name.substringAfter('_').substringBeforeLast('.') + ".pdf")
                        AtomicFiles.write(target) { out -> WordPdfExporter.export(doc, out) { p -> busy = tr("正在转换为 PDF…") to p } }
                        s.files.scan(target); target
                    } finally { tmp.deleteRecursively() }
                }
            }
            busy = null
            r.onSuccess { toaster(ToastMessage(tr("已导出 %s", it.name))); nav.open(it) }.onFailure { toaster(ToastMessage(tr("转换失败：%s", it.message), isError = true)) }
        }
    }

    LargeTitleScaffold(title = tr("创建")) {
        item(key = "new") {
            GroupLabel(tr("新建空白文件"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                kinds.forEachIndexed { i, k ->
                    PanelRow(k.title, subtitle = k.desc, leading = { FileTypeIcon(k.format.kind, size = 38.dp) }, showChevron = true) { creating = k }
                    if (i < kinds.lastIndex) Hairline(startIndent = 67.dp)
                }
            }
        }
        item(key = "convert") {
            GroupLabel(tr("转换（本地处理，不上传）"))
            Panel(Modifier.padding(horizontal = 16.dp)) {
                PanelRow(tr("图片转 PDF"), subtitle = tr("选择多张图片，按顺序生成 A4 PDF"), icon = PaperIcons.Image, iconTint = c.accent, showChevron = true) { imagePicker.launch("image/*") }
                Hairline(startIndent = 51.dp)
                PanelRow(tr("Word 转 PDF"), subtitle = "DOCX / DOC / ODT / RTF / TXT → PDF", icon = PaperIcons.FileText, iconTint = c.accent, showChevron = true) {
                    wordPicker.launch(arrayOf(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword", "application/vnd.oasis.opendocument.text",
                        "application/rtf", "text/rtf", "text/plain", "application/octet-stream",
                    ))
                }
            }
            Text(tr("提示：也可以在文件管理中长按多个文件压缩为 ZIP，或在 PDF 中合并、拆分页面。"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(horizontal = 34.dp, vertical = 10.dp))
        }
    }

    creating?.let { k ->
        NewFileSheet(k, onDismiss = { creating = null }) { name, dir, theme ->
            creating = null
            scope.launch {
                val target = s.files.uniqueFile(dir, "$name.${k.format.extensions.first()}")
                runCatching { createBlankFile(target, k.format, theme) }
                    .onSuccess { nav.openNew(target, k.format) }
                    .onFailure { toaster(ToastMessage(tr("创建失败：%s", it.message), isError = true)) }
            }
        }
    }
    busy?.let { (t, p) -> ProgressDialog(t, p) }
}

@Composable
private fun NewFileSheet(k: NewKind, onDismiss: () -> Unit, onCreate: (String, File, SlideTheme?) -> Unit) {
    val c = Paper.colors
    val repo = PaperServices.get().files
    var name by remember { mutableStateOf(k.defaultName) }
    var dir by remember { mutableStateOf(repo.defaultSaveDir()) }
    var theme by remember { mutableStateOf(BuiltInThemes.first()) }
    var picking by remember { mutableStateOf(false) }
    val err = validateFileName(name)
    PaperSheet(onDismiss = onDismiss, title = tr("新建") + (if (k.title.first().isLetter() && k.title.first().code < 128) " " else "") + k.title) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            LabeledField(tr("名称"), name, { name = it }, error = err)
            Spacer(Modifier.height(14.dp))
            Text(tr("位置"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.thumb)).background(c.surface2).clickable { picking = true }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Icon(PaperIcons.FolderFilled, null, tint = Color(0xFF4A8FE0), modifier = Modifier.size(20.dp))
                Text(repo.displayPath(dir).joinToString(" › ") { it.first }, style = PaperType.body, color = c.text, maxLines = 1, modifier = Modifier.weight(1f).padding(start = 10.dp))
                androidx.compose.material3.Icon(PaperIcons.ChevronRight, null, tint = c.faint, modifier = Modifier.size(16.dp))
            }
            if (k.format == DocFormat.PPTX) {
                Spacer(Modifier.height(14.dp))
                Text(tr("主题"), style = PaperType.caption, color = c.text3, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BuiltInThemes.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { t ->
                                val sel = t == theme
                                Box(
                                    Modifier.weight(1f).aspectRatio(16f / 9f).clip(RoundedCornerShape(Radius.thumb)).background(Color(t.background))
                                        .then(if (sel) Modifier.androidxBorder(c.accent) else Modifier.androidxBorder(c.hairline, 1))
                                        .pressable({ theme = t }),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(Modifier.size(38.dp, 5.dp).clip(RoundedCornerShape(3.dp)).background(Color(t.title)))
                                        Spacer(Modifier.height(4.dp))
                                        Box(Modifier.size(26.dp, 3.dp).clip(RoundedCornerShape(2.dp)).background(Color(t.accent)))
                                        Text(t.name, style = PaperType.caption, color = Color(t.body), modifier = Modifier.padding(top = 4.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            PaperButton(tr("创建"), { onCreate(sanitizeFileName(name), dir, if (k.format == DocFormat.PPTX) theme else null) }, fill = true, enabled = err == null && dir.canWrite())
            if (!dir.canWrite()) Text(tr("此位置不可写，请选择其他文件夹"), style = PaperType.caption, color = c.danger, modifier = Modifier.padding(top = 6.dp))
        }
    }
    if (picking) FolderPickerSheet(tr("保存位置"), dir, onDismiss = { picking = false }) { d -> picking = false; dir = d }
}

private fun Modifier.androidxBorder(color: Color, width: Int = 2): Modifier =
    this.border(width.dp, color, RoundedCornerShape(Radius.thumb))
