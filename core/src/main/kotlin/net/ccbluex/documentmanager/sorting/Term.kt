package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** @agent claude-opus-5-6 */
internal data class Term(private val count: Long, private val unit: ChronoUnit) {
    fun after(date: LocalDate): LocalDate = date.plus(count, unit)

    fun before(date: LocalDate): LocalDate = date.minus(count, unit)

    companion object {
        const val PATTERN =
            """(?<![\p{L}\d])(\d{1,3}|[a-z]+) (tag(?:e[ns]?)?|wochen?|monat(?:e[ns]?|s)?|jahre?[ns]?|days?|""" +
                """weeks?|months?|years?)\b"""

        private val numbers: Map<String, Long> =
            listOf(
                    "ein eine einen einem einer eines a one" to 1L,
                    "zwei two" to 2L,
                    "drei three" to 3L,
                    "vier four" to 4L,
                    "funf five" to 5L,
                    "sechs six" to 6L,
                    "sieben seven" to 7L,
                    "acht eight" to 8L,
                    "zehn ten" to 10L,
                    "zwolf twelve" to 12L,
                    "vierzehn fourteen" to 14L,
                    "zwanzig twenty" to 20L,
                    "dreissig thirty" to 30L,
                )
                .flatMap { (words, number) -> words.split(' ').map { it to number } }
                .toMap()

        fun of(match: MatchResult): Term? {
            val (count, unit) = match.destructured
            val number = numbers[count] ?: count.toLongOrNull() ?: return null
            val length =
                when (unit.first()) {
                    't',
                    'd' -> ChronoUnit.DAYS
                    'w' -> ChronoUnit.WEEKS
                    'm' -> ChronoUnit.MONTHS
                    else -> ChronoUnit.YEARS
                }
            return Term(number, length)
        }
    }
}
