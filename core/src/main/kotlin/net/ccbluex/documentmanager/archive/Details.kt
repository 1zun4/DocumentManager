package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.DateSerializer
import net.ccbluex.documentmanager.json
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-5 */
@Serializable
public data class Details(
    val title: String = "",
    @Serializable(with = DateSerializer::class) val created: LocalDate? = null,
    val correspondent: String? = null,
    val type: String? = null,
    val payment: Payment? = null,
    val contact: Contact? = null,
    @SerialName("paid") val isPaid: Boolean = false,
    val reminder: Reminder? = null,
    val fingerprint: Long? = null,
    val text: String? = null,
    val added: Long? = null,
) {
    public fun fileName(date: LocalDate): String {
        val words = listOfNotNull(correspondent?.let(::clean), clean(title)).filter { it.isNotEmpty() }.distinct()
        val name = "${created ?: date} ${words.joinToString(" - ").ifEmpty { "Scan" }}"
        return name.take(120).trimEnd() + ".pdf"
    }

    private fun clean(text: String): String =
        text.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim().trimEnd('.')

    public companion object {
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
@Serializable public data class Trashed(val path: String, val details: Details = Details(), val deleted: Long = 0)

/** @agent claude-opus-5-5 */
@Serializable
public data class Index(
    val documents: Map<String, Details> = emptyMap(),
    val headings: Map<String, String> = emptyMap(),
    val trash: Map<String, Trashed> = emptyMap(),
) {
    public val text: String
        get() = format.encodeToString(serializer(), this)

    public companion object {
        public const val NAME: String = ".document-manager.json"

        private val format = Json(json) { prettyPrint = true }

        public fun parse(text: String): Index = format.decodeFromString(serializer(), text)
    }
}
