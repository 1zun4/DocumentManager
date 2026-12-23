package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer
import net.ccbluex.documentmanager.payment.Payment

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
public data class Details(
    val title: String = "",
    @Serializable(with = DateSerializer::class) val created: LocalDate? = null,
    val correspondent: String? = null,
    val type: String? = null,
    val payment: Payment? = null,
    val contact: Contact? = null,
    @SerialName("paid") val isPaid: Boolean = false,
    @Serializable(with = DateSerializer::class) val paidOn: LocalDate? = null,
    val reminder: Reminder? = null,
    val fingerprint: Long? = null,
    val text: String? = null,
    val added: Long? = null,
) {
    public fun paid(day: LocalDate?): Details = copy(isPaid = day != null, paidOn = day)

    public fun fileName(date: LocalDate): String {
        val words = listOfNotNull(correspondent?.let(::clean), clean(title)).filter { it.isNotEmpty() }.distinct()
        val name = "${created ?: date} ${words.joinToString(" - ").ifEmpty { "Scan" }}"
        return name.take(120).trimEnd() + ".pdf"
    }

    public companion object {
        public const val LONGEST_TEXT: Int = 4000

        private val meaningless =
            setOf(
                "scan",
                "scanned",
                "image",
                "img",
                "foto",
                "photo",
                "dokument",
                "document",
                "doc",
                "datei",
                "file",
                "download",
                "pdf",
                "unbenannt",
                "untitled",
                "screenshot",
                "bildschirmfoto",
                "neu",
                "new",
                "at",
                "um",
            )

        public fun title(fileName: String): String {
            val words = fileName.substringBeforeLast('.').split(' ', '_').filter { it.isNotBlank() }
            val parts = words.flatMap { it.split(Regex("""[^\p{L}\p{N}]+""")) }.map { it.lowercase() }
            return if (parts.all { it in meaningless || isNumber(it) }) "" else words.joinToString(" ")
        }

        private fun isNumber(part: String): Boolean =
            part.all { it.isDigit() } || part.any { it.isDigit() } && part.all { it.digitToIntOrNull(16) != null }
    }
}

/** @agent claude-opus-5-5 */
@Serializable
public data class Reminder(@Serializable(with = DateSerializer::class) val date: LocalDate?, val note: String = "")

/** @agent claude-opus-5-5 */
internal fun clean(text: String): String =
    text.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim().trimEnd('.')
