package com.paper.core.navigation

import com.paper.core.common.tr
import android.net.Uri
import com.paper.core.common.DocFormat
import com.paper.core.common.splitName
import com.paper.core.engine.detect.FormatDetector
import com.paper.core.storage.AtomicFiles
import com.paper.core.storage.PaperServices
import com.paper.core.storage.SourceOrigin
import com.paper.core.storage.StorageException
import com.paper.core.storage.Thumbnails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest

/** Outcome of pressing "save". */
sealed class SaveResult {
    /** Written to the original file (local path or the source app's URI). */
    data class Saved(val where: String) : SaveResult()
    /** Edits are safe in Paper's working copy, but the source does not accept writes: ask for Save As. */
    data class NeedsSaveAs(val reason: String) : SaveResult()
    data class Failed(val message: String) : SaveResult()
}

/**
 * One open document: where it lives, whether "save" can write in place, drafts for crash
 * recovery, and Save As / Save Copy. Shared by all editors so the behaviour is identical.
 */
class DocumentSession private constructor(
    /** The file the editor reads and writes (the original, or the external working copy). */
    val file: File,
    val sessionId: String?,
    val displayName: String,
    val origin: SourceOrigin?,
    val sourceUri: Uri?,
    /** Format detected from content (not trusted from name/MIME). */
    val format: DocFormat,
    val encrypted: Boolean,
) {
    private val services get() = PaperServices.get()

    /** Timestamp + size of the file when opened / last saved, to detect edits by other apps meanwhile. */
    @Volatile private var baseline: Pair<Long, Long> = file.lastModified() to file.length()
    /** Set to true by the user choosing to overwrite after a conflict warning. */
    @Volatile var overwriteConflict = false

    val isExternal get() = sessionId != null

    /** A temporary copy (e.g. one entry previewed from an archive): "save" must never pretend to update the source. */
    val isTempCopy: Boolean by lazy {
        !isExternal && runCatching { file.canonicalPath.startsWith(services.tempDir.canonicalPath + File.separator) }.getOrDefault(false)
    }

    /** Whether the file itself may be modified (permissions/origin) — format support is checked by the editor. */
    val locationWritable: Boolean
        get() = if (isExternal) origin?.canWriteBack == true else !isTempCopy && file.canWrite() && file.parentFile?.canWrite() == true

    val locationNote: String?
        get() = when {
            isExternal && origin == SourceOrigin.TEMP_CACHE -> tr("来自其他应用的临时文件：保存将另存为新文件，不会修改对方应用中的原附件")
            isExternal && origin == SourceOrigin.READ_ONLY -> tr("来源只授予读取权限：保存需另存为新文件")
            isExternal -> tr("来自其他应用：保存会写回原文件")
            isTempCopy -> tr("这是压缩包内文件的临时副本：修改不会写回压缩包，保存需另存为新文件")
            !locationWritable -> tr("此位置不可写：保存需另存为新文件")
            else -> null
        }

    /**
     * Saves through [writer]. The bytes go to a temp file first, then atomically replace the
     * target, so a crash or full disk never leaves a half-written document.
     */
    suspend fun save(writer: (OutputStream) -> Unit): SaveResult = withContext(Dispatchers.IO) {
        try {
            if (!isExternal) {
                if (!locationWritable) return@withContext SaveResult.NeedsSaveAs(if (isTempCopy) tr("临时副本不会写回压缩包，请另存为新文件") else tr("没有写入此位置的权限"))
                if (!overwriteConflict && file.exists() && (file.lastModified() to file.length()) != baseline)
                    return@withContext SaveResult.NeedsSaveAs(tr("此文件在编辑期间被其他应用修改过。为避免覆盖对方的修改，请另存为新文件"))
                services.files.ensureSpace(file.parentFile ?: file, file.length() + 1_000_000)
                AtomicFiles.write(file) { writer(it) }
                baseline = file.lastModified() to file.length()
                services.files.scan(file)
                Thumbnails.invalidate(file)
                clearDraft()
                return@withContext SaveResult.Saved(file.parentFile?.name ?: "")
            }
            // External: always update the private working copy first (survives process death).
            AtomicFiles.write(file) { writer(it) }
            services.external.markModified(sessionId!!)
            clearDraft()
            if (origin?.canWriteBack == true) {
                services.external.writeBack(sessionId)
                SaveResult.Saved(tr("原文件"))
            } else SaveResult.NeedsSaveAs(locationNote ?: tr("来源不允许写回"))
        } catch (e: StorageException) {
            SaveResult.Failed(e.message ?: tr("保存失败"))
        } catch (e: java.io.IOException) {
            SaveResult.Failed(if (e.message?.contains("ENOSPC") == true) tr("存储空间不足，保存失败（原文件未改动）") else tr("保存失败：%s", e.message))
        } catch (e: Throwable) {
            SaveResult.Failed(tr("保存失败：%s", e.message ?: e.javaClass.simpleName))
        }
    }

    /** Writes a new file "name.ext" into [dir] (unique name, never overwrites). */
    suspend fun saveCopy(dir: File, baseName: String, ext: String, writer: (OutputStream) -> Unit): File = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val target = services.files.uniqueFile(dir, "$baseName.$ext")
        services.files.ensureSpace(dir, 2_000_000)
        AtomicFiles.write(target) { writer(it) }
        services.files.scan(target)
        if (isExternal) services.external.markSaved(sessionId!!)
        clearDraft()
        target
    }

    /** Writes to a user-picked SAF location (ACTION_CREATE_DOCUMENT result). */
    suspend fun saveToUri(target: Uri, writer: (OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        val tmp = File(services.tempDir, "saveas-${System.nanoTime()}")
        try {
            tmp.outputStream().use { writer(it) }
            if (tmp.length() == 0L) throw StorageException(tr("生成的文件为空，已取消保存"))
            services.external.saveAsUri(tmp, target)
            if (isExternal) services.external.markSaved(sessionId!!)
            clearDraft()
        } finally { tmp.delete() }
    }

    suspend fun markDirty() { if (isExternal) runCatching { services.external.markModified(sessionId!!) } }

    // ---------------- crash-recovery drafts ----------------

    private val draftKey: String by lazy {
        val md = MessageDigest.getInstance("SHA-1").digest((sessionId ?: file.absolutePath).toByteArray())
        md.take(12).joinToString("") { "%02x".format(it) }
    }

    val draftFile: File get() = File(services.draftsDir, "$draftKey.${file.extension.ifEmpty { "bin" }}")

    /** A draft newer than the file means the app died with unsaved edits. */
    fun pendingDraft(): File? = draftFile.takeIf { it.exists() && it.length() > 0 && it.lastModified() > file.lastModified() }

    suspend fun writeDraft(writer: (OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        runCatching { AtomicFiles.write(draftFile) { writer(it) } }
    }

    fun clearDraft() { runCatching { draftFile.delete() } }

    val baseName: String get() = splitName(displayName).first

    val defaultSaveDir: File get() = if (!isExternal && locationWritable) file.parentFile!! else services.files.defaultSaveDir()

    companion object {
        /** Resolves an editor route's arguments into a session (runs format detection). */
        suspend fun open(path: String, sessionId: String?): DocumentSession = withContext(Dispatchers.IO) {
            val file = File(path)
            if (!file.exists()) throw StorageException(tr("文件不存在或已被移动：%s", file.name))
            if (!file.canRead()) throw StorageException(tr("没有读取此文件的权限"))
            if (file.length() == 0L) throw StorageException(tr("这是一个空文件（0 字节），没有可以显示的内容"))
            val ext = sessionId?.takeIf { it.isNotEmpty() }?.let { PaperServices.get().external.session(it) }
            val name = ext?.displayName ?: file.name
            val det = FormatDetector.detect(file, name, ext?.mime)
            DocumentSession(
                file = file, sessionId = ext?.id, displayName = name,
                origin = ext?.let { runCatching { SourceOrigin.valueOf(it.origin) }.getOrNull() },
                sourceUri = ext?.let { Uri.parse(it.sourceUri) },
                format = det.format, encrypted = det.encrypted,
            )
        }
    }
}
