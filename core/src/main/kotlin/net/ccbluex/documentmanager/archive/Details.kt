package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.sorting.Period
import net.ccbluex.documentmanager.sorting.PrintedDate
import net.ccbluex.documentmanager.sorting.Reading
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
    @SerialName("assumed") val isAssumed: Boolean = false,
    @Serializable(with = DateSerializer::class) val paidOn: LocalDate? = null,
    val reminder: Reminder? = null,
    val fingerprint: Long? = null,
    val text: String? = null,
    val added: Long? = null,
) {
    public val isBare: Boolean
        get() = this == bare()

    public fun bare(): Details = Details(contact = contact, reminder = reminder, added = added)

    public val isKnownPaid: Boolean
        get() = isPaid && !isAssumed

    public fun paid(day: LocalDate?): Details = copy(isPaid = day != null, isAssumed = false, paidOn = day)

    internal fun filledFrom(reading: Reading, isAssumed: Boolean): Details =
        copy(
            title = reading.title,
            created = reading.created,
            correspondent = reading.correspondent,
            type = reading.type,
            payment = reading.payment,
            isPaid = isAssumed,
            isAssumed = isAssumed,
        )

    public fun fileName(date: LocalDate): String {
        val words = listOfNotNull(correspondent?.let(::clean), clean(title)).filter { it.isNotEmpty() }.distinct()
        val name = "${created ?: date} ${words.joinToString(" - ").ifEmpty { "Scan" }}"
        return name.take(120).trimEnd() + ".pdf"
    }

    public companion object {
        public const val LONGEST_TEXT: Int = 4000

        private val meaningless =
            ("scan scans scanned scanner gescannt gescanntes eingescannt image img foto photo dokument document doc " +
                    "datei file download pdf unbenannt unbenanntes untitled unnamed titelloses anhang attachment " +
                    "screenshot bildschirmfoto neu new at um wa skm skmbt ccf")
                .split(' ')
                .toSet()

        private val scanners =
            Regex("""(?i)\b(adobe scan|cam ?scanner|genius scan|(office|microsoft) lens|tiny scanner)\b""")

        public fun title(fileName: String): String {
            val words = fileName.substringBeforeLast('.').split(' ', '_').filter { it.isNotBlank() }
            val name = words.joinToString(" ")
            val parts = name.replace(scanners, "scan").split(Regex("""[^\p{L}\p{N}]+""")).map { it.lowercase() }
            val isScanned = parts.any(::isMeaningless)
            val isEmpty = parts.all { part ->
                isNumber(part) || isMeaningless(part) || isScanned && PrintedDate.month(plain(part)) != null
            }
            return if (isEmpty) "" else name
        }

        private fun isMeaningless(part: String): Boolean = part.trim(Char::isDigit) in meaningless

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
