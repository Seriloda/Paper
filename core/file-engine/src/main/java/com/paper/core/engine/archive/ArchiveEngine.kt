package com.paper.core.engine.archive

import com.paper.core.common.tr
import com.paper.core.common.DocFormat
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.EncryptionMethod
import net.sf.sevenzipjbinding.ArchiveFormat
import net.sf.sevenzipjbinding.ExtractAskMode
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.IArchiveExtractCallback
import net.sf.sevenzipjbinding.IArchiveOpenCallback
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.IInArchive
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.Date

data class ArchiveEntry(
    val path: String,          // normalised, '/'-separated, no leading slash
    val isDirectory: Boolean,
    val size: Long,            // uncompressed; -1 unknown
    val packedSize: Long,
    val modified: Long,
    val encrypted: Boolean,
    val index: Int,            // engine-specific index
) {
    /** A path that climbs out of the target folder ("../x"): never extracted, listed apart so it cannot pose as a folder. */
    val unsafe get() = path.split('/').any { it == ".." }
    val name get() = if (unsafe) path.trimEnd('/') else path.trimEnd('/').substringAfterLast('/')
    val parent get() = if (unsafe) "" else path.trimEnd('/').substringBeforeLast('/', "")
}

data class ArchiveInfo(
    val format: DocFormat,
    val entries: List<ArchiveEntry>,
    val encrypted: Boolean,
    val canModify: Boolean,    // add/delete entries supported (ZIP only)
    val note: String? = null,
)

class ArchivePasswordException(msg: String) : Exception(msg)
class ArchiveSecurityException(msg: String) : Exception(msg)
class ArchiveCancelled : Exception(tr("已取消"))

/** Safety limits applied to every extraction. */
data class ExtractLimits(
    val maxTotalBytes: Long = 8L * 1024 * 1024 * 1024,   // 8 GB
    val maxEntries: Int = 200_000,
    val maxRatio: Long = 200,                             // uncompressed / compressed
    val maxDepth: Int = 64,
)

data class ExtractResult(val extracted: Int, val skipped: List<String>, val files: List<File>)

/** Overwrite policy for existing files in the destination. */
enum class Collision { RENAME, SKIP, OVERWRITE }

class Cancel { @Volatile var cancelled = false; fun check() { if (cancelled) throw ArchiveCancelled() } }

/**
 * Archive engine. ZIP via zip4j (read/write, AES/ZipCrypto, GBK name fallback);
 * TAR/GZ/BZ2/XZ via Commons Compress; RAR/RAR5/7Z via 7-Zip-JBinding (extract only —
 * creating RAR is not permitted by the unRAR licence).
 */
object ArchiveEngine {

    private var sevenZipReady: Boolean? = null
    private fun ensureSevenZip(): Boolean {
        sevenZipReady?.let { return it }
        val ok = runCatching { SevenZip.initSevenZipFromPlatformJAR(); true }.getOrElse { false }
        sevenZipReady = ok
        return ok
    }

    fun list(file: File, format: DocFormat, password: String? = null): ArchiveInfo = when (format) {
        DocFormat.ZIP -> listZip(file)
        DocFormat.TAR, DocFormat.TAR_GZ, DocFormat.TAR_BZ2, DocFormat.TAR_XZ -> listTar(file, format)
        DocFormat.GZ, DocFormat.BZ2, DocFormat.XZ -> listSingle(file, format)
        DocFormat.RAR, DocFormat.SEVEN_Z -> listSeven(file, format, password)
        else -> error(tr("不支持的压缩格式"))
    }

    // ---------------- ZIP ----------------

    private fun zip(file: File, password: String? = null): ZipFile {
        val z = if (password != null) ZipFile(file, password.toCharArray()) else ZipFile(file)
        z.charset = detectZipCharset(file)
        return z
    }

    /** Old Chinese Windows zips store GBK names without the UTF-8 flag; detect and decode them correctly. */
    private fun detectZipCharset(file: File): Charset {
        val raw = runCatching { ZipFile(file).apply { charset = Charsets.ISO_8859_1 }.fileHeaders }.getOrNull() ?: return Charsets.UTF_8
        val anyNonUtf8 = raw.any { h ->
            if (h.isFileNameUTF8Encoded) return@any false
            val bytes = h.fileName.toByteArray(Charsets.ISO_8859_1)
            bytes.any { it < 0 } && !isValidUtf8(bytes)
        }
        return if (anyNonUtf8) Charset.forName("GBK") else Charsets.UTF_8
    }

    private fun isValidUtf8(b: ByteArray): Boolean {
        var i = 0
        while (i < b.size) {
            val c = b[i].toInt() and 0xFF
            val n = when { c < 0x80 -> 0; c shr 5 == 0x6 -> 1; c shr 4 == 0xE -> 2; c shr 3 == 0x1E -> 3; else -> return false }
            for (k in 1..n) { if (i + k >= b.size || (b[i + k].toInt() and 0xC0) != 0x80) return false }
            i += n + 1
        }
        return true
    }

    private fun listZip(file: File): ArchiveInfo {
        val z = zip(file)
        val headers: List<FileHeader> = z.fileHeaders
        val entries = headers.mapIndexed { i, h ->
            ArchiveEntry(normalise(h.fileName), h.isDirectory, h.uncompressedSize, h.compressedSize, h.lastModifiedTimeEpoch, h.isEncrypted, i)
        }
        val enc = headers.any { it.isEncrypted }
        val split = runCatching { z.isSplitArchive }.getOrDefault(false)
        return ArchiveInfo(DocFormat.ZIP, withImplicitDirs(entries), enc, !split, if (split) tr("分卷 ZIP：仅支持解压") else null)
    }

    /** Adds files/folders into an existing (or new) ZIP. */
    fun zipAdd(target: File, sources: List<File>, inFolder: String = "", password: String? = null, level: CompressionLevel = CompressionLevel.NORMAL, cancel: Cancel = Cancel(), onProgress: (Float) -> Unit = {}) {
        val z = if (password != null) ZipFile(target, password.toCharArray()) else ZipFile(target)
        z.charset = if (target.exists()) detectZipCharset(target) else Charsets.UTF_8
        val params = ZipParameters().apply {
            compressionLevel = level
            if (inFolder.isNotEmpty()) rootFolderNameInZip = inFolder.trim('/')
            if (password != null) { isEncryptFiles = true; encryptionMethod = EncryptionMethod.AES; aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256 }
        }
        val total = sources.sumOf { walkSize(it) }.coerceAtLeast(1)
        var done = 0L
        z.isRunInThread = false
        for (s in sources) {
            cancel.check()
            if (s.isDirectory) z.addFolder(s, params) else z.addFile(s, params)
            done += walkSize(s)
            onProgress(done.toFloat() / total)
        }
    }

    /** Creates a new ZIP from [sources] atomically (written to a temp file then renamed). */
    fun createZip(target: File, sources: List<File>, password: String? = null, cancel: Cancel = Cancel(), onProgress: (Float) -> Unit = {}) {
        require(!target.exists()) { tr("目标文件已存在") }
        val tmp = File(target.parentFile, ".${target.name}.paper-part")
        tmp.delete()
        try {
            zipAdd(tmp, sources, "", password, CompressionLevel.NORMAL, cancel, onProgress)
            if (!tmp.renameTo(target)) { tmp.copyTo(target); tmp.delete() }
        } catch (e: Throwable) { tmp.delete(); throw e }
    }

    /** Removes entries (files or whole folders) from a ZIP. */
    fun zipDelete(target: File, paths: List<String>) {
        val z = zip(target)
        val headers = z.fileHeaders.toList()
        val names = headers.filter { h -> val n = normalise(h.fileName); paths.any { p -> n == p || n.startsWith(p.trimEnd('/') + "/") } }.map { it.fileName }
        if (names.isNotEmpty()) z.removeFiles(names)
    }

    // ---------------- TAR family ----------------

    private fun tarStream(file: File, format: DocFormat): InputStream {
        val base = BufferedInputStream(FileInputStream(file), 64 * 1024)
        return when (format) {
            DocFormat.TAR_GZ, DocFormat.GZ -> GzipCompressorInputStream(base, true)
            DocFormat.TAR_BZ2, DocFormat.BZ2 -> BZip2CompressorInputStream(base, true)
            DocFormat.TAR_XZ, DocFormat.XZ -> XZCompressorInputStream(base)
            else -> base
        }
    }

    private fun listTar(file: File, format: DocFormat): ArchiveInfo {
        val out = ArrayList<ArchiveEntry>()
        TarArchiveInputStream(tarStream(file, format), "UTF-8").use { t ->
            var e: TarArchiveEntry? = t.nextEntry
            var i = 0
            while (e != null) {
                if (!e.isSymbolicLink && !e.isLink) out += ArchiveEntry(normalise(e.name), e.isDirectory, e.size, -1, e.modTime?.time ?: 0, false, i)
                i++
                if (i > 500_000) throw ArchiveSecurityException(tr("条目过多"))
                e = t.nextEntry
            }
        }
        return ArchiveInfo(format, withImplicitDirs(out), false, false, tr("TAR 系列格式：支持浏览与解压"))
    }

    private fun listSingle(file: File, format: DocFormat): ArchiveInfo {
        val inner = file.name.substringBeforeLast('.').ifEmpty { "data" }
        return ArchiveInfo(format, listOf(ArchiveEntry(inner, false, -1, file.length(), file.lastModified(), false, 0)), false, false, tr("单文件压缩格式"))
    }

    // ---------------- RAR / 7Z ----------------

    private class Pw(private val pw: String?) : IArchiveOpenCallback, ICryptoGetTextPassword {
        override fun setTotal(files: Long?, bytes: Long?) {}
        override fun setCompleted(files: Long?, bytes: Long?) {}
        override fun cryptoGetTextPassword(): String = pw ?: throw SevenZipException("password required")
    }

    private fun <T> withSeven(file: File, format: DocFormat, password: String?, block: (IInArchive) -> T): T {
        if (!ensureSevenZip()) error(tr("此设备的处理器架构不受 RAR/7Z 解压库支持"))
        val raf = RandomAccessFile(file, "r")
        try {
            val formats = when (format) { DocFormat.RAR -> listOf(ArchiveFormat.RAR5, ArchiveFormat.RAR); else -> listOf(ArchiveFormat.SEVEN_ZIP) }
            var last: Throwable? = null
            for (f in formats + listOf<ArchiveFormat?>(null)) {
                val arc = try { if (f == null) SevenZip.openInArchive(null, RandomAccessFileInStream(raf), Pw(password)) else SevenZip.openInArchive(f, RandomAccessFileInStream(raf), Pw(password)) }
                catch (e: Throwable) { last = e; null }
                if (arc != null) return try { block(arc) } finally { runCatching { arc.close() } }
            }
            val msg = last?.message.orEmpty()
            if (password == null && (msg.contains("password", true) || msg.contains("encrypt", true))) throw ArchivePasswordException(tr("此压缩包的文件名已加密，请输入密码"))
            if (password != null) throw ArchivePasswordException(tr("密码不正确或文件已损坏"))
            throw IllegalStateException(tr("无法打开压缩包：文件可能已损坏或为不支持的变体"))
        } finally { runCatching { raf.close() } }
    }

    private fun listSeven(file: File, format: DocFormat, password: String?): ArchiveInfo = withSeven(file, format, password) { arc ->
        val n = arc.numberOfItems
        val out = ArrayList<ArchiveEntry>(n)
        var enc = false
        for (i in 0 until n) {
            val path = (arc.getProperty(i, PropID.PATH) as? String) ?: "item$i"
            val dir = arc.getProperty(i, PropID.IS_FOLDER) as? Boolean ?: false
            val size = (arc.getProperty(i, PropID.SIZE) as? Long) ?: -1L
            val packed = (arc.getProperty(i, PropID.PACKED_SIZE) as? Long) ?: -1L
            val time = (arc.getProperty(i, PropID.LAST_MODIFICATION_TIME) as? Date)?.time ?: 0L
            val e = arc.getProperty(i, PropID.ENCRYPTED) as? Boolean ?: false
            enc = enc || e
            out += ArchiveEntry(normalise(path.replace('\\', '/')), dir, size, packed, time, e, i)
        }
        val label = runCatching { arc.archiveFormat.methodName }.getOrDefault(format.label)
        ArchiveInfo(format, withImplicitDirs(out), enc, false, tr("%s：支持浏览与解压（不支持创建/修改）", label))
    }

    // ---------------- extraction ----------------

    /**
     * Extracts [selection] (entry paths; empty = everything) into [dest], applying path-traversal,
     * zip-bomb, entry-count, depth and free-space checks. [stripPrefix] removes a leading folder
     * so extracting "a/b/" from a sub-view yields "b/…".
     */
    fun extract(
        file: File, info: ArchiveInfo, selection: Set<String>, dest: File, password: String?,
        collision: Collision = Collision.RENAME, stripPrefix: String = "", limits: ExtractLimits = ExtractLimits(),
        cancel: Cancel = Cancel(), onProgress: (done: Long, total: Long, name: String) -> Unit = { _, _, _ -> },
    ): ExtractResult {
        val wanted = info.entries.filter { e -> !e.isDirectory && (selection.isEmpty() || selection.any { s -> e.path == s || e.path.startsWith(s.trimEnd('/') + "/") }) }
        if (wanted.size > limits.maxEntries) throw ArchiveSecurityException(tr("条目数（%s）超过安全上限", wanted.size))
        val total = wanted.sumOf { it.size.coerceAtLeast(0) }
        if (total > limits.maxTotalBytes) throw ArchiveSecurityException(tr("解压后总大小超过安全上限（可能是压缩炸弹）"))
        val packed = file.length().coerceAtLeast(1)
        if (total / packed > limits.maxRatio && total > 512L * 1024 * 1024) throw ArchiveSecurityException(tr("压缩比异常（%s:1），已阻止以防压缩炸弹", total / packed))
        dest.mkdirs()
        val free = dest.usableSpace
        if (free in 1 until total + 64L * 1024 * 1024) throw ArchiveSecurityException(tr("存储空间不足：需要 %s MB，可用 %s MB", total / 1048576, free / 1048576))
        val destCanon = dest.canonicalFile
        val skipped = ArrayList<String>()
        val written = ArrayList<File>()
        val counter = longArrayOf(0)

        fun target(e: ArchiveEntry): File? {
            var rel = e.path
            if (stripPrefix.isNotEmpty()) rel = rel.removePrefix(stripPrefix.trimEnd('/') + "/")
            if (rel.split('/').size > limits.maxDepth) { skipped += tr("%s（目录层级过深）", e.path); return null }
            val f = File(destCanon, rel).canonicalFile
            if (!f.path.startsWith(destCanon.path + File.separator)) { skipped += tr("%s（路径越界，已阻止）", e.path); return null }
            if (f.exists()) when (collision) {
                Collision.SKIP -> { skipped += tr("%s（已存在）", e.path); return null }
                Collision.RENAME -> return uniqueFile(f)
                Collision.OVERWRITE -> {}
            }
            return f
        }

        /** Streams into a temp sibling and renames: a cancelled/failed entry never leaves a half file. */
        fun sink(f: File, copy: (OutputStream) -> Unit) {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, ".${f.name}.paper-part")
            try {
                CountingOut(FileOutputStream(tmp), counter, limits.maxTotalBytes, cancel) { onProgress(counter[0], total, f.name) }.use(copy)
                if (f.exists()) f.delete()
                if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
                written += f
            } catch (t: Throwable) { tmp.delete(); throw t }
        }

        when (info.format) {
            DocFormat.ZIP -> {
                val z = zip(file, password)
                val headers = z.fileHeaders
                for (e in wanted) {
                    cancel.check()
                    val h = headers[e.index]
                    val f = target(e) ?: continue
                    try {
                        sink(f) { out -> z.getInputStream(h).use { it.copyTo(out, 64 * 1024) } }
                        if (e.modified > 0) f.setLastModified(e.modified)
                    } catch (ex: net.lingala.zip4j.exception.ZipException) {
                        if (ex.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD || (h.isEncrypted && password == null))
                            throw ArchivePasswordException(if (password == null) tr("此文件已加密，请输入密码") else tr("密码不正确"))
                        throw ex
                    }
                }
            }
            DocFormat.TAR, DocFormat.TAR_GZ, DocFormat.TAR_BZ2, DocFormat.TAR_XZ -> {
                val wantedSet = wanted.associateBy { it.index }
                TarArchiveInputStream(tarStream(file, info.format), "UTF-8").use { t ->
                    var te = t.nextEntry; var i = 0
                    while (te != null) {
                        cancel.check()
                        val e = wantedSet[i]
                        if (e != null && !te.isDirectory) target(e)?.let { f -> sink(f) { out -> t.copyTo(out, 64 * 1024) }; f.setLastModified(e.modified) }
                        i++; te = t.nextEntry
                    }
                }
            }
            DocFormat.GZ, DocFormat.BZ2, DocFormat.XZ -> {
                val e = info.entries.first()
                target(e)?.let { f -> sink(f) { out -> tarStream(file, info.format).use { it.copyTo(out, 64 * 1024) } } }
            }
            DocFormat.RAR, DocFormat.SEVEN_Z -> withSeven(file, info.format, password) { arc ->
                val targets = HashMap<Int, File>()
                for (e in wanted) target(e)?.let { targets[e.index] = it }
                if (targets.isNotEmpty()) {
                    var failure: Throwable? = null
                    val mtimes = wanted.associate { it.index to it.modified }
                    val cb = SevenCallback(targets, password, cancel, counter, limits.maxTotalBytes, { f -> written += f }) { name -> onProgress(counter[0], total, name) }
                    try { arc.extract(targets.keys.sorted().toIntArray(), false, cb) } catch (t: Throwable) { failure = t }
                    cb.closeCurrent()
                    if (cancel.cancelled) { cb.cleanupPartial(); throw ArchiveCancelled() }
                    cb.error?.let { throw it }
                    // Keep the archived modification times, as the ZIP and TAR paths do.
                    for ((idx, f) in targets) mtimes[idx]?.takeIf { it > 0 && f.exists() }?.let { f.setLastModified(it) }
                    failure?.let { throw (if (it is SevenZipException && password == null && wanted.any { w -> w.encrypted }) ArchivePasswordException(tr("此文件已加密，请输入密码")) else it) }
                }
            }
            else -> error(tr("不支持的格式"))
        }
        return ExtractResult(written.size, skipped, written)
    }

    private class SevenCallback(
        val targets: Map<Int, File>, val password: String?, val cancel: Cancel, val counter: LongArray, val max: Long,
        val onWritten: (File) -> Unit, val onProgress: (String) -> Unit,
    ) : IArchiveExtractCallback, ICryptoGetTextPassword {
        var current: FileOutputStream? = null
        var currentTmp: File? = null
        var currentFile: File? = null
        var error: Throwable? = null

        override fun cryptoGetTextPassword(): String = password ?: throw SevenZipException("password required")
        override fun setTotal(total: Long) {}
        override fun setCompleted(complete: Long) { if (cancel.cancelled) throw SevenZipException("cancelled") }

        override fun getStream(index: Int, mode: ExtractAskMode): ISequentialOutStream? {
            if (mode != ExtractAskMode.EXTRACT) return null
            val f = targets[index] ?: return null
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, ".${f.name}.paper-part")
            val out = FileOutputStream(tmp)
            current = out; currentTmp = tmp; currentFile = f
            onProgress(f.name)
            return ISequentialOutStream { data ->
                if (cancel.cancelled) throw SevenZipException("cancelled")
                counter[0] += data.size
                if (counter[0] > max) { error = ArchiveSecurityException(tr("解压数据超过安全上限，已中止")); throw SevenZipException("limit") }
                out.write(data)
                data.size
            }
        }

        override fun prepareOperation(mode: ExtractAskMode) {}

        override fun setOperationResult(result: ExtractOperationResult) {
            val ok = result == ExtractOperationResult.OK
            closeCurrent()
            val tmp = currentTmp; val f = currentFile
            if (tmp != null && f != null) {
                if (ok) { if (f.exists()) f.delete(); if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }; onWritten(f) }
                else {
                    tmp.delete()
                    if (error == null) error = when (result) {
                        ExtractOperationResult.WRONG_PASSWORD -> ArchivePasswordException(if (password == null) tr("此文件已加密，请输入密码") else tr("密码不正确"))
                        ExtractOperationResult.CRCERROR, ExtractOperationResult.DATAERROR -> if (password != null) ArchivePasswordException(tr("密码不正确或数据损坏")) else IllegalStateException(tr("数据校验失败：%s 可能已损坏", f.name))
                        else -> IllegalStateException(tr("解压失败：%s（%s）", f.name, result))
                    }
                }
            }
            currentTmp = null; currentFile = null
        }

        fun closeCurrent() { runCatching { current?.close() }; current = null }
        fun cleanupPartial() { currentTmp?.delete() }
    }

    private class CountingOut(val out: OutputStream, val counter: LongArray, val max: Long, val cancel: Cancel, val tick: () -> Unit) : OutputStream() {
        private var since = 0L
        override fun write(b: Int) { write(byteArrayOf(b.toByte()), 0, 1) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            cancel.check()
            counter[0] += len
            if (counter[0] > max) throw ArchiveSecurityException(tr("解压数据超过安全上限，已中止"))
            out.write(b, off, len)
            since += len
            if (since > 256 * 1024) { since = 0; tick() }
        }
        override fun flush() = out.flush()
        override fun close() { runCatching { out.flush(); (out as? FileOutputStream)?.fd?.sync() }; out.close(); tick() }
    }

    /** Extracts a single entry to a cache file for preview / open-in-editor. */
    fun extractOne(file: File, info: ArchiveInfo, entry: ArchiveEntry, cacheDir: File, password: String?, cancel: Cancel = Cancel()): File {
        val dir = File(cacheDir, "archive-preview/${(file.absolutePath + entry.path).hashCode().toUInt()}")
        dir.deleteRecursively(); dir.mkdirs()
        val r = extract(file, info, setOf(entry.path), dir, password, Collision.OVERWRITE, entry.parent, cancel = cancel)
        return r.files.firstOrNull() ?: error(r.skipped.firstOrNull() ?: tr("无法解压该文件"))
    }

    // ---------------- helpers ----------------

    fun normalise(p: String): String {
        var s = p.replace('\\', '/')
        while (s.startsWith("/")) s = s.substring(1)
        if (s.length > 1 && s[1] == ':') s = s.substring(2).trimStart('/')
        return s
    }

    /** Adds directory entries for paths whose parent folders are not listed explicitly. */
    private fun withImplicitDirs(entries: List<ArchiveEntry>): List<ArchiveEntry> {
        val have = entries.filter { it.isDirectory }.map { it.path.trimEnd('/') }.toMutableSet()
        val extra = ArrayList<ArchiveEntry>()
        for (e in entries) {
            if (e.unsafe) continue
            var parent = e.parent
            while (parent.isNotEmpty() && have.add(parent)) {
                extra += ArchiveEntry(parent, true, 0, 0, 0, false, -1)
                parent = parent.substringBeforeLast('/', "")
            }
        }
        return entries.map { if (it.isDirectory) it.copy(path = it.path.trimEnd('/')) else it } + extra
    }

    /** Children of [folder] ("" = root) for the browser UI. */
    fun children(info: ArchiveInfo, folder: String): List<ArchiveEntry> =
        info.entries.filter { it.parent == folder && it.path.isNotEmpty() && !(it.unsafe && it.isDirectory) }.distinctBy { it.path }
            .sortedWith(compareBy<ArchiveEntry>({ !it.isDirectory }, { it.name.lowercase() }))

    fun folderSize(info: ArchiveInfo, folder: String): Long = info.entries.filter { !it.isDirectory && it.path.startsWith("$folder/") }.sumOf { it.size.coerceAtLeast(0) }

    private fun walkSize(f: File): Long = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()

    private fun uniqueFile(f: File): File {
        val base = f.nameWithoutExtension; val ext = f.extension.let { if (it.isEmpty()) "" else ".$it" }
        var i = 2
        var c = f
        while (c.exists()) { c = File(f.parentFile, "$base $i$ext"); i++ }
        return c
    }
}
