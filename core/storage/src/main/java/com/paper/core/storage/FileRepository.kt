package com.paper.core.storage

import com.paper.core.common.tr
import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.paper.core.common.DocFormat
import com.paper.core.common.FileKind
import com.paper.core.common.splitName
import com.paper.core.database.FavoriteEntity
import com.paper.core.database.PaperDatabase
import com.paper.core.database.RecentFileEntity
import com.paper.core.database.RecentFolderEntity
import com.paper.core.database.TrashEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class FileItem(
    val file: File,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
    val format: DocFormat,
    val childCount: Int = -1,
) {
    val path: String get() = file.absolutePath
    val kind: FileKind get() = if (isDirectory) FileKind.FOLDER else format.kind
    val parentName: String get() = file.parentFile?.name ?: ""

    companion object {
        fun of(f: File, countChildren: Boolean = false): FileItem {
            val dir = f.isDirectory
            return FileItem(
                file = f, name = f.name, isDirectory = dir,
                size = if (dir) 0 else f.length(), modified = f.lastModified(),
                format = if (dir) DocFormat.UNKNOWN else DocFormat.fromName(f.name),
                childCount = if (dir && countChildren) (f.list()?.count { !it.startsWith(".") } ?: 0) else -1,
            )
        }
    }
}

enum class Category(val label: String) {
    RECENT(tr("最近使用")), ALL(tr("全部文件")), DOCUMENTS(com.paper.core.common.zhEn("文档", "Documents")), SPREADSHEETS(com.paper.core.common.zhEn("表格", "Spreadsheets")),
    PRESENTATIONS(com.paper.core.common.zhEn("演示文稿", "Presentations")), PDF("PDF"), ARCHIVES(com.paper.core.common.zhEn("压缩包", "Archives")),
    IMAGES(com.paper.core.common.zhEn("图片", "Images")), AUDIO(tr("音频")), VIDEO(com.paper.core.common.zhEn("视频", "Videos")), DOWNLOADS(tr("下载")),
    FAVORITES(tr("收藏")), TRASH(tr("回收站"))
}

enum class ConflictPolicy { KEEP_BOTH, REPLACE, SKIP }

/** Progress callback for long operations: (bytesDone, bytesTotal, currentName). */
typealias Progress = (Long, Long, String) -> Unit

class StorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

data class StorageStats(val total: Long, val free: Long) { val used get() = total - free }

/**
 * The single entry point for touching user files. Every UI path goes through here; nothing in
 * feature modules calls java.io.File mutating APIs directly.
 */
class FileRepository(private val context: Context, private val db: PaperDatabase) {

    // ---------- Locations & permissions ----------

    val primaryRoot: File get() = Environment.getExternalStorageDirectory()

    /** Fallback workspace that is always writable without any permission. */
    val appWorkspace: File get() = (context.getExternalFilesDir("Paper") ?: File(context.filesDir, "Paper")).apply { mkdirs() }

    fun hasFullAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** The browsing root: whole shared storage with access, else the private workspace. */
    val browseRoot: File get() = if (hasFullAccess()) primaryRoot else appWorkspace

    /** Default folder for newly created documents. */
    fun defaultSaveDir(): File {
        val dir = if (hasFullAccess()) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Paper") else appWorkspace
        dir.mkdirs()
        return dir
    }

    val downloadsDir: File get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    fun stats(dir: File = browseRoot): StorageStats = runCatching {
        val s = StatFs(dir.absolutePath)
        StorageStats(s.totalBytes, s.availableBytes)
    }.getOrDefault(StorageStats(0, 0))

    /** Human-friendly path: "/storage/emulated/0/Documents" → "内部存储 › Documents". */
    fun displayPath(file: File): List<Pair<String, File>> {
        val root = browseRoot
        val out = ArrayList<Pair<String, File>>()
        var f: File? = file
        while (f != null) {
            if (f.absolutePath == root.absolutePath) { out.add((if (root == appWorkspace) tr("Paper 空间") else tr("内部存储")) to f); break }
            out.add(f.name to f)
            f = f.parentFile
        }
        if (out.lastOrNull()?.second?.absolutePath != root.absolutePath) {
            // Outside the browse root (e.g. SD card): show full path segments.
            return file.absolutePath.split('/').filter { it.isNotEmpty() }.let { parts ->
                parts.indices.map { i -> parts[i] to File("/" + parts.take(i + 1).joinToString("/")) }
            }
        }
        return out.reversed()
    }

    // ---------- Listing ----------

    suspend fun list(dir: File, showHidden: Boolean, sortBy: SortBy, ascending: Boolean, foldersFirst: Boolean = true): List<FileItem> =
        withContext(Dispatchers.IO) {
            val children = dir.listFiles() ?: throw StorageException(if (dir.exists()) tr("没有权限访问此文件夹") else tr("文件夹不存在"))
            children.asSequence()
                .filter { it.name != TRASH_DIR_NAME }
                .filter { showHidden || !it.name.startsWith(".") }
                .map { FileItem.of(it, countChildren = true) }
                .toList()
                .let { sort(it, sortBy, ascending, foldersFirst) }
        }

    fun sort(items: List<FileItem>, sortBy: SortBy, ascending: Boolean, foldersFirst: Boolean = true): List<FileItem> {
        val collator = java.text.Collator.getInstance(Locale.CHINA)
        var cmp: Comparator<FileItem> = when (sortBy) {
            SortBy.NAME -> Comparator { a, b -> naturalCompare(a.name, b.name, collator) }
            SortBy.MODIFIED -> compareBy { it.modified }
            SortBy.SIZE -> compareBy { if (it.isDirectory) it.childCount.toLong() else it.size }
            SortBy.TYPE -> compareBy<FileItem> { it.kind.ordinal }.thenBy { splitName(it.name).second.lowercase() }
        }
        if (!ascending) cmp = cmp.reversed()
        if (foldersFirst) cmp = compareBy<FileItem> { !it.isDirectory }.then(cmp)
        return items.sortedWith(cmp)
    }

    /** Finder-style natural sort: "file 2" < "file 10". */
    private fun naturalCompare(a: String, b: String, collator: java.text.Collator): Int {
        val ra = Regex("(\\d+)|(\\D+)").findAll(a).map { it.value }.toList()
        val rb = Regex("(\\d+)|(\\D+)").findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) {
                (x.trimStart('0').length - y.trimStart('0').length).takeIf { it != 0 } ?: x.trimStart('0').compareTo(y.trimStart('0'))
            } else collator.compare(x, y)
            if (c != 0) return c
        }
        return ra.size - rb.size
    }

    // ---------- Categories & search (MediaStore index, verified against disk) ----------

    suspend fun category(cat: Category, limit: Int = 2000): List<FileItem> = withContext(Dispatchers.IO) {
        when (cat) {
            Category.DOWNLOADS -> (downloadsDir.listFiles() ?: emptyArray()).filter { !it.name.startsWith(".") }.map { FileItem.of(it, true) }
                .sortedByDescending { it.modified }
            Category.ALL, Category.RECENT, Category.FAVORITES, Category.TRASH -> emptyList()
            else -> {
                val formats = when (cat) {
                    Category.DOCUMENTS -> DocFormat.entries.filter { it.kind == FileKind.WORD || it == DocFormat.TXT }
                    Category.SPREADSHEETS -> DocFormat.entries.filter { it.kind == FileKind.SPREADSHEET }
                    Category.PRESENTATIONS -> DocFormat.entries.filter { it.kind == FileKind.PRESENTATION }
                    Category.PDF -> listOf(DocFormat.PDF)
                    Category.ARCHIVES -> DocFormat.entries.filter { it.kind == FileKind.ARCHIVE && it != DocFormat.ZIP } + DocFormat.ZIP
                    Category.IMAGES -> DocFormat.entries.filter { it.kind == FileKind.IMAGE }
                    Category.AUDIO -> listOf(DocFormat.AUDIO)
                    Category.VIDEO -> listOf(DocFormat.VIDEO)
                    else -> emptyList()
                }
                val exts = formats.flatMap { it.extensions }.filter { cat != Category.DOCUMENTS || it in setOf("docx", "doc", "odt", "rtf", "txt", "md", "docm", "dotx") }
                    .filter { cat != Category.ARCHIVES || it != "apk" && it != "jar" }
                queryByExtensions(exts, limit)
            }
        }
    }

    private suspend fun queryByExtensions(exts: List<String>, limit: Int): List<FileItem> {
        if (exts.isEmpty()) return emptyList()
        val fromIndex = runCatching { mediaStoreQuery(exts.joinToString(" OR ") { "${MediaStore.Files.FileColumns.DATA} LIKE ?" }, exts.map { "%.$it" }.toTypedArray(), limit) }
            .getOrDefault(emptyList())
        if (fromIndex.isNotEmpty() || !hasFullAccess()) {
            // Also include the private workspace, which MediaStore never indexes.
            val ws = walk(appWorkspace, limit) { f -> exts.any { f.name.lowercase().endsWith(".$it") } }
            return (fromIndex + ws).distinctBy { it.path }.sortedByDescending { it.modified }
        }
        return walk(primaryRoot, limit) { f -> exts.any { f.name.lowercase().endsWith(".$it") } }.sortedByDescending { it.modified }
    }

    suspend fun search(query: String, limit: Int = 300): List<FileItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        val like = "%" + q.replace("%", "\\%").replace("_", "\\_") + "%"
        val indexed = runCatching {
            mediaStoreQuery("${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? ESCAPE '\\'", arrayOf(like), limit)
        }.getOrDefault(emptyList())
        val lower = q.lowercase()
        val walked = if (indexed.isEmpty()) walk(browseRoot, limit) { it.name.lowercase().contains(lower) } else walk(appWorkspace, 100) { it.name.lowercase().contains(lower) }
        (indexed + walked).distinctBy { it.path }.sortedWith(compareBy<FileItem> { !it.name.lowercase().startsWith(lower) }.thenByDescending { it.modified })
    }

    private suspend fun mediaStoreQuery(selection: String, args: Array<String>, limit: Int): List<FileItem> {
        val uri = MediaStore.Files.getContentUri("external")
        val out = ArrayList<FileItem>()
        context.contentResolver.query(
            uri, arrayOf(MediaStore.Files.FileColumns.DATA), selection, args,
            "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
        )?.use { c ->
            val col = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
            while (c.moveToNext() && out.size < limit) {
                coroutineContext.ensureActive()
                val p = c.getString(col) ?: continue
                if (p.contains("/.") || p.contains("/Android/data/")) continue
                val f = File(p)
                if (f.isFile) out.add(FileItem.of(f))
            }
        }
        return out
    }

    private suspend fun walk(root: File, limit: Int, match: (File) -> Boolean): List<FileItem> {
        val out = ArrayList<FileItem>()
        val stack = ArrayDeque<File>().apply { add(root) }
        while (stack.isNotEmpty() && out.size < limit) {
            coroutineContext.ensureActive()
            val dir = stack.removeLast()
            val kids = dir.listFiles() ?: continue
            for (k in kids) {
                if (k.name.startsWith(".")) continue
                if (k.isDirectory) {
                    if (k.absolutePath.endsWith("/Android/data") || k.absolutePath.endsWith("/Android/obb")) continue
                    stack.add(k)
                }
                if (match(k)) out.add(FileItem.of(k))
            }
        }
        return out
    }

    // ---------- Names ----------

    /** "报告.docx" → "报告 2.docx" (Finder-style) until free. Never overwrites. */
    fun uniqueFile(dir: File, desiredName: String): File {
        var f = File(dir, desiredName)
        if (!f.exists()) return f
        val (base, ext) = splitName(desiredName)
        val cleanBase = base.replace(Regex(" \\d+$"), "")
        var i = 2
        while (f.exists()) {
            f = File(dir, if (ext.isEmpty()) "$cleanBase $i" else "$cleanBase $i.$ext")
            i++
        }
        return f
    }

    // ---------- Mutations ----------

    suspend fun createFolder(parent: File, name: String): File = withContext(Dispatchers.IO) {
        val f = File(parent, name)
        if (f.exists()) throw StorageException(tr("已存在同名项目“%s”", name))
        if (!f.mkdirs()) throw StorageException(tr("无法创建文件夹（权限不足或存储不可用）"))
        f
    }

    suspend fun rename(file: File, newName: String): File = withContext(Dispatchers.IO) {
        val target = File(file.parentFile, newName)
        if (target.exists() && !target.absolutePath.equals(file.absolutePath, ignoreCase = false)) {
            if (!target.absolutePath.equals(file.absolutePath, ignoreCase = true)) throw StorageException(tr("已存在同名项目“%s”", newName))
        }
        if (!file.renameTo(target)) throw StorageException(tr("重命名失败"))
        db.recents().rename(file.absolutePath, target.absolutePath, newName, target.parent)
        db.favorites().rename(file.absolutePath, target.absolutePath, newName)
        scan(file, target)
        target
    }

    /** Copies files/folders into [destDir]. Returns the created items (for undo). */
    suspend fun copy(
        sources: List<File>, destDir: File, policy: ConflictPolicy = ConflictPolicy.KEEP_BOTH, progress: Progress? = null,
    ): List<File> = withContext(Dispatchers.IO) {
        val total = sources.sumOf { sizeOf(it) }
        ensureSpace(destDir, total)
        var done = 0L
        val created = ArrayList<File>()
        for (src in sources) {
            if (src.isDirectory && isInside(destDir, src)) throw StorageException(tr("不能将文件夹复制到其自身内部"))
            val target = resolveTarget(destDir, src.name, policy) ?: continue
            copyRecursive(src, target) { n, name -> done += n; progress?.invoke(done, total, name) }
            created.add(target)
        }
        scan(*created.toTypedArray())
        created
    }

    /** Moves; same-volume moves are atomic renames. Returns (from → to) pairs for undo. */
    suspend fun move(
        sources: List<File>, destDir: File, policy: ConflictPolicy = ConflictPolicy.KEEP_BOTH, progress: Progress? = null,
    ): List<Pair<File, File>> = withContext(Dispatchers.IO) {
        val moved = ArrayList<Pair<File, File>>()
        val total = sources.sumOf { sizeOf(it) }
        var done = 0L
        for (src in sources) {
            if (src.parentFile?.absolutePath == destDir.absolutePath) continue
            if (src.isDirectory && isInside(destDir, src)) throw StorageException(tr("不能将文件夹移动到其自身内部"))
            val target = resolveTarget(destDir, src.name, policy) ?: continue
            if (!src.renameTo(target)) {
                ensureSpace(destDir, sizeOf(src))
                copyRecursive(src, target) { n, name -> done += n; progress?.invoke(done, total, name) }
                if (!src.deleteRecursively()) throw StorageException(tr("已复制但无法删除原文件：%s", src.name))
            } else {
                done += sizeOf(target); progress?.invoke(done, total, src.name)
            }
            db.recents().rename(src.absolutePath, target.absolutePath, target.name, target.parent)
            db.favorites().rename(src.absolutePath, target.absolutePath, target.name)
            moved.add(src to target)
        }
        scan(*moved.flatMap { listOf(it.first, it.second) }.toTypedArray())
        moved
    }

    /** Moves items to the per-volume recycle bin. Returns trash ids (for undo / restore). */
    suspend fun moveToTrash(files: List<File>): List<Long> = withContext(Dispatchers.IO) {
        val ids = ArrayList<Long>()
        for (f in files) {
            val trashDir = trashDirFor(f)
            val stamp = System.currentTimeMillis()
            val target = File(trashDir, "${stamp}_${f.name}")
            val size = sizeOf(f)
            if (!f.renameTo(target)) {
                copyRecursive(f, target) { _, _ -> }
                if (!f.deleteRecursively()) { target.deleteRecursively(); throw StorageException(tr("无法删除：%s", f.name)) }
            }
            ids += db.trash().insert(TrashEntity(name = f.name, originalPath = f.absolutePath, trashPath = target.absolutePath, isDirectory = target.isDirectory, size = size, deletedAt = stamp))
            db.recents().delete(f.absolutePath)
            db.favorites().remove(f.absolutePath)
            scan(f)
        }
        ids
    }

    fun observeTrash() = db.trash().observe()

    /** Restores to the original location; if the name is taken, restores as "name 2". */
    suspend fun restore(id: Long): File = withContext(Dispatchers.IO) {
        val e = db.trash().get(id) ?: throw StorageException(tr("项目已不在回收站"))
        val src = File(e.trashPath)
        if (!src.exists()) { db.trash().delete(id); throw StorageException(tr("回收站中的文件已丢失")) }
        val original = File(e.originalPath)
        original.parentFile?.mkdirs()
        val target = if (original.exists()) uniqueFile(original.parentFile!!, original.name) else original
        if (!src.renameTo(target)) {
            copyRecursive(src, target) { _, _ -> }
            src.deleteRecursively()
        }
        db.trash().delete(id)
        scan(target)
        target
    }

    suspend fun deleteForever(id: Long) = withContext(Dispatchers.IO) {
        val e = db.trash().get(id) ?: return@withContext
        File(e.trashPath).deleteRecursively()
        db.trash().delete(id)
    }

    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        db.trash().all().forEach { File(it.trashPath).deleteRecursively(); db.trash().delete(it.id) }
    }

    suspend fun purgeTrashOlderThan(days: Int) = withContext(Dispatchers.IO) {
        val before = System.currentTimeMillis() - days * 86_400_000L
        db.trash().olderThan(before).forEach { File(it.trashPath).deleteRecursively(); db.trash().delete(it.id) }
    }

    // ---------- Favorites / recents ----------

    fun observeFavorites() = db.favorites().observe()
    fun observeFavoritePaths(): Flow<List<String>> = db.favorites().observePaths()
    suspend fun setFavorite(file: File, favorite: Boolean) {
        if (favorite) db.favorites().add(FavoriteEntity(file.absolutePath, file.name, file.isDirectory, System.currentTimeMillis()))
        else db.favorites().remove(file.absolutePath)
    }

    fun observeRecents() = db.recents().observe()
    suspend fun recordOpened(file: File) {
        db.recents().upsert(
            RecentFileEntity(file.absolutePath, file.name, file.absolutePath, null, DocFormat.fromName(file.name).name, file.parent, file.length(), System.currentTimeMillis()),
        )
    }
    /** External documents are remembered by their source URI; [workingPath] lets "recent" reopen the session. */
    suspend fun recordOpenedExternal(uri: String, name: String, size: Long, workingPath: String? = null) {
        db.recents().upsert(RecentFileEntity(uri, name, workingPath, uri, DocFormat.fromName(name).name, null, size, System.currentTimeMillis()))
    }
    suspend fun removeRecent(key: String) = db.recents().delete(key)
    suspend fun clearRecents() = db.recents().clear()

    fun observeRecentFolders() = db.recentFolders().observe()
    suspend fun recordFolder(dir: File) {
        if (dir.absolutePath == browseRoot.absolutePath) return
        db.recentFolders().upsert(RecentFolderEntity(dir.absolutePath, dir.name, System.currentTimeMillis()))
    }

    // ---------- Helpers ----------

    fun sizeOf(f: File): Long = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()

    fun ensureSpace(dir: File, needed: Long) {
        val free = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (needed > free - 8L * 1024 * 1024) throw StorageException(tr("存储空间不足：需要 %s，可用 %s", com.paper.core.common.Fmt.size(needed), com.paper.core.common.Fmt.size(free)))
    }

    private fun isInside(child: File, parent: File): Boolean {
        val c = child.canonicalPath; val p = parent.canonicalPath
        return c == p || c.startsWith("$p/")
    }

    private fun resolveTarget(destDir: File, name: String, policy: ConflictPolicy): File? {
        val t = File(destDir, name)
        if (!t.exists()) return t
        return when (policy) {
            ConflictPolicy.KEEP_BOTH -> uniqueFile(destDir, name)
            ConflictPolicy.SKIP -> null
            ConflictPolicy.REPLACE -> { t.deleteRecursively(); t }
        }
    }

    private suspend fun copyRecursive(src: File, dst: File, onBytes: (Long, String) -> Unit) {
        coroutineContext.ensureActive()
        if (src.isDirectory) {
            if (!dst.exists() && !dst.mkdirs()) throw StorageException(tr("无法创建文件夹：%s", dst.name))
            src.listFiles()?.forEach { copyRecursive(it, File(dst, it.name), onBytes) }
        } else {
            val tmp = File(dst.parentFile, ".${dst.name}.paper-part")
            try {
                FileInputStream(src).use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            onBytes(n.toLong(), src.name)
                        }
                        out.fd.sync()
                    }
                }
                if (!tmp.renameTo(dst)) throw StorageException(tr("无法写入：%s", dst.name))
                dst.setLastModified(src.lastModified())
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
        }
    }

    private fun trashDirFor(f: File): File {
        val path = f.absolutePath
        val roots = context.getExternalFilesDirs(null).filterNotNull().map { File(it.absolutePath.substringBefore("/Android/data/")) }
        val volumeRoot = roots.firstOrNull { path.startsWith(it.absolutePath + "/") }
        val dir = when {
            path.startsWith(appWorkspace.absolutePath) || volumeRoot == null || !hasFullAccess() -> File(context.getExternalFilesDir(null) ?: context.filesDir, TRASH_DIR_NAME)
            else -> File(volumeRoot, TRASH_DIR_NAME)
        }
        dir.mkdirs()
        runCatching { File(dir, ".nomedia").createNewFile() }
        return dir
    }

    /** Keep MediaStore in sync so other apps (and our category views) see changes. */
    fun scan(vararg files: File) {
        val paths = files.map { it.absolutePath }.toTypedArray()
        if (paths.isEmpty()) return
        runCatching { MediaScannerConnection.scanFile(context, paths, null, null) }
    }

    companion object {
        const val TRASH_DIR_NAME = ".PaperTrash"
        @Suppress("unused") private val unusedCv = ContentValues::class
    }
}
