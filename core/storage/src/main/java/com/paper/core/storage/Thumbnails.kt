package com.paper.core.storage

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import com.paper.core.common.DocFormat
import com.paper.core.common.FileKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

/** Local thumbnail generation with a memory cache. Never touches the network. */
object Thumbnails {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 16).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val gate = Semaphore(3)

    fun cached(file: File, px: Int): Bitmap? = cache.get(key(file, px))

    private fun key(file: File, px: Int) = "${file.absolutePath}|${file.lastModified()}|$px"

    suspend fun load(file: File, px: Int): Bitmap? {
        val k = key(file, px)
        cache.get(k)?.let { return it }
        val format = DocFormat.fromName(file.name)
        val supported = format.kind in setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.PDF) ||
            format in setOf(DocFormat.DOCX, DocFormat.XLSX, DocFormat.PPTX)
        if (!supported || file.length() == 0L) return null
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                val bmp = runCatching {
                    when {
                        format.kind == FileKind.IMAGE -> decodeSampled(file, px)
                        format.kind == FileKind.VIDEO && Build.VERSION.SDK_INT >= 29 -> ThumbnailUtils.createVideoThumbnail(file, Size(px, px), null)
                        format == DocFormat.PDF -> pdfFirstPage(file, px)
                        else -> officeEmbedded(file, px)
                    }
                }.getOrNull()
                bmp?.also { cache.put(k, it) }
            }
        }
    }

    fun decodeSampled(file: File, px: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= px && o.outHeight / (sample * 2) >= px) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun pdfFirstPage(file: File, px: Int): Bitmap? {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                if (r.pageCount == 0) return null
                r.openPage(0).use { p ->
                    val scale = px.toFloat() / maxOf(p.width, p.height)
                    val bmp = Bitmap.createBitmap((p.width * scale).toInt().coerceAtLeast(1), (p.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bmp
                }
            }
        }
    }

    /** OOXML files often carry docProps/thumbnail.jpeg written by Office. */
    private fun officeEmbedded(file: File, px: Int): Bitmap? {
        ZipFile(file).use { z ->
            val e = z.getEntry("docProps/thumbnail.jpeg") ?: z.getEntry("docProps/thumbnail.png") ?: return null
            val bytes = z.getInputStream(e).use { it.readBytes() }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }

    fun invalidate(file: File) {
        cache.snapshot().keys.filter { it.startsWith(file.absolutePath + "|") }.forEach { cache.remove(it) }
    }
}
