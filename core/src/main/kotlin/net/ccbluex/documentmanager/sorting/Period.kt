package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong

/** @agent claude-opus-5-6 */
internal class Period
private constructor(private val step: Int, private val range: IntRange, private val shown: (Long) -> String) {
    fun later(title: String, before: LocalDate, after: LocalDate, subject: String?): String? {
        val months = ChronoUnit.DAYS.between(before, after) / 30.44
        val next = shown((months / step).roundToLong())
        val named = year.findAll(subject.orEmpty()).map { it.value }.toList()
        val spanned = spanned(plain(subject.orEmpty()))
        return when {
            step == 12 && spanned != null -> title.replaceRange(range, spanned)
            named.isEmpty() || named.any { it in next } -> title.replaceRange(range, next)
            else -> null
        }
    }

    fun stem(title: String): String = title.removeRange(range)

    companion object {
        private val years = Regex("""\b((?:19|20)\d{2})(\s?[-/–]\s?)((?:19|20)\d{2}|\d{2})\b""")
        private val monthYear = Regex("""\b(0?[1-9]|1[0-2])([-./])((?:19|20)\d{2})\b""")
        private val yearMonth = Regex("""\b((?:19|20)\d{2})([-./])(0[1-9]|1[0-2])\b""")
        private val quarter = Regex("""\b(Q|)([1-4])(\. Quartal |[ /-]|)((?:19|20)\d{2})\b""")
        private val named = Regex("""(\p{L}{3,9})(\.? )((?:19|20)\d{2})\b""")
        private val year = Regex("""\b(?:19|20)\d{2}\b""")
        private val span = Regex("""\bvo[mn] (.{6,20}?) bis (?:zum )?(.{6,20})""")

        fun of(title: String): Period? {
            if (PrintedDate.all(plain(title)).isNotEmpty()) return null
            return ofYears(title) ?: ofMonth(title) ?: ofQuarter(title) ?: ofYear(title)
        }

        private fun ofYears(title: String): Period? {
            val match = years.find(title) ?: return null
            val (first, gap, second) = match.destructured
            val isShort = second.length == 2
            val isNext = second.toInt() % 100 == (first.toInt() + 1) % 100
            if (!isNext) return null
            return Period(12, match.range) { by ->
                val start = first.toInt() + by
                "$start$gap${if (isShort) "%02d".format((start + 1) % 100) else start + 1}"
            }
        }

        private fun ofMonth(title: String): Period? {
            yearMonth.find(title)?.let { match ->
                val (year, gap, month) = match.destructured
                return Period(1, match.range) { by ->
                    val at = YearMonth.of(year.toInt(), month.toInt()).plusMonths(by)
                    "${at.year}$gap${"%02d".format(at.monthValue)}"
                }
            }
            monthYear.find(title)?.let { match ->
                val (month, gap, year) = match.destructured
                return Period(1, match.range) { by ->
                    val at = YearMonth.of(year.toInt(), month.toInt()).plusMonths(by)
                    val number = "${at.monthValue}".padStart(month.length, '0')
                    "$number$gap${at.year}"
                }
            }
            return named.findAll(title).firstNotNullOfOrNull { match ->
                val (name, gap, year) = match.destructured
                PrintedDate.month(plain(name))?.let { month ->
                    Period(1, match.range) { by ->
                        val at = YearMonth.of(year.toInt(), month).plusMonths(by)
                        "${name(at.month, Month.of(month), name)}$gap${at.year}"
                    }
                }
            }
        }

        private fun name(next: Month, before: Month, shown: String): String {
            val isGerman = before.getDisplayName(TextStyle.FULL, Locale.GERMAN).startsWith(shown)
            val locale = if (isGerman) Locale.GERMAN else Locale.ENGLISH
            val isFull = before.getDisplayName(TextStyle.FULL, locale) == shown
            return next.getDisplayName(TextStyle.FULL, locale).let { if (isFull) it else it.take(shown.length) }
        }

        private fun ofQuarter(title: String): Period? {
            val match = quarter.find(title) ?: return null
            val (letter, number, gap, year) = match.destructured
            if (letter.isEmpty() && !gap.contains("Quartal")) return null
            return Period(3, match.range) { by ->
                val at = year.toInt() * 4L + number.toInt() - 1 + by
                "$letter${at % 4 + 1}$gap${at / 4}"
            }
        }

        private fun ofYear(title: String): Period? {
            val match = year.findAll(title).lastOrNull() ?: return null
            return Period(12, match.range) { by -> "${match.value.toInt() + by}" }
        }

        fun month(text: String): LocalDate? =
            named.findAll(text).firstNotNullOfOrNull { match ->
                PrintedDate.month(plain(match.groupValues[1]))?.let {
                    LocalDate.of(match.groupValues[3].toInt(), it, 28)
                }
            }

        fun spanned(plain: String): String? {
            val match = span.find(plain) ?: return null
            val first = PrintedDate.all(match.groupValues[1]).firstOrNull()?.date ?: return null
            val last = PrintedDate.all(match.groupValues[2]).firstOrNull()?.date ?: return null
            return if (first.year == last.year) "${first.year}" else "${first.year}-${last.year}"
        }
    }
}
