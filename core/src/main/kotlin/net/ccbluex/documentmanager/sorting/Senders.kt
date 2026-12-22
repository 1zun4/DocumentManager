package net.ccbluex.documentmanager.sorting

import net.ccbluex.documentmanager.archive.Document

internal val legalForms: Set<String> =
    "gmbh mbh ag se kg kgaa ohg ug ev eg gbr ltd limited inc llc plc co".split(' ').toSet()

private val fillers = "der die das des dem den und fur the of and for e v a g".split(' ').toSet()

/** @agent claude-opus-5-6 */
internal class Senders(library: List<Document>) {
    private val earlier =
        library.filter { !it.details.correspondent.isNullOrBlank() }.groupBy { it.details.correspondent.orEmpty() }

    private val names = earlier.map { (name, documents) -> Name(name, documents) }.filter { it.words.isNotEmpty() }

    private val shared: Set<String> =
        names.flatMap { it.words.toSet() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    private val mentions = Mentions(earlier)

    fun documents(sender: String): List<Document> = earlier[sender].orEmpty()

    fun of(letter: Letter): String? {
        val head = Letterhead(letter)
        val seen =
            names
                .filterNot { name -> name.words.any { it in letter.readers } }
                .map { it to head.sight(it, shared) }
                .filter { (_, sight) -> sight.score >= 4 }
        val (common, known) = seen.partition { (name, _) -> mentions.isCommon(name.printed) }
        val (best, sight) = first(known) ?: (null to null)
        if (best != null && sight?.isSure == true) return best.name
        val printed = head.name?.takeIf { name -> common.none { nameWords(name).containsAll(it.first.words) } }
        val traced = traced(head.marks + listOfNotNull(printed), common.map { it.first.name })
        return when {
            traced != null -> traced
            best != null -> best.name.takeIf { !mentions.isEmpty || letter.isReceipt || sight?.isAnchored == true }
            printed != null -> printed.takeUnless { mentions.isEmpty && names.isNotEmpty() || mentions.isPrinted(it) }
            else -> common.singleOrNull { it.second.isSure }?.first?.name
        }
    }

    private fun first(seen: List<Pair<Name, Sight>>): Pair<Name, Sight>? {
        val best = seen.maxWithOrNull(compareBy({ it.second.score }, { it.first.words.size })) ?: return null
        val rivals = seen.filter { (name, sight) ->
            sight.score * 2 >= best.second.score && !best.first.words.containsAll(name.words)
        }
        return (rivals + best).minBy { it.second.line }
    }

    private fun traced(marks: List<String>, common: List<String>): String? {
        val owners =
            marks.distinct().mapNotNull(mentions::owner).filterNot { it in common }.groupingBy { it }.eachCount()
        val best = owners.maxByOrNull { it.value } ?: return null
        return best.key.takeIf { best.value * 2 > owners.values.sum() }
    }

    /** @agent claude-opus-5-6 */
    class Sight(val score: Double, val line: Int, val isSure: Boolean, val isAnchored: Boolean)

    /** @agent claude-opus-5-6 */
    class Name(val name: String, val documents: List<Document>) {
        val words: List<String> = nameWords(name)
        val printed: String = short(name)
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
private fun short(name: String): String =
    name
        .split(' ')
        .dropLastWhile { word -> plainWords(word).all { it in legalForms || it.length == 1 } }
        .joinToString(" ")
        .trim(' ', ',', '&', '·', '-')

/** @agent claude-opus-5-6 */
private class Letterhead(private val letter: Letter) {
    private val lines = letter.wordsByLine.map { line -> line.filter { it !in fillers } }
    private val end = letter.salutation ?: minOf(20, lines.size)
    private val places = letter.plain.flatMap { place.findAll(it).map { found -> found.groupValues[1] } }.toSet()
    private val addresses = letter.plain.map { zip.containsMatchIn(it) }
    private val domains = letter.plain.flatMap { web.findAll(it).map { found -> flat(found.value) } }
    private val accounts = letter.plain.joinToString("").filter { it.isLetterOrDigit() }.uppercase()

    val marks: List<String> by lazy {
        val firms = letter.lines.flatMap { line -> firm.findAll(line).map { it.groupValues[1].trim() } }
        val numbers =
            letter.lines.indices.mapNotNull { index ->
                val label = customer.find(letter.plain[index]) ?: return@mapNotNull null
                val rest = letter.lines[index].drop(label.range.last + 1).ifBlank { letter.value(index).orEmpty() }
                number.find(rest)?.value?.trim()?.takeIf { text -> text.count { it.isDigit() } >= 6 }
            }
        val signs = letter.lines.flatMap { line -> sign.findAll(line).map { it.value.trimEnd('.') } }
        (firms + numbers + signs).distinct().take(24)
    }

    fun sight(name: Senders.Name, shared: Set<String>): Senders.Sight {
        val whole = name.aliases.map(::seen).maxBy { it.score }
        val rare = name.words.filter { it.length >= 5 && it !in shared && it !in places }
        val part = rare.maxByOrNull { it.length }?.let { seen(listOf(it)) }
        val best = if (part != null && part.score / 2 > whole.score) part else whole
        val score = if (best === whole) whole.score else best.score / 2
        val site = if (score > 0 && (rare + name.words.joinToString("")).any(::isSite)) 3.0 else 0.0
        val account = if (name.accounts.any { it in accounts }) 5.0 else 0.0
        return Senders.Sight(
            score = score + account + site,
            line = best.line,
            isSure = best === whole && best.isSure || account > 0,
            isAnchored = best.isAnchored || site > 0 || account > 0,
        )
    }

    private fun isSite(word: String): Boolean = word.length >= 5 && domains.any { flat(word) in it }

    private fun seen(words: List<String>): Senders.Sight {
        val name = words.joinToString("")
        val places = lines.indices.mapNotNull { index -> position(words, lines[index], name)?.let { index to it } }
        val (addressed, others) = places.partition { addresses[it.first] }
        val (top, body) = others.partition { it.first < end }
        val isAddressee = addressed.isEmpty() && body.isEmpty() && !letter.isReceipt && top.all { isAddress(it.first) }
        if (isAddressee || addressed.isEmpty() && top.isEmpty()) {
            return Senders.Sight(0.0, lines.size, isSure = false, isAnchored = false)
        }
        val address = best(addressed, 4.0, 1.5)
        val head = best(top, 4.0, 1.5)
        val line = (addressed + top).minOf { it.first }
        return Senders.Sight(
            score = address + head + best(body, 1.5, 0.5),
            line = line,
            isSure = address + head >= 8,
            isAnchored = address > 0 || top.any { !isAddress(it.first) },
        )
    }

    private fun best(places: List<Pair<Int, Int>>, atStart: Double, later: Double): Double =
        places.maxOfOrNull { if (it.second == 0) atStart else later } ?: 0.0

    private fun isAddress(index: Int): Boolean =
        (index + 1..index + 3).any { city.containsMatchIn(letter.plain.getOrNull(it).orEmpty()) }

    private fun position(words: List<String>, line: List<String>, name: String): Int? =
        line.indices.firstOrNull { start -> isSpread(words, line, start) || isTorn(name, words.size, line, start) }

    private fun isSpread(words: List<String>, line: List<String>, start: Int): Boolean {
        if (!isAlike(line[start], words.first())) return false
        val rest = line.subList(start, minOf(line.size, start + words.size + 2)).iterator()
        return words.all { word -> rest.asSequence().any { isAlike(it, word) } }
    }

    private fun isTorn(name: String, count: Int, line: List<String>, start: Int): Boolean {
        if (name.length < 6 || !name.startsWith(line[start]) && !line[start].startsWith(name)) return false
        return line.drop(start).take(count + 2).joinToString("").startsWith(name)
    }

    val name: String?
        get() = (returned() ?: paid() ?: shop())?.let(::short)?.ifEmpty { null }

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

    private fun flat(text: String): String =
        plain(text).replace("ae", "a").replace("oe", "o").replace("ue", "u").filter { it.isLetterOrDigit() }

    private companion object {
        val city = Regex("""^\d{5} \p{L}""")
        val zip = Regex("""(?<!\d)\d{5} \p{L}""")
        val address = Regex("""(?<!\d)\d{5,8} \p{L}""")
        val place = Regex("""(?<!\d)\d{5} (\p{L}+)""")
        val firm =
            Regex(
                """((?:\p{Lu}[\p{L}\d\&.-]*,? (?:& |und |and |für |of )?){1,5})""" +
                    """(?=(?:GmbH|AG|KG|SE|UG|Ltd|Limited|Inc|LLC|PLC|B\.V\.|S\.à|S\.A\.|""" +
                    """e\. ?V\.|eG|GbR|mbH)(?!\p{L}))"""
            )
        val customer =
            Regex(
                """(kunden|vertrags|mitglieds|versicherungs|customer|account|contract|""" +
                    """client)\p{L}*[ -]?(nummer|nr\.?|no\.?|number|konto)?\s?:?"""
            )
        val number = Regex("""[\p{Lu}\d][\p{Lu}\d ./-]{5,}""")
        val sign =
            Regex(
                """\b[A-Z]{2}U?\d{8,10}\b|\bHR[AB] ?\d{3,6}\b|""" +
                    """\b[A-Z]{2}\d{2}(?: ?[\dA-Z]{4}){3,7}(?: ?[\dA-Z]{1,3})?\b|""" +
                    """(?<=@|www\.)[\w-]+(?:\.[\w-]+)*\.[a-z]{2,}"""
            )
        val web = Regex("""(?<=@|www\.)[\w.-]+""")
    }
}
