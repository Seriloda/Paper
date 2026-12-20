package com.paper.core.navigation

import android.net.Uri
import androidx.compose.runtime.staticCompositionLocalOf
import com.paper.core.common.DocFormat
import com.paper.core.common.FileKind
import com.paper.core.design.component.ToastMessage
import java.io.File

/** All destinations. Arguments are URI-encoded query parameters. */
object Routes {
    const val HOME = "home"
    const val FILES = "files"
    const val CREATE = "create"
    const val ME = "me"
    const val SETTINGS = "settings"
    const val ABOUT = "about"
    const val ASSOCIATIONS = "associations"
    const val TRASH = "trash"
    const val SEARCH = "search"
    const val BROWSE = "browse?path={path}&cat={cat}"
    const val DOCUMENT = "document?path={path}&session={session}&new={new}"
    const val SHEET = "sheet?path={path}&session={session}&new={new}"
    const val SLIDES = "slides?path={path}&session={session}&new={new}"
    const val PDF = "pdf?path={path}&session={session}"
    const val ARCHIVE = "archive?path={path}&session={session}"
    const val IMAGE = "image?path={path}"
    const val MEDIA = "media?path={path}"
    const val TEXT = "text?path={path}&session={session}"
    const val UNSUPPORTED = "unsupported?path={path}&session={session}"

    private fun enc(s: String?) = Uri.encode(s ?: "")

    fun browse(path: String? = null, category: String? = null) = "browse?path=${enc(path)}&cat=${enc(category)}"

    /** Picks the editor for a (content-detected) format. */
    fun editorFor(file: File, format: DocFormat, sessionId: String? = null, isNew: Boolean = false): String {
        val p = enc(file.absolutePath); val s = enc(sessionId); val n = if (isNew) "1" else ""
        return when (format.kind) {
            FileKind.WORD -> "document?path=$p&session=$s&new=$n"
            FileKind.TEXT -> "document?path=$p&session=$s&new=$n"
            FileKind.SPREADSHEET -> "sheet?path=$p&session=$s&new=$n"
            FileKind.PRESENTATION -> "slides?path=$p&session=$s&new=$n"
            FileKind.PDF -> "pdf?path=$p&session=$s"
            FileKind.ARCHIVE -> "archive?path=$p&session=$s"
            FileKind.IMAGE -> "image?path=$p"
            FileKind.AUDIO, FileKind.VIDEO -> "media?path=$p"
            else -> "unsupported?path=$p&session=$s"
        }
    }
}

/** Navigation contract handed to feature modules (they never see the NavController). */
interface Navigator {
    /** Detects the real format of [file] and opens the matching editor/viewer. */
    fun open(file: File, sessionId: String? = null)
    fun openNew(file: File, format: DocFormat)
    fun navigate(route: String)
    fun back()
    /** Back to the root tab after finishing (e.g. leaving an editor opened from another app). */
    fun finishEditor()
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("Navigator not provided") }

/** Shows a glass toast from anywhere. */
val LocalToaster = staticCompositionLocalOf<(ToastMessage) -> Unit> { {} }

fun toast(text: String, isError: Boolean = false) = ToastMessage(text, isError = isError)

/** Asks for "all files access" (Android 11+) or legacy storage permission; owned by the activity. */
interface StorageAccess {
    val granted: Boolean
    fun request()
}

val LocalStorageAccess = staticCompositionLocalOf<StorageAccess> {
    object : StorageAccess { override val granted = false; override fun request() {} }
}
