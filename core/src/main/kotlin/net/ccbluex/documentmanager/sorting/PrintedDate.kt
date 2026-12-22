package net.ccbluex.documentmanager.sorting

import java.time.DateTimeException
import java.time.LocalDate

/** @agent claude-opus-5-6 */
internal class PrintedDate(val date: LocalDate, val range: IntRange) {
    companion object {
        private val numbers =
            Regex("""(?<![\d.,/-])(\d{1,2})\s?[.,]\s?(\d{1,2})\s?[.,]\s?((?:19|20)\d{2}|\d{2}(?=\D|$))(?![.,/-]?\d)""")
        private val iso = Regex("""(?<![\d.,/-])((?:19|20)\d{2})-(\d{2})-(\d{2})(?!\d)""")
        private val slashes = Regex("""(?<![\d.,/-])(\d{1,2})/(\d{1,2})/((?:19|20)\d{2})(?!\d)""")
        private val dayFirst =
            Regex("""(?<![\d.,/-])(\d{1,2})\s?(?:st|nd|rd|th|\.|,)?\s?([a-z]{3,10})\.?,?\s?((?:19|20)\d{2})(?!\d)""")
        private val monthFirst =
            Regex("""(?<![a-z])([a-z]{3,10})\.?\s?(\d{1,2})(?:st|nd|rd|th)?,?\s((?:19|20)\d{2})(?!\d)""")

        private val months =
            listOf(
                listOf("januar", "january", "janner", "jan"),
                listOf("februar", "february", "feb"),
                listOf("marz", "maerz", "march", "mar", "mrz"),
                listOf("april", "apr"),
                listOf("mai", "may"),
                listOf("juni", "june", "jun"),
                listOf("juli", "july", "jul"),
                listOf("august", "aug"),
                listOf("september", "sept", "sep"),
                listOf("oktober", "october", "okt", "oct"),
                listOf("november", "nov"),
                listOf("dezember", "december", "dez", "dec"),
            )

        fun month(plain: String): Int? {
            val exact = months.indexOfFirst { plain in it }
            val close = months.indexOfFirst { names -> names.any { isAlike(it, plain.replace("rn", "m")) } }
            return listOf(exact, close).firstOrNull { it >= 0 }?.plus(1)
        }

        fun all(plain: String): List<PrintedDate> {
            if (plain.none { it.isDigit() }) return emptyList()
            val found =
                iso.findAll(plain).mapNotNull { found(it, year = 1, month = 2, day = 3) } +
                    numbers.findAll(plain).mapNotNull { found(it, year = 3, month = 2, day = 1) } +
                    slashes.findAll(plain).mapNotNull(::slashed) +
                    dayFirst.findAll(plain).mapNotNull { found(it, year = 3, month = 2, day = 1) } +
                    monthFirst.findAll(plain).mapNotNull { found(it, year = 3, month = 1, day = 2) }
            return found.sortedBy { it.range.first }.toList()
        }

        private fun slashed(match: MatchResult): PrintedDate? {
            val (first, second) = match.destructured
            return when {
                first.toInt() > 12 -> found(match, year = 3, month = 2, day = 1)
                second.toInt() > 12 || first == second -> found(match, year = 3, month = 1, day = 2)
                else -> null
            }
        }

        private fun found(match: MatchResult, year: Int, month: Int, day: Int): PrintedDate? {
            val groups = match.groupValues
            val number = groups[month].toIntOrNull() ?: month(groups[month]) ?: return null
            val full = groups[year].toInt().let { if (it < 100) 2000 + it else it }
            return try {
                PrintedDate(LocalDate.of(full, number, groups[day].toInt()), match.range)
            } catch (_: DateTimeException) {
                null
            }
        }
    }
}
