package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.sorting.Period
import net.ccbluex.documentmanager.sorting.PrintedDate
import net.ccbluex.documentmanager.sorting.plain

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

        private val sortable =
            Regex("""(?<!\d)((?:19|20)\d{2})([-. ]?)(0[1-9]|1[0-2])\2(0[1-9]|[12]\d|3[01])(?=(?:\d{4}|\d{6})?(?!\d))""")
        private val yearMonth = Regex("""(?<!\d)((?:19|20)\d{2})[-.](0[1-9]|1[0-2])(?!\d)""")
        private val monthYear = Regex("""(?<!\d)(0[1-9]|1[0-2])[-.]((?:19|20)\d{2})(?!\d)""")

        public fun date(fileName: String, today: LocalDate = LocalDate.now()): LocalDate? {
            val name = plain(fileName.substringBeforeLast('.')).replace('_', ' ')
            val days = sortable.findAll(name).mapNotNull { day(it, year = 1, month = 3, day = 4) } + printed(name)
            val months =
                yearMonth.findAll(name).mapNotNull { day(it, year = 1, month = 2) } +
                    monthYear.findAll(name).mapNotNull { day(it, year = 2, month = 1) } +
                    listOfNotNull(Period.month(name)?.withDayOfMonth(1))
            return (days + months).firstOrNull { it <= today }
        }

        private fun printed(name: String): Sequence<LocalDate> =
            PrintedDate.all(name.replace(Regex("""(?<=\d)-(?=\d)"""), ".").replace('-', ' '))
                .asSequence()
                .filter { it.range.count() >= 8 }
                .map { it.date }

        private fun day(match: MatchResult, year: Int, month: Int, day: Int? = null): LocalDate? {
            val groups = match.groupValues
            val whole = YearMonth.of(groups[year].toInt(), groups[month].toInt())
            val number = day?.let { groups[it].toInt() } ?: 1
            return if (whole.isValidDay(number)) whole.atDay(number) else null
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
