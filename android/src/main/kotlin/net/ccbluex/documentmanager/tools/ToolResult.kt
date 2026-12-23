package net.ccbluex.documentmanager.tools

import net.ccbluex.documentmanager.sorting.Secrets

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class TitledPdf(val title: String, val pdf: ByteArray, val secrets: Secrets? = null)

/** @agent claude-opus-5-5 */
sealed interface ToolResult {
    /** @agent claude-opus-5-5 */
    class Replace(val pdf: ByteArray) : ToolResult

    /** @agent claude-opus-5-5 */
    class SaveAsNew(val documents: List<TitledPdf>) : ToolResult

    /** @agent claude-opus-5-5 */
    class Share(val files: Map<String, ByteArray>) : ToolResult
}
