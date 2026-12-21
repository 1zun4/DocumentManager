package net.ccbluex.documentmanager.tools

/** @agent claude-opus-5-5 */
class TitledPdf(val title: String, val pdf: ByteArray)

/** @agent claude-opus-5-5 */
sealed interface ToolResult {
    /** @agent claude-opus-5-5 */
    class Replace(val pdf: ByteArray) : ToolResult

    /** @agent claude-opus-5-5 */
    class SaveAsNew(val documents: List<TitledPdf>) : ToolResult

    /** @agent claude-opus-5-5 */
    class Share(val files: Map<String, ByteArray>) : ToolResult
}
