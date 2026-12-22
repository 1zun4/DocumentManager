package net.ccbluex.documentmanager.sorting

import java.text.Normalizer
import net.ccbluex.documentmanager.archive.Details

private val marks = Regex("""\p{M}+""")
private val gaps = Regex("""[^\p{L}\p{N}]+""")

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
internal fun vocabulary(text: String): Set<String> =
    plainWords(text.take(Details.LONGEST_TEXT))
        .filter { word -> word.length >= 4 && word.none { it.isDigit() } }
        .toSet()
