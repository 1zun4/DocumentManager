package net.ccbluex.documentmanager.sorting

import java.text.Normalizer
import net.ccbluex.documentmanager.archive.Details

private val marks = Regex("""\p{M}+""")
private val gaps = Regex("""[^\p{L}\p{N}]+""")
private val umlaut = Regex("""([aou])e""")

/** @agent claude-opus-5-6 */
internal fun plain(text: String): String =
    Normalizer.normalize(text.lowercase().replace("ß", "ss"), Normalizer.Form.NFD).replace(marks, "")

/** @agent claude-opus-5-6 */
internal fun plainWords(text: String): List<String> = plain(text).split(gaps).filter { it.isNotEmpty() }

/** @agent claude-opus-5-6 */
internal fun isAlike(first: String, second: String): Boolean {
    if (first == second) return true
    val (short, long) = if (first.length <= second.length) first to second else second to first
    if (short.length < 6 || long.length - short.length > 1) return false
    val start = short.commonPrefixWith(long).length
    val rest = short.length - start
    return if (short.length == long.length) {
        short.regionMatches(start + 1, long, start + 1, rest - 1)
    } else {
        short.regionMatches(start, long, start + 1, rest)
    }
}

/** @agent claude-opus-5-6 */
internal fun isSameName(first: String, second: String): Boolean =
    isAlike(first, second) || spelled(first) == spelled(second)

/** @agent claude-opus-5-6 */
private fun spelled(name: String): String = name.replace(umlaut, "$1").removeSuffix("s")

/** @agent claude-opus-5-6 */
internal fun typos(first: String, second: String): Int {
    var row = List(second.length + 1) { it }
    first.forEachIndexed { at, letter ->
        row =
            second.foldIndexed(listOf(at + 1)) { to, next, other ->
                next + minOf(row[to] + if (letter == other) 0 else 1, row[to + 1] + 1, next[to] + 1)
            }
    }
    return row.last()
}

/** @agent claude-opus-5-6 */
internal fun vocabulary(text: String): Set<String> =
    plainWords(text.take(Details.LONGEST_TEXT))
        .filter { word -> word.length >= 4 && word.none { it.isDigit() } }
        .toSet()

private val figures = Regex("""[\doli.,/-]*\d[\doli.,/-]*""")
private val exact =
    Regex(
        """(?<![\p{L}\d])([\dolisbz]{1,2}\. ?[\dolisbz]{1,2}\. ?[2z][\dolisbz]{1,3}|""" +
            """[\dolisbz][\dolisbz.]*,[\dolisbz]{2})(?![\p{L}\d])"""
    )
private val misread = mapOf('o' to '0', 'l' to '1', 'i' to '1', 's' to '5', 'b' to '8', 'z' to '2')

/** @agent claude-opus-5-6 */
internal fun figured(plain: String): String {
    val dated =
        plain.replace(exact) { found ->
            val isNumber = found.value.count { it.isDigit() } > found.value.count { it.isLetter() }
            if (isNumber) found.value.map { misread[it] ?: it }.joinToString("") else found.value
        }
    return dated.replace(figures) { found ->
        val isWord = found.value.count { it.isLetter() } * 2 > found.value.count { it.isDigit() }
        val isPart = found.range.first > 0 && dated[found.range.first - 1].isLetter()
        val goesOn = dated.getOrNull(found.range.last + 1)?.isLetter() == true
        val last = found.value.indexOfLast { it.isDigit() }
        if (isWord || isPart || goesOn) return@replace found.value
        found.value
            .mapIndexed { at, sign -> misread[sign]?.takeIf { sign == 'o' || at < last } ?: sign }
            .joinToString("")
    }
}

private val known: Map<Char, List<String>> =
    ("rechnung rechnungsbetrag rechnungsdatum rechnungsnummer restbetrag gesamtbetrag gebuhr gutschrift guthaben " +
            "geehrte endbetrag eigenanteil empfanger eingezogen zahlbetrag zahlbar zahlung zahlungserinnerung " +
            "nachzahlung uberweisen uberweisung verwendungszweck vorauszahlung innerhalb spatestens lastschrift " +
            "lieferschein abgebucht abzuglich anzahlung angebot auftragsbestatigung bescheid bestatigung fallig " +
            "mahnung kostenvoranschlag kundigung widerspruch")
        .split(' ')
        .groupBy { it.first() }

private val torn = Regex("""\p{L}+[015]\p{L}+|\p{L}{6,}""")

/** @agent claude-opus-5-6 */
internal fun repaired(plain: String): String =
    plain.replace(torn) { found ->
        val word = found.value.replace('0', 'o').replace('1', 'l').replace('5', 's')
        val alike = known[word.first()].orEmpty().filter { it.length == word.length && isAlike(it, word) }
        alike.singleOrNull() ?: word.takeIf { it.length > 5 } ?: found.value
    }
