package com.paper.core.common

import com.paper.core.common.tr
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object Fmt {
    fun size(bytes: Long): String {
        if (bytes < 0) return "—"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceIn(1, units.size)
        val v = bytes / 1024.0.pow(exp)
        return if (v >= 100) String.format(Locale.US, "%.0f %s", v, units[exp - 1])
        else String.format(Locale.US, "%.1f %s", v, units[exp - 1])
    }

    /** Apple-style relative date: 今天 14:20 / 昨天 / 周三 / 2026/3/4. */
    fun date(millis: Long): String {
        if (millis <= 0) return "—"
        val now = Calendar.getInstance()
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        val sameYear = now.get(Calendar.YEAR) == c.get(Calendar.YEAR)
        val dayDiff = if (sameYear) now.get(Calendar.DAY_OF_YEAR) - c.get(Calendar.DAY_OF_YEAR) else Int.MAX_VALUE
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))
        return when {
            dayDiff == 0 -> tr("今天 %s", time)
            dayDiff == 1 -> tr("昨天 %s", time)
            dayDiff in 2..6 -> SimpleDateFormat("EEEE", I18n.locale).format(Date(millis))
            sameYear -> SimpleDateFormat(if (I18n.english) "MMM d" else tr("M月d日"), I18n.locale).format(Date(millis))
            else -> SimpleDateFormat(if (I18n.english) "MMM d, yyyy" else "yyyy/M/d", I18n.locale).format(Date(millis))
        }
    }

    fun fullDate(millis: Long): String =
        if (millis <= 0) "—" else SimpleDateFormat(if (I18n.english) "MMM d, yyyy HH:mm:ss" else tr("yyyy年M月d日 HH:mm:ss"), I18n.locale).format(Date(millis))
}

/** Splits "report.final.docx" into ("report.final", "docx"). */
fun splitName(name: String): Pair<String, String> {
    val lower = name.lowercase()
    for (double in listOf(".tar.gz", ".tar.bz2", ".tar.xz")) {
        if (lower.endsWith(double)) return name.dropLast(double.length) to double.drop(1)
    }
    val i = name.lastIndexOf('.')
    return if (i <= 0) name to "" else name.substring(0, i) to name.substring(i + 1)
}

/** Characters not allowed in file names on Android's FAT/exFAT/FUSE layers. */
private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]")

fun sanitizeFileName(raw: String, fallback: String = tr("未命名")): String {
    val s = raw.replace(ILLEGAL, "_").trim().trimEnd('.')
    return if (s.isEmpty() || s == "." || s == "..") fallback else s.take(200)
}

fun validateFileName(name: String): String? = when {
    name.isBlank() -> tr("名称不能为空")
    name == "." || name == ".." -> tr("名称无效")
    ILLEGAL.containsMatchIn(name) -> tr("名称不能包含 \\ / : * ? \" < > |")
    name.length > 200 -> tr("名称过长")
    else -> null
}
