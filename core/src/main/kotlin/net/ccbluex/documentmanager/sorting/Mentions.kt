package net.ccbluex.documentmanager.sorting

import net.ccbluex.documentmanager.archive.Document

/** @agent claude-opus-5-6 */
internal class Mentions(documents: Map<String, List<Document>>) {
    private val texts =
        documents.mapValues { (_, letters) -> letters.mapNotNull { it.details.text } }.filterValues { it.isNotEmpty() }

    private val many = maxOf(4, texts.size / 12)

    fun isCommon(name: String): Boolean =
        texts.entries
            .asSequence()
            .filter { (sender, letters) -> sender != name && letters.any { it.names(name) } }
            .take(many)
            .count() == many

    fun isPrinted(name: String): Boolean = texts.values.any { letters -> letters.any { it.names(name) } }

    val isEmpty: Boolean
        get() = texts.isEmpty()

    fun owner(mark: String): String? {
        val isName = mark.none { it.isDigit() } && ' ' in mark
        val counts =
            texts.mapValues { (_, letters) -> letters.count { it.names(mark, isName) } }.filterValues { it > 0 }
        val (sender, count) = counts.maxByOrNull { it.value } ?: return null
        val isUsual = count * 3 >= texts.getValue(sender).size
        return sender.takeIf { isUsual && count * 5 >= counts.values.sum() * 4 }
    }

    private fun String.names(name: String, isHeading: Boolean = false): Boolean =
        generateSequence(indexOf(name)) { indexOf(name, it + name.length) }
            .takeWhile { it >= 0 }
            .any { at ->
                val isWhole =
                    getOrNull(at - 1)?.isLetterOrDigit() != true &&
                        getOrNull(at + name.length)?.isLetterOrDigit() != true
                isWhole && (!isHeading || isHeading(at))
            }

    private fun String.isHeading(at: Int): Boolean {
        val before = (at - 1 downTo 0).firstOrNull { this[it] == '\n' || !this[it].isWhitespace() }
        return before == null || this[before] == '\n'
    }
}
