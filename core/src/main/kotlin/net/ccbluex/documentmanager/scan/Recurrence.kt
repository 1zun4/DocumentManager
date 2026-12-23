package net.ccbluex.documentmanager.scan

import net.ccbluex.documentmanager.sorting.isSameName
import net.ccbluex.documentmanager.sorting.plain

/** @agent claude-opus-5-6 */
public data class Recurrence(val text: String, val places: Map<Int, List<Area>>)

/** @agent claude-opus-5-6 */
public fun hidden(pages: Map<Int, List<PlacedWord>>, boxes: Map<Int, List<Area>>): List<PlacedWord> =
    pages.flatMap { (page, words) ->
        words.filter { word -> boxes[page].orEmpty().any { it.covers(word.area) } }
    }

/** @agent claude-opus-5-6 */
public fun recurrences(pages: Map<Int, List<PlacedWord>>, boxes: Map<Int, List<Area>>): List<Recurrence> {
    val ordinary = ordinary(pages.values.flatten())
    val phrases = pages.toSortedMap().flatMap { (page, words) -> phrases(words, boxes[page].orEmpty(), ordinary) }
    val found = linkedMapOf<String, Recurrence>()
    pages.toSortedMap().forEach { (page, words) ->
        val open = words.filterNot { word -> boxes[page].orEmpty().any { it.covers(word.area) } }.flatMap(::tokens)
        var at = 0
        while (at < open.size) {
            val match = phrases.mapNotNull { it.match(open, at) }.maxByOrNull { it.key.length }
            if (match == null) {
                at++
                continue
            }
            val areas = open.subList(at, at + match.length).map { it.word.area }.byLine()
            val known = found[match.key] ?: Recurrence(match.text.trim { !it.isLetterOrDigit() }, emptyMap())
            found[match.key] = known.copy(places = known.places + (page to known.places[page].orEmpty() + areas))
            at += match.length
        }
    }
    return found.values.toList()
}

/** @agent claude-opus-5-6 */
private class Token(val text: String, val word: PlacedWord) {
    val key = plain(text).filter { it.isLetterOrDigit() }

    val isCapital = text.first().isUpperCase()

    val isName = isCapital && text.count { it.isLetter() } >= 3

    val isShortName = isCapital && text.length == 2 && text.all { it.isLetter() }

    val hasDigit = text.any { it.isDigit() }

    val isMailbox = '@' in word.text.substringAfter(text)

    val isSolid = isName || isShortName || hasDigit || '@' in word.text
}

private val parts = Regex("""\d+(?:[.,]\d+)+|[\p{L}\p{N}]+""")
private val year = Regex("""(?:19|20)\d{2}""")
private val pronoun = Regex("""sie|ihnen|ihr(?:e[mnrs]?)?""")

/** @agent claude-opus-5-6 */
private fun tokens(word: PlacedWord): List<Token> = parts.findAll(word.text).map { Token(it.value, word) }.toList()

/** @agent claude-opus-5-6 */
private fun ordinary(words: List<PlacedWord>): Set<String> =
    words.mapNotNull { tokens(it).singleOrNull() }.filterNot { it.isCapital }.map { it.key }.toSet()

/** @agent claude-opus-5-6 */
private class Match(val key: String, val text: String, val length: Int)

/** @agent claude-opus-5-6 */
private class Phrase(private val tokens: List<Token>, private val ordinary: Set<String>) {
    private val names = buildSet {
        tokens.forEachIndexed { at, token ->
            val last = tokens.getOrNull(at - 1)?.takeIf { it in this && it.word.text.last().isLetter() }
            val canBeName = (token.isName || token.isShortName) && !pronoun.matches(token.key)
            if (canBeName && (last != null || token.key !in ordinary)) add(token)
        }
    }

    fun match(open: List<Token>, at: Int): Match? {
        val next = open[at].key
        return tokens.indices
            .filter { next.startsWith(tokens[it].key) || tokens[it].key.startsWith(next) }
            .mapNotNull { from -> run(from, open, at) }
            .maxByOrNull { it.key.length } ?: name(open[at])
    }

    private fun name(open: Token): Match? =
        tokens
            .firstOrNull { it.isName && open.isName && isSameName(it.key, open.key) && isTelling(listOf(it), open) }
            ?.let { Match(open.key, open.word.text, 1) }

    private fun run(from: Int, open: List<Token>, at: Int): Match? {
        val ours = StringBuilder(tokens[from].key)
        val theirs = StringBuilder(open[at].key)
        var ourEnd = from + 1
        var theirEnd = at + 1
        var match: Match? = null
        while (ours.startsWith(theirs) || theirs.startsWith(ours)) {
            if (ours.length == theirs.length) {
                val run = tokens.subList(from, ourEnd)
                if (isTelling(run, open[at])) match = Match(ours.toString(), run.shown(), theirEnd - at)
            }
            if (ours.length <= theirs.length) {
                ours.append(tokens.getOrNull(ourEnd++)?.key ?: break)
            } else {
                theirs.append(open.getOrNull(theirEnd++)?.key ?: break)
            }
        }
        return match
    }

    private fun isTelling(run: List<Token>, open: Token): Boolean {
        if (!run.first().isSolid || !run.last().isSolid) return false
        val key = run.joinToString("") { it.key }
        val isAimedAt = tokens.size <= 3 || run.size * 2 >= tokens.size
        return when {
            isAimedAt && run.any { it.isName } -> true
            tokens.size <= 2 && open.isCapital && run.all { it.isShortName } -> true
            run.size == 1 && isName(run.single(), open) -> true
            run.size > 1 && run.any { it.isMailbox } -> true
            run.zipWithNext().any { (one, next) -> isNamed(one, next) || isNamed(next, one) } -> true
            else -> key.count { it.isDigit() } >= 4 && !year.matches(key)
        }
    }

    private fun isName(token: Token, open: Token): Boolean {
        if (token !in names || !open.isCapital && token.key in ordinary) return false
        val at = tokens.indexOf(token)
        return tokens.size <= 6 || tokens.getOrNull(at - 1) in names || tokens.getOrNull(at + 1) in names
    }

    private fun isNamed(name: Token, beside: Token) = name in names && (beside in names || beside.hasDigit)

    private fun List<Token>.shown(): String = map { it.word }.distinct().joinToString(" ") { it.text }
}

/** @agent claude-opus-5-6 */
private fun phrases(words: List<PlacedWord>, boxes: List<Area>, ordinary: Set<String>): List<Phrase> {
    val phrases = mutableListOf<MutableList<PlacedWord>>()
    var last: PlacedWord? = null
    words.forEach { word ->
        val isHidden = boxes.any { it.covers(word.area) }
        if (isHidden) {
            if (last?.area?.isBeside(word.area) == true) phrases.last() += word else phrases += mutableListOf(word)
        }
        last = word.takeIf { isHidden }
    }
    return phrases.map { it.flatMap(::tokens) }.filter { it.isNotEmpty() }.map { Phrase(it, ordinary) }
}

/** @agent claude-opus-5-6 */
private fun List<Area>.byLine(): List<Area> {
    val lines = mutableListOf<Area>()
    distinct().forEach { area ->
        val last = lines.lastOrNull()
        if (last != null && last.isBeside(area)) lines[lines.lastIndex] = last union area else lines += area
    }
    return lines
}
