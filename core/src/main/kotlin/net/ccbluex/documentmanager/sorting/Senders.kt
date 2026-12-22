package net.ccbluex.documentmanager.sorting

import net.ccbluex.documentmanager.archive.Document

internal val legalForms: Set<String> =
    "gmbh mbh ag se kg kgaa ohg ug ev eg gbr ltd limited inc llc plc co".split(' ').toSet()

private val fillers = "der die das des dem den und fur the of and for e v a g".split(' ').toSet()

/** @agent claude-opus-5-6 */
internal class Senders(library: List<Document>) {
    private val earlier =
        library.filter { !it.details.correspondent.isNullOrBlank() }.groupBy { it.details.correspondent }

    private val names =
        earlier.map { (name, documents) -> Name(name.orEmpty(), documents) }.filter { it.words.isNotEmpty() }

    private val shared: Set<String> =
        names.flatMap { it.words.toSet() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    fun documents(sender: String): List<Document> = earlier[sender].orEmpty()

    fun of(letter: Letter): String? {
        val head = Letterhead(letter)
        val scores =
            names
                .filterNot { name -> name.words.any { it in letter.readers } }
                .map { it to head.score(it, shared) }
                .filter { it.second >= 4 }
                .sortedWith(compareBy({ -it.second }, { -it.first.words.size }, { -it.first.documents.size }))
        val (best, score) = scores.firstOrNull() ?: return head.name
        val rival = scores.drop(1).firstOrNull { (other, _) -> !best.words.containsAll(other.words) }
        return best.name.takeIf { rival == null || score >= rival.second * 1.25 }
    }

    /** @agent claude-opus-5-6 */
    class Name(val name: String, val documents: List<Document>) {
        val words: List<String> = nameWords(name)
        val aliases: List<List<String>> =
            (listOf(words) + documents.mapNotNull { it.details.payment?.recipient }.distinct().map(::nameWords))
                .filter {
                    it.isNotEmpty()
                }
        val accounts: Set<String> = documents.mapNotNull { it.details.payment?.iban?.value }.toSet()
    }
}

/** @agent claude-opus-5-6 */
private fun nameWords(name: String): List<String> = plainWords(name).filter { it !in legalForms && it !in fillers }

/** @agent claude-opus-5-6 */
private class Letterhead(private val letter: Letter) {
    private val lines = letter.wordsByLine.map { line -> line.filter { it !in fillers } }
    private val end = letter.salutation ?: minOf(20, lines.size)
    private val places = letter.plain.flatMap { place.findAll(it).map { found -> found.groupValues[1] } }.toSet()
    private val addresses = letter.plain.map { zip.containsMatchIn(it) }
    private val domains = letter.plain.flatMap { web.findAll(it).map { found -> flat(found.value) } }
    private val accounts = letter.plain.joinToString("").filter { it.isLetterOrDigit() }.uppercase()

    fun score(name: Senders.Name, shared: Set<String>): Double {
        val whole = name.aliases.maxOf(::seen)
        val rare = name.words.filter { it.length >= 5 && it !in shared && it !in places }
        val part = if (rare.isEmpty()) 0.0 else seen(listOf(rare.maxBy { it.length })) / 2
        val site = if ((rare + name.words.joinToString("")).any { word -> isSite(word) }) 3.0 else 0.0
        val account = if (name.accounts.any { it in accounts }) 5.0 else 0.0
        return maxOf(whole, part) + account + if (maxOf(whole, part) > 0) site else 0.0
    }

    private fun isSite(word: String): Boolean = word.length >= 5 && domains.any { flat(word) in it }

    private fun seen(words: List<String>): Double {
        val places = lines.indices.mapNotNull { index -> position(words, lines[index])?.let { index to it } }
        val (addressed, others) = places.partition { addresses[it.first] }
        val (top, body) = others.partition { it.first < end }
        val isAddressee = addressed.isEmpty() && body.isEmpty() && !letter.isReceipt && top.all { isAddress(it.first) }
        if (isAddressee || addressed.isEmpty() && top.isEmpty()) return 0.0
        return best(addressed, 4.0, 1.5) + best(top, 4.0, 1.5) + best(body, 1.5, 0.5)
    }

    private fun best(places: List<Pair<Int, Int>>, atStart: Double, later: Double): Double =
        places.maxOfOrNull { if (it.second == 0) atStart else later } ?: 0.0

    private fun isAddress(index: Int): Boolean =
        (index + 1..index + 3).any { city.containsMatchIn(letter.plain.getOrNull(it).orEmpty()) }

    private fun position(words: List<String>, line: List<String>): Int? =
        line.indices.firstOrNull { start -> isSpread(words, line, start) || isTorn(words, line, start) }

    private fun isSpread(words: List<String>, line: List<String>, start: Int): Boolean {
        if (!isAlike(line[start], words.first())) return false
        val rest = line.subList(start, minOf(line.size, start + words.size + 2)).iterator()
        return words.all { word -> rest.asSequence().any { isAlike(it, word) } }
    }

    private fun isTorn(words: List<String>, line: List<String>, start: Int): Boolean {
        val name = words.joinToString("")
        if (name.length < 6 || !name.startsWith(line[start]) && !line[start].startsWith(name)) return false
        return line.drop(start).take(words.size + 2).joinToString("").startsWith(name)
    }

    val name: String?
        get() = (returned() ?: paid() ?: shop())?.let(::short)

    private fun returned(): String? {
        val others = letter.lines.indices.filterNot { addresses[it] }.map { words(letter.lines[it]) }
        return letter.lines.indices
            .filter { address.containsMatchIn(letter.plain[it]) }
            .mapNotNull { index ->
                val line = words(letter.lines[index])
                val count =
                    others.maxOfOrNull { other -> line.zip(other).takeWhile { it.first == it.second }.size } ?: 0
                line.take(count).takeIf { it.size < line.size - 2 }?.joinToString(" ")
            }
            .filter(::isName)
            .maxByOrNull { it.length }
    }

    private fun words(line: String): List<String> = line.split(' ').map { it.trimEnd(',', ';') }

    private fun paid(): String? {
        val payee = PaymentRequest(letter).payee ?: return null
        val isFirm = plainWords(payee).any { it in legalForms }
        return payee.takeIf { isFirm && isName(it) && letter.lines.count { line -> payee in line } > 1 }
    }

    private fun shop(): String? =
        letter.lines
            .take(8)
            .windowed(3)
            .firstOrNull { (_, street, city) -> street(plain(street)) && zip.containsMatchIn(plain(city)) }
            ?.first()
            ?.takeIf { letter.isReceipt && isName(it) }

    private fun street(plain: String): Boolean = Regex("""\p{L}{3,}.* \d{1,4} ?[a-z]?""").matches(plain)

    private fun isName(text: String): Boolean {
        val words = plainWords(text)
        return text.length in 4..60 &&
            words.any { it.length >= 4 && it !in legalForms } &&
            text.none { it.isDigit() || it == ':' || it == '@' } &&
            words.none { it in letter.readers }
    }

    private fun short(name: String): String? =
        name
            .split(' ')
            .dropLastWhile { word -> plainWords(word).all { it in legalForms || it.length == 1 } }
            .joinToString(" ")
            .trim(' ', ',', '&', '·', '-')
            .ifEmpty { null }

    private fun flat(text: String): String =
        plain(text).replace("ae", "a").replace("oe", "o").replace("ue", "u").filter { it.isLetterOrDigit() }

    private companion object {
        val city = Regex("""^\d{5} \p{L}""")
        val zip = Regex("""(?<!\d)\d{5} \p{L}""")
        val address = Regex("""(?<!\d)\d{5,8} \p{L}""")
        val place = Regex("""(?<!\d)\d{5} (\p{L}+)""")
        val web = Regex("""(?<=@|www\.)[\w.-]+""")
    }
}
