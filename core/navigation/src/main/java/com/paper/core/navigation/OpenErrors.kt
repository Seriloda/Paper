package com.paper.core.navigation

import com.paper.core.common.tr
import com.paper.core.storage.StorageException

/**
 * Turns a failure while opening a document into a sentence a user can act on.
 * Library exceptions ("Cannot find zip signature…", "Invalid header signature…") are not shown raw.
 */
object OpenErrors {
    private val cjk = Regex("[\\u4e00-\\u9fff]")
    private val corrupt = listOf(
        "zip signature", "not a valid", "invalid header", "notofficexml", "end of", "eof", "zipexception", "corrupt",
        "no valid entries", "unexpected", "header signature", "is not a", "not in a valid", "invalid stream", "could not read",
        "error: end-of-file", "missing root", "premature", "bad", "malformed",
    )

    /** [kind] is how the user calls the thing: "Word 文档", "表格", "演示文稿", "PDF". */
    fun describe(t: Throwable, kind: String): String {
        val msg = t.message.orEmpty()
        val chain = generateSequence(t) { it.cause }.take(6).toList()
        val all = chain.joinToString(" ") { "${it.javaClass.simpleName} ${it.message.orEmpty()}" }.lowercase()
        return when {
            t is StorageException -> msg.ifEmpty { tr("无法读取此文件") }
            chain.any { it is OutOfMemoryError } -> tr("%s过大，超出可用内存", kind)
            "encrypted" in all || "password" in all -> tr("此%s受密码保护，Paper 暂不支持打开加密的%s", kind, kind)
            corrupt.any { it in all } -> tr("文件已损坏，或者它并不是真正的%s（文件内容与扩展名不符）", kind)
            cjk.containsMatchIn(msg) -> msg
            msg.isNotEmpty() -> tr("无法读取此%s（%s）", kind, msg)
            else -> tr("无法读取此%s（%s）", kind, t.javaClass.simpleName)
        }
    }
}
