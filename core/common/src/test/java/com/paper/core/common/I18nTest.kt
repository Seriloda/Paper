package com.paper.core.common

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The English table is complete and well formed, and tr() fills its values in either language. */
class I18nTest {
    private val table: Map<String, String> by lazy {
        val f = listOf(File("../../app/src/main/assets/i18n/en.tsv"), File("app/src/main/assets/i18n/en.tsv")).first { it.exists() }
        f.readLines(Charsets.UTF_8).filter { it.isNotEmpty() && !it.startsWith("#") }.associate {
            val tab = it.indexOf('\t')
            assertTrue("no tab: $it", tab > 0)
            it.substring(0, tab).replace("\\n", "\n") to it.substring(tab + 1).replace("\\n", "\n")
        }
    }

    @After fun chinese() = I18n.useForTest(false, emptyMap())

    private fun args(s: String): Int {
        val t = s.replace("%%", "")
        val indexed = Regex("%(\\d+)\\\$s").findAll(t).map { it.groupValues[1].toInt() }.toSet()
        return if (indexed.isNotEmpty()) indexed.max() else Regex("%s").findAll(t).count()
    }

    @Test fun everyEntryIsTranslatedAndKeepsItsValues() {
        assertTrue("table too small: ${table.size}", table.size > 1000)
        for ((zh, en) in table) {
            assertTrue("empty translation for $zh", en.isNotBlank() || zh.isBlank())
            // An English text may name a value once where Chinese repeats it (%1$s), never more values.
            assertTrue("placeholders differ: $zh -> $en", args(en) <= args(zh) && (args(en) == args(zh) || en.contains("%1\$s")))
            // Interface English carries no Chinese, apart from formats that must stay Chinese.
            if (!zh.contains("年") && !en.contains("年")) assertTrue("Chinese left in: $en", !Regex("[\\u4e00-\\u9fff]").containsMatchIn(en))
        }
    }

    @Test fun trFormatsInBothLanguages() {
        assertEquals("已保存 3 个文件到“收到的文件”", tr("已保存 %s 个文件到“收到的文件”", 3))
        assertEquals("名称无效", tr("名称无效"))
        I18n.useForTest(true, table)
        assertEquals("Saved 3 files to \"Received Files\"", tr("已保存 %s 个文件到“收到的文件”", 3))
        assertEquals("Invalid name", tr("名称无效"))
        assertEquals("Zoom 150% · Reset", tr("缩放 %s%% · 重置", 150))
        assertEquals("Files", zhEn("文件", "Files"))
        // Text with no entry stays as written.
        assertEquals("未知文本", tr("未知文本"))
    }
}
