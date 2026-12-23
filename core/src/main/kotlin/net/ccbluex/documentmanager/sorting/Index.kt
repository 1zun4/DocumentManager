package net.ccbluex.documentmanager.sorting

import java.util.BitSet
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document

/** @agent claude-opus-5-6 */
internal class Index(library: List<Document>, isForMany: Boolean) {
    /** @agent claude-opus-5-6 */
    class Entry(val document: Document, val text: String) {
        val sender: String?
            get() = document.details.correspondent?.ifBlank { null }
    }

    val entries: List<Entry> = library.mapNotNull { document ->
        document.details.text?.take(Details.LONGEST_TEXT)?.let { Entry(document, it) }
    }

    private val words: Words? = if (isForMany) Words(entries.map { it.text }) else null

    private val places: Map<String, Int> = entries.withIndex().associate { (at, entry) -> entry.document.id to at }

    fun printing(mark: String): List<Entry> = words?.all(plainWords(mark))?.map(entries::get) ?: entries

    fun likeness(document: Document, letter: Letter): Double {
        val at = places[document.id] ?: return 0.0
        val vocabulary = letter.vocabulary
        val (count, shared) =
            words?.compare(at, vocabulary)
                ?: vocabulary(entries[at].text).let { own -> own.size to own.count { it in vocabulary } }
        return if (count < 20) 0.0 else shared.toDouble() / (count + vocabulary.size - shared)
    }

    /** @agent claude-opus-5-6 */
    private class Words(texts: List<String>) {
        private val numbers = HashMap<String, Int>()
        private val others = BitSet()
        private val lines = texts.map(::numbered)
        private val starts = IntArray(numbers.size + 1)
        private val places: IntArray
        private var last: Pair<Set<String>, BitSet> = emptySet<String>() to BitSet()

        init {
            lines.forEach { line -> line.forEach { starts[it + 1]++ } }
            for (word in 1 until starts.size) starts[word] += starts[word - 1]
            places = IntArray(starts.last())
            val next = starts.copyOf()
            lines.forEachIndexed { at, line -> line.forEach { places[next[it]++] = at } }
        }

        private fun numbered(text: String): IntArray =
            plainWords(text)
                .mapTo(HashSet()) { word ->
                    numbers.getOrPut(word) {
                        if (word.length < 4 || word.any(Char::isDigit)) others.set(numbers.size)
                        numbers.size
                    }
                }
                .toIntArray()

        fun all(words: List<String>): List<Int> {
            val known = words.map { numbers[it] ?: return emptyList() }
            val rarest = known.minByOrNull { starts[it + 1] - starts[it] } ?: return emptyList()
            return places.slice(starts[rarest] until starts[rarest + 1])
        }

        fun compare(at: Int, vocabulary: Set<String>): Pair<Int, Int> {
            if (last.first !== vocabulary) {
                val marked = BitSet(numbers.size)
                vocabulary.forEach { word -> numbers[word]?.let(marked::set) }
                last = vocabulary to marked
            }
            return lines[at].count { !others[it] } to lines[at].count { last.second[it] }
        }
    }
}
