package net.ccbluex.documentmanager.archive

import kotlinx.serialization.Serializable

/** @agent claude-opus-5-5 */
@Serializable
public data class Contact(val name: String, val number: String?) {
    public val text: String
        get() = if (number.isNullOrBlank()) name else "$name <$number>"

    public companion object {
        private val pattern = Regex("""^(.*?)\s*<([^<>]+)>$""")

        public fun parse(text: String): Contact? {
            val trimmed =
                text.trim().ifEmpty {
                    return null
                }
            val match = pattern.matchEntire(trimmed)
            return if (match == null) Contact(trimmed, null) else Contact(match.groupValues[1], match.groupValues[2])
        }
    }
}
