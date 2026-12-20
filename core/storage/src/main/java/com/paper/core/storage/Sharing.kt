package com.paper.core.storage

import com.paper.core.common.tr
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.paper.core.common.DocFormat
import java.io.File

/** System share sheet + "open with" via FileProvider content URIs and temporary read grants. */
object Sharing {
    fun authority(context: Context) = "${context.packageName}.files"

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    fun mimeOf(file: File): String {
        val f = DocFormat.fromName(file.name)
        return when (f) {
            DocFormat.AUDIO -> "audio/*"
            DocFormat.VIDEO -> "video/*"
            DocFormat.UNKNOWN -> "application/octet-stream"
            else -> f.mime
        }
    }

    fun share(context: Context, files: List<File>) {
        if (files.isEmpty()) return
        val uris = files.map { uriFor(context, it) }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeOf(files[0])
                putExtra(Intent.EXTRA_STREAM, uris[0])
                clipData = ClipData.newRawUri(files[0].name, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                val mimes = files.map { mimeOf(it) }.distinct()
                type = if (mimes.size == 1) mimes[0] else "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                clipData = ClipData.newRawUri(files[0].name, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, tr("分享")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openWith(context: Context, file: File) {
        val uri = uriFor(context, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeOf(file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, tr("用其他应用打开")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
