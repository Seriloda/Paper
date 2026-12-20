package com.paper.core.storage

import com.paper.core.common.tr
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.paper.core.common.sanitizeFileName
import com.paper.core.database.ExternalSessionEntity
import com.paper.core.database.PaperDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Where an externally opened document came from — decides whether "save" may write back. */
enum class SourceOrigin(val label: String, val canWriteBack: Boolean) {
    LOCAL_FILE(tr("本地文件"), true),
    SAF_DOCUMENT(tr("系统文件授权（可写）"), true),
    PROVIDER_WRITABLE(tr("来源应用允许写回"), true),
    READ_ONLY(tr("只读来源"), false),
    TEMP_CACHE(tr("来源应用的临时文件"), false),
}

/** A document opened from a content:// (or file://) URI and edited through a working copy. */
data class ExternalDocument(
    val sessionId: String,
    val sourceUri: Uri,
    val displayName: String,
    val mime: String?,
    val size: Long,
    val origin: SourceOrigin,
    val workingFile: File,
    val restoredUnsavedEdits: Boolean,
) {
    val originExplanation: String
        get() = when (origin) {
            SourceOrigin.TEMP_CACHE -> tr("此文件来自其他应用（如微信、QQ、邮件）的临时缓存。Paper 不会、也无法修改对方应用中的原始附件；保存时请选择“另存为”。")
            SourceOrigin.READ_ONLY -> tr("来源应用只授予了读取权限，修改需要另存为新文件。")
            SourceOrigin.SAF_DOCUMENT, SourceOrigin.PROVIDER_WRITABLE -> tr("来源允许写回，保存会直接更新原文件。")
            SourceOrigin.LOCAL_FILE -> tr("本地文件，保存会直接更新原文件。")
        }
}

class ExternalFileManager(private val context: Context, private val db: PaperDatabase) {

    private val root: File get() = File(context.filesDir, "external").apply { mkdirs() }

    private val tempAuthorities = listOf(
        "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim", "com.tencent.wework", "com.alibaba.android.rimet",
        "com.ss.android.lark", "com.google.android.gm", "com.android.email", "com.netease.mail", "com.tencent.androidqqmail",
        "org.telegram", "com.whatsapp", "com.android.bluetooth", "com.android.mms",
    )

    fun queryName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    fun querySize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        }
    }.getOrNull() ?: -1L

    fun classify(uri: Uri, intentFlags: Int): SourceOrigin {
        if (uri.scheme == "file") {
            val f = File(uri.path ?: return SourceOrigin.READ_ONLY)
            return if (f.canWrite()) SourceOrigin.LOCAL_FILE else SourceOrigin.READ_ONLY
        }
        val auth = uri.authority.orEmpty()
        if (tempAuthorities.any { auth.startsWith(it) }) return SourceOrigin.TEMP_CACHE
        if (runCatching { DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)) {
            val flags = runCatching {
                context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getInt(0) else 0
                } ?: 0
            }.getOrDefault(0)
            val writeGranted = context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
            return if ((flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0 && writeGranted) SourceOrigin.SAF_DOCUMENT else SourceOrigin.READ_ONLY
        }
        val writeFlag = (intentFlags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0 ||
            context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (!writeFlag) return SourceOrigin.READ_ONLY
        // Probe without truncating: "rw" open must succeed.
        val ok = runCatching { context.contentResolver.openFileDescriptor(uri, "rw")?.use { true } ?: false }.getOrDefault(false)
        return if (ok) SourceOrigin.PROVIDER_WRITABLE else SourceOrigin.READ_ONLY
    }

    private fun sessionIdFor(uri: Uri): String {
        val md = MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray())
        return md.take(10).joinToString("") { "%02x".format(it) }
    }

    /**
     * Copies the URI content into a private working copy (streamed, cancellable) and records a
     * session so edits survive process death. If an earlier session of the same URI has unsaved
     * edits, that working copy is reused instead of being overwritten.
     */
    suspend fun open(uri: Uri, intentFlags: Int, mimeHint: String?, progress: Progress? = null): ExternalDocument = withContext(Dispatchers.IO) {
        val name = sanitizeFileName(queryName(uri) ?: tr("未命名文件"))
        val size = querySize(uri)
        val origin = classify(uri, intentFlags)
        val id = sessionIdFor(uri)
        val existing = db.externalSessions().get(id)
        if (existing != null && existing.modifiedAt > existing.savedAt && File(existing.workingPath).exists()) {
            return@withContext ExternalDocument(id, uri, existing.displayName, existing.mime ?: mimeHint, File(existing.workingPath).length(), origin, File(existing.workingPath), true)
        }
        val dir = File(root, id).apply { deleteRecursively(); mkdirs() }
        val work = File(dir, name)
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: SecurityException) {
            throw StorageException(tr("没有读取此文件的权限（来源应用的临时授权可能已失效），请从原应用重新打开。"), e)
        } catch (e: FileNotFoundException) {
            throw StorageException(tr("文件不存在或链接已失效。"), e)
        } ?: throw StorageException(tr("无法读取文件。"))
        input.use { ins ->
            FileOutputStream(work).use { out ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    progress?.invoke(done, size, name)
                }
            }
        }
        val mime = mimeHint ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val now = System.currentTimeMillis()
        db.externalSessions().upsert(ExternalSessionEntity(id, uri.toString(), name, work.absolutePath, mime, origin.name, now, 0, 0))
        ExternalDocument(id, uri, name, mime, work.length(), origin, work, false)
    }

    suspend fun session(id: String) = db.externalSessions().get(id)
    suspend fun findByWorkingPath(path: String) = db.externalSessions().all().firstOrNull { it.workingPath == path }

    suspend fun markModified(sessionId: String) = db.externalSessions().markModified(sessionId, System.currentTimeMillis())

    /** Writes the working copy back to the source URI. Throws if the source refuses. */
    suspend fun writeBack(sessionId: String) = withContext(Dispatchers.IO) {
        val s = db.externalSessions().get(sessionId) ?: throw StorageException(tr("会话已失效，请另存为。"))
        val origin = runCatching { SourceOrigin.valueOf(s.origin) }.getOrDefault(SourceOrigin.READ_ONLY)
        if (!origin.canWriteBack) throw StorageException(tr("来源不允许写回，请另存为。"))
        val uri = Uri.parse(s.sourceUri)
        try {
            if (uri.scheme == "file") {
                AtomicFiles.copyAtomically(File(s.workingPath), File(uri.path!!))
            } else {
                (context.contentResolver.openOutputStream(uri, "wt") ?: throw StorageException(tr("无法写入原文件")))
                    .use { out -> FileInputStream(s.workingPath).use { it.copyTo(out, 256 * 1024) } }
            }
        } catch (e: SecurityException) {
            throw StorageException(tr("写入权限已失效（可能是应用被系统回收后临时授权过期），请另存为。"), e)
        }
        db.externalSessions().markSaved(sessionId, System.currentTimeMillis())
    }

    /** Copies the working copy to a user-chosen SAF destination (Save As). */
    suspend fun saveAsUri(source: File, target: Uri) = withContext(Dispatchers.IO) {
        (context.contentResolver.openOutputStream(target, "wt") ?: throw StorageException(tr("无法写入目标位置")))
            .use { out -> FileInputStream(source).use { it.copyTo(out, 256 * 1024) } }
    }

    suspend fun markSaved(sessionId: String) = db.externalSessions().markSaved(sessionId, System.currentTimeMillis())

    suspend fun unsavedSessions() = db.externalSessions().unsaved().filter { File(it.workingPath).exists() }

    suspend fun discard(sessionId: String) = withContext(Dispatchers.IO) {
        db.externalSessions().get(sessionId)?.let { File(it.workingPath).parentFile?.deleteRecursively() }
        db.externalSessions().delete(sessionId)
    }

    /** Remove saved/old working copies (older than 3 days and with no unsaved edits). */
    suspend fun cleanup() = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - 3 * 86_400_000L
        db.externalSessions().all().filter { it.modifiedAt <= it.savedAt && it.openedAt < cutoff }.forEach {
            File(it.workingPath).parentFile?.deleteRecursively(); db.externalSessions().delete(it.id)
        }
    }
}

/** Crash-safe writes: write a sibling temp file, fsync, then atomically rename over the target. */
object AtomicFiles {
    fun write(target: File, block: (FileOutputStream) -> Unit) {
        val dir = target.absoluteFile.parentFile ?: throw StorageException(tr("无效路径"))
        val tmp = File(dir, ".${target.name}.paper-tmp")
        try {
            FileOutputStream(tmp).use { out ->
                block(out)
                out.flush()
                out.fd.sync()
            }
            if (tmp.length() == 0L && target.exists() && target.length() > 0) throw StorageException(tr("写入结果为空，已放弃保存以保护原文件"))
            if (!tmp.renameTo(target)) {
                // Some FUSE/SD layers refuse rename-over; fall back to delete + rename.
                val backup = File(dir, ".${target.name}.paper-bak")
                if (target.exists() && !target.renameTo(backup)) throw StorageException(tr("无法替换原文件"))
                if (!tmp.renameTo(target)) { backup.renameTo(target); throw StorageException(tr("无法写入文件")) }
                backup.delete()
            }
        } finally {
            tmp.delete()
        }
    }

    fun copyAtomically(src: File, target: File) = write(target) { out -> FileInputStream(src).use { it.copyTo(out, 256 * 1024) } }
}
