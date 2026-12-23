package net.ccbluex.documentmanager.sorting

import kotlin.math.max
import net.ccbluex.documentmanager.archive.Details

private val seam = Regex("""(?<=\p{Ll})(?=\p{Lu})""")
private val part = Regex("""\p{L}+|\p{N}+""")

/** @agent claude-opus-5-6 */
public class Secrets(hidden: String, copy: String) {
    private val hidden = apart(hidden)
    private val copy = apart(copy)
    private val readable = words(this.copy)
    private val words =
        words(this.hidden).filter { word -> word.length > if (word.any { it.isDigit() }) 2 else 1 }.toSet() - readable
    private val days = days(this.hidden) - days(this.copy)

    public fun without(text: String): String {
        val words = text.split(' ')
        val told = told(words)
        return words.filterIndexed { at, _ -> at !in told }.joinToString(" ").trim()
    }

    public fun without(details: Details): Details =
        details.copy(
            title = without(details.title),
            created = details.created?.takeUnless { it in days },
            correspondent = details.correspondent?.takeUnless(::isTold),
            type = details.type?.takeUnless(::isTold),
        )

    private fun isTold(text: String): Boolean = told(text.split(' ')).isNotEmpty()

    private fun told(words: List<String>): List<Int> {
        val apart = words.map(::apart)
        val text = apart.joinToString(" ")
        val parts = part.findAll(text).map { it.range }.toList()
        val runs = parts.indices.flatMap { from -> parts.drop(from).map { parts[from].first..it.last } }
        val told =
            runs.filter { isHidden(text.substring(it)) } +
                PrintedDate.all(text).filter { it.date in days }.map { it.range }
        val starts = apart.runningFold(0) { at, word -> at + word.length + 1 }
        return words.indices.filter { at ->
            isGlued(words[at]) || told.any { it.first < starts[at + 1] && it.last >= starts[at] }
        }
    }

    private fun isHidden(run: String): Boolean {
        if (run in readable) return false
        if (words.any { isSameName(it, run) || isMisread(it, run) }) return true
        val letters = run.filter { it.isLetterOrDigit() }.toList()
        if (letters.size < 4) return false
        val spaced = Regex("""(?<![\p{L}\p{N}])${letters.joinToString("""[^\p{L}\p{N}]*""")}(?![\p{L}\p{N}])""")
        return spaced in hidden && spaced !in copy
    }

    private fun isMisread(word: String, run: String): Boolean =
        run.all { it.isLetterOrDigit() } &&
            run.count { it.isLetter() } * 2 >= run.length &&
            typos(word, run) * 3 <= max(word.length, run.length)

    private fun isGlued(word: String): Boolean {
        val whole = plain(word)
        val isNoun = word.any { it.isUpperCase() } && word.any { it.isLowerCase() }
        return !isNoun && whole !in readable && words.any { it.length >= 4 && it in whole }
    }

    private fun apart(text: String) = plain(text.replace(seam, " "))

    private fun words(plain: String) = (plainWords(plain) + part.findAll(plain).map { it.value }).toSet()

    private fun days(plain: String) = PrintedDate.all(plain).map { it.date }.toSet()
}
