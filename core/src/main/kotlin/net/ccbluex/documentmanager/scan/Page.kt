package net.ccbluex.documentmanager.scan

import net.ccbluex.documentmanager.payment.Payment

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Page(
    public val text: String,
    public val code: Payment? = null,
    public val preview: ByteArray? = null,
    public val file: String? = null,
    public val isWhole: Boolean = false,
    public val layout: String = text,
) {
    public val number: PageNumber? by lazy { PageNumber.find(text) }

    public fun from(file: String?, isWhole: Boolean): Page = Page(text, code, preview, file, isWhole, layout)
}

/** @agent claude-opus-5-5 */
public data class PageNumber(val number: Int, val total: Int?) {
    public companion object {
        private val pattern = Regex("""(?i)\b(?:seite|page|blatt)\s*:?\s*(\d{1,3})(?:\s*(?:von|of|/)\s*(\d{1,3}))?\b""")

        public fun find(text: String): PageNumber? {
            val found =
                pattern
                    .findAll(text)
                    .mapNotNull { match ->
                        val number = match.groupValues[1].toInt()
                        val total = match.groupValues[2].toIntOrNull()
                        PageNumber(number, total).takeIf { number >= 1 && (total == null || number <= total) }
                    }
                    .toList()
            return found.firstOrNull { it.total != null } ?: found.firstOrNull()
        }
    }
}
