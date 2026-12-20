package com.paper.office

import com.paper.core.common.tr
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.paper.core.common.sanitizeFileName
import com.paper.core.navigation.StorageAccess
import com.paper.core.storage.PaperServices
import com.paper.core.storage.StorageException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A request coming from another app, resolved into something the nav host can open. */
sealed class Incoming {
    data class Open(val file: File, val sessionId: String?, val restored: Boolean, val note: String?) : Incoming()
    data class Folder(val dir: File, val message: String) : Incoming()
}

class MainActivity : ComponentActivity(), StorageAccess {

    private var accessGranted by mutableStateOf(false)
    override val granted: Boolean get() = accessGranted

    /** Pending item for the nav host to consume. */
    var incoming by mutableStateOf<Incoming?>(null)
    var opening by mutableStateOf<Pair<String, Float?>?>(null)
    var openError by mutableStateOf<String?>(null)
    /** GET_CONTENT: Paper acts as a file picker for another app. */
    var pickMode by mutableStateOf<String?>(null)
    private var openJob: Job? = null

    private val legacyPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshAccess() }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The system language changed while Paper ran: start again in the new language.
        if (com.paper.core.common.I18n.changed()) {
            super.onCreate(savedInstanceState)
            packageManager.getLaunchIntentForPackage(packageName)?.component?.let { startActivity(android.content.Intent.makeRestartActivityTask(it)) }
            Runtime.getRuntime().exit(0)
            return
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        refreshAccess()
        // Only handle the launching intent once (not again after process-death restore / rotation).
        if (savedInstanceState == null) handleIntent(intent)
        setContent { PaperRoot(this) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshAccess()
    }

    private fun refreshAccess() {
        accessGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    override fun request() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ok = runCatching { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }.isSuccess
            if (!ok) runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            legacyPermission.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data?.let { openExternal(it, intent.flags, intent.type) }
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                if (uri != null) openExternal(uri, intent.flags, intent.type)
                else intent.getStringExtra(Intent.EXTRA_TEXT)?.let { saveSharedText(it, intent.getStringExtra(Intent.EXTRA_SUBJECT)) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.let { cd -> (0 until cd.itemCount).mapNotNull { cd.getItemAt(it).uri } }
                if (!uris.isNullOrEmpty()) importMany(ArrayList(uris))
            }
            Intent.ACTION_GET_CONTENT, Intent.ACTION_PICK, Intent.ACTION_OPEN_DOCUMENT -> pickMode = intent.type ?: "*/*"
        }
    }

    /** Copies the shared content into a private working copy, then routes by detected format. */
    private fun openExternal(uri: Uri, flags: Int, mime: String?) {
        openJob?.cancel()
        openError = null
        val services = PaperServices.get()
        openJob = lifecycleScope.launch {
            opening = tr("正在打开…") to null
            try {
                // A file:// path we can access directly is opened in place (no copy).
                if (uri.scheme == "file") {
                    val f = File(uri.path ?: "")
                    if (f.canRead() && f.canWrite()) { opening = null; services.files.recordOpened(f); incoming = Incoming.Open(f, null, false, null); return@launch }
                }
                val doc = services.external.open(uri, flags, mime) { done, total, _ ->
                    opening = tr("正在打开…") to (if (total > 0) done.toFloat() / total else null)
                }
                services.files.recordOpenedExternal(uri.toString(), doc.displayName, doc.size, doc.workingFile.absolutePath)
                opening = null
                incoming = Incoming.Open(doc.workingFile, doc.sessionId, doc.restoredUnsavedEdits, doc.originExplanation)
            } catch (e: kotlinx.coroutines.CancellationException) {
                opening = null; throw e
            } catch (e: StorageException) {
                opening = null; openError = e.message
            } catch (e: OutOfMemoryError) {
                opening = null; openError = tr("文件过大，设备内存不足以打开。")
            } catch (e: Throwable) {
                opening = null; openError = tr("无法打开：%s", e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun cancelOpening() { openJob?.cancel(); opening = null }

    /** SEND_MULTIPLE: save everything into Documents/Paper/收到的文件 and show that folder. */
    private fun importMany(uris: ArrayList<Uri>) {
        val services = PaperServices.get()
        lifecycleScope.launch {
            opening = tr("正在接收 %s 个文件…", uris.size) to 0f
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val dir = File(services.files.defaultSaveDir(), tr("收到的文件")).apply { mkdirs() }
                    uris.forEachIndexed { i, u ->
                        val name = sanitizeFileName(services.external.queryName(u) ?: tr("文件%s", i + 1))
                        val target = services.files.uniqueFile(dir, name)
                        contentResolver.openInputStream(u)?.use { ins -> target.outputStream().use { ins.copyTo(it, 256 * 1024) } }
                        services.files.scan(target)
                        opening = tr("正在接收 %s 个文件…", uris.size) to (i + 1f) / uris.size
                    }
                    dir
                }
            }
            opening = null
            r.onSuccess { incoming = Incoming.Folder(it, tr("已保存 %s 个文件到“收到的文件”", uris.size)) }
                .onFailure { openError = tr("接收失败：%s（来源应用的临时授权可能已失效）", it.message) }
        }
    }

    private fun saveSharedText(text: String, subject: String?) {
        val services = PaperServices.get()
        lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) {
                val target = services.files.uniqueFile(services.files.defaultSaveDir(), sanitizeFileName(subject ?: tr("分享的文本")) + ".txt")
                target.writeText(text); services.files.scan(target); target
            }
            incoming = Incoming.Open(f, null, false, null)
        }
    }

    /** Returns a picked file to the calling app (GET_CONTENT) via FileProvider with a read grant. */
    fun deliverPick(file: File) {
        val uri = com.paper.core.storage.Sharing.uriFor(this, file)
        val data = Intent().setDataAndType(uri, com.paper.core.storage.Sharing.mimeOf(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        data.clipData = android.content.ClipData.newRawUri(file.name, uri)
        setResult(RESULT_OK, data)
        finish()
    }

    fun cancelPick() { setResult(RESULT_CANCELED); finish() }
}
