package net.ccbluex.documentmanager.sorting

import net.ccbluex.documentmanager.archive.Document

/** @agent claude-opus-5-6 */
internal class Imprints(papers: List<Document>, private val readers: Readers, private val isWhole: Boolean) {
    private val index = Index(papers, isForMany = true)

    private val names: Map<List<String>, List<Document>> =
        papers
            .filter { !it.details.correspondent.isNullOrBlank() }
            .groupBy {
                nameWords(it.details.correspondent.orEmpty())
            }

    private val spellings: Map<List<String>, String> = names.mapValues { (_, documents) ->
        documents.groupingBy { it.details.correspondent.orEmpty() }.eachCount().maxBy { it.value }.key
    }

    fun letterhead(letter: Letter): Found? = Letterhead(letter, readers).address

    fun of(letter: Letter, paper: String): Found? {
        val head = Letterhead(letter, readers)
        head.address
            ?.takeUnless { isWhole && !head.isOnTop && isCommon(it.name, paper) }
            ?.let {
                return Found(spellings[nameWords(it.name)] ?: it.name, it.clue)
            }
        if (!isWhole) return null
        return head.shop?.takeUnless { isCommon(it.name, paper) } ?: familiar(letter, paper)
    }

    fun named(title: String): String? {
        val words = nameWords(title)
        return names.keys
            .filter { it.isNotEmpty() && words.containsAll(it) && names.getValue(it).size > 1 }
            .maxByOrNull { it.size }
            ?.let(spellings::get)
    }

    private fun isCommon(name: String, paper: String): Boolean {
        val words = nameWords(name)
        val printing =
            index.printing(name).filter { it.document.id != paper && it.text.contains(name, ignoreCase = true) }
        val others = printing.count { entry ->
            val own = entry.sender?.let(::nameWords)
            own != null && own.none { it in words }
        }
        return others > 1 && others * 2 > printing.size
    }

    private fun familiar(letter: Letter, paper: String): Found? {
        val end = letter.salutation ?: 6
        val signed =
            letter.plain.indices.filter { closing.containsMatchIn(letter.plain[it]) }.flatMap { listOf(it + 1, it + 2) }
        val lines = ((0 until minOf(6, end)) + signed).mapNotNull { letter.lines.getOrNull(it) }.map(::nameWords)
        return lines
            .filter { it.isNotEmpty() && !readers.isReader(it) }
            .mapNotNull { words -> words.takeIf { names[it].orEmpty().count { other -> other.id != paper } > 1 } }
            .distinct()
            .singleOrNull()
            ?.let(spellings::get)
            ?.let { Found(it, Clue.KNOWN) }
    }

    private companion object {
        val closing =
            Regex("""^(mit )?(freundliche[nr]?|beste[nr]?|herzliche[nr]?|viele[nr]?) (grussen?|grusse|gruss)\b""")
    }
}
