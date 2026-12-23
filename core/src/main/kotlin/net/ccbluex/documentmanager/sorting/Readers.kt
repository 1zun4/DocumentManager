package net.ccbluex.documentmanager.sorting

import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.payment.Iban

/** @agent claude-opus-5-6 */
internal class Readers(library: List<Document>) {
    private val texts = library.mapNotNull { document -> document.details.text?.let { document to it } }

    private val addressees = texts.flatMap { (document, text) ->
        Address.all(text).map { it to document.details.correspondent }
    }

    private val homes: Set<String> =
        addressees
            .groupBy({ (address, _) -> address.home }, { (_, sender) -> sender })
            .filterValues { senders -> senders.filterNotNull().distinct().size >= 3 }
            .keys

    private val words: Set<String> =
        (addressees
            .filter { (address, _) -> address.home in homes }
            .flatMap { (address, sender) -> address.names.flatMap(::plainWords).map { it to sender } }
            .groupBy({ it.first }, { it.second })
            .filter { (word, senders) ->
                senders.filterNotNull().filterNot { word in plainWords(it) }.distinct().size >= 3
            }
            .keys + texts.flatMap { (_, text) -> returned(text) }.flatMap(::plainWords)) - forms

    val towns: Set<String> = texts.flatMap { (_, text) -> towns(text.lineSequence().map(::plain).asIterable()) }.toSet()

    val accounts: Set<Iban> =
        texts
            .flatMap { (_, text) -> own.findAll(text).mapNotNull { Iban.parse(it.groupValues[1]) } }
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys

    private fun returned(text: String): List<String> {
        if (homes.isEmpty()) return emptyList()
        return text
            .lineSequence()
            .take(45)
            .flatMap { it.trim().split(gap) }
            .filter(::isFromHome)
            .toList()
            .map {
                it.split(separator).first()
            }
    }

    fun writes(text: String): String? {
        val blocks = Address.all(text.lineSequence().take(16).joinToString("\n"))
        val own = blocks.firstOrNull()?.takeIf { it.home in homes && blocks.any { other -> other.home !in homes } }
        return own?.names?.firstOrNull()
    }

    fun isReader(name: List<String>): Boolean = name.any { it in words } && name.all { it in words || it in forms }

    fun isFromHome(line: String): Boolean {
        val zip = postcode.find(line) ?: return false
        val parts = line.take(zip.range.first).split(separator).filter { it.isNotBlank() }
        return parts.size > 1 && "${plain(parts.last().trim())} ${zip.value.filter(Char::isDigit)}" in homes
    }

    /** @agent claude-opus-5-6 */
    class Address(val names: List<String>, val home: String) {
        companion object {
            fun all(text: String): List<Address> {
                val cells = text.lineSequence().take(45).map { it.trim().split(gap).first() }.toList()
                val plain = cells.map { if (it.any(Char::isDigit)) plain(it) else "" }
                return cells.indices
                    .filter { city.matches(plain[it]) }
                    .mapNotNull { at ->
                        val street =
                            (at - 1 downTo maxOf(0, at - 3)).firstOrNull { Subject.street.matches(plain[it]) }
                                ?: return@mapNotNull null
                        val names =
                            cells.subList(maxOf(0, street - 3), street).takeLastWhile { name ->
                                name.length in 4..60 && name.none { it.isDigit() || it == ':' || it == '@' }
                            }
                        Address(names, "${plain[street]} ${plain[at].filter(Char::isDigit)}")
                    }
            }
        }
    }

    companion object {
        private val gap = Regex("""\s{3,}|\t|\f""")
        private val city = Regex("""(d ?-? ?)?\d{5} \p{L}[\p{L} .()/-]*""")
        private val forms =
            "frau herr herrn familie eheleute firma und an die den das der eltern von zu handen co".split(' ')
        private val own =
            Regex(
                """(?i)(?:\bihr(?:em|es|e|er)? konto|[üu]berwiesen auf|\byour (?:bank )?account)[^\n]{0,40}?""" +
                    """\b([A-Z]{2}\d{2}(?: ?[\dA-Z]{4}){3,7}(?: ?[\dA-Z]{1,3})?)"""
            )
        private val town =
            Regex("""(?<!\d)(?:\d{5}|\b(?:at?|ch|l|nl|b) ?- ?\d{4}) (\p{L}[\p{L}./-]*(?: \p{L}[\p{L}./-]*){0,2})""")

        fun towns(lines: Iterable<String>): List<String> =
            lines
                .flatMap { line -> town.findAll(line).map { it.groupValues[1] } }
                .flatMap { place ->
                    val words = plainWords(place)
                    words.indices.map { words.take(it + 1).joinToString(" ") }
                }

        val postcode = Regex("""(?<!\d)(?:(?:D ?[-–]? ?)?\d{5}|\b(?:AT?|CH|L|NL|B)[ -]{1,3}\d{4}) \p{L}""")
        val separator = Regex("""\s*[·•|;,]\s*|\s+[-–]\s+""")
    }
}
