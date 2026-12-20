package com.paper.core.common

import android.content.Context
import android.content.res.Resources
import java.util.Locale

/**
 * Paper's languages. Interface text is written in Chinese in the code, wrapped in [tr]; in English
 * each Chinese text is looked up in assets/i18n/en.tsv (Chinese, a tab, English; templates use
 * %s / %1$s for their values). There is no setting: Paper follows the system language, Chinese when
 * the system's first language is Chinese (zh*), English otherwise. It is read at start; when the
 * system language changes while Paper runs, [changed] tells the activity to restart Paper, so text
 * held in long-lived values is always in the current language.
 */
object I18n {
    /** True when the interface is in English. False until [init] (and in JVM tests): Chinese. */
    @Volatile
    var english: Boolean = false
        private set

    private var table: Map<String, String> = emptyMap()

    /** The locale dates and numbers are written in. */
    val locale: Locale get() = if (english) Locale.US else Locale.CHINA

    fun init(context: Context) {
        english = !systemIsChinese()
        if (english) table = runCatching { load(context) }.getOrDefault(emptyMap())
        // An earlier build kept a language choice; the system language now always decides.
        runCatching { context.deleteSharedPreferences("paper_language") }
    }

    /** Whether the system language no longer matches the one Paper started in. */
    fun changed(): Boolean = english == systemIsChinese()

    private fun systemIsChinese(): Boolean {
        val locales = Resources.getSystem().configuration.locales
        return locales.size() > 0 && locales[0].language.equals("zh", ignoreCase = true)
    }
    private fun load(context: Context): Map<String, String> {
        val out = HashMap<String, String>(2048)
        context.assets.open("i18n/en.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line.startsWith("#")) continue
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                out[unescape(line.substring(0, tab))] = unescape(line.substring(tab + 1))
            }
        }
        return out
    }

    private fun unescape(s: String): String =
        if (s.indexOf('\\') < 0) s else s.replace("\\n", "\n").replace("\\t", "\t")

    internal fun lookup(zh: String): String = table[zh] ?: zh

    /** Installs a table directly (tests). */
    fun useForTest(english: Boolean, table: Map<String, String>) {
        this.english = english
        this.table = table
    }
}

/** [zh] in the interface language. */
fun tr(zh: String): String = if (I18n.english) I18n.lookup(zh) else zh

/** [zh] in the interface language, with its %s values filled in. */
fun tr(zh: String, vararg args: Any?): String {
    val pattern = if (I18n.english) I18n.lookup(zh) else zh
    return runCatching { String.format(I18n.locale, pattern, *args) }.getOrElse { String.format(Locale.ROOT, zh, *args) }
}

/** Text whose Chinese is shared with another meaning ("表格" is a spreadsheet and a table): both given. */
fun zhEn(zh: String, en: String): String = if (I18n.english) en else zh