package net.ccbluex.documentmanager.sorting

import kotlin.math.abs
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.payment.Iban

internal val legalForms: Set<String> =
    "gmbh mbh gesmbh ag se kg kgaa ohg ug ev eg gbr ltd limited inc llc plc co".split(' ').toSet()

private val fillers = "der die das des dem den und fur the of and for e v a g".split(' ').toSet()

/** @agent claude-opus-5-6 */
internal class Found(val name: String, val clue: Clue)

/** @agent claude-opus-5-6 */
internal enum class Clue {
    KNOWN,
    MARK,
    RETURN_ADDRESS,
    PAYEE,
    SHOP,
    HEADING,
    FOOTER,
    FILE_NAME,
    INVOICE,
}

/** @agent claude-opus-5-6 */
internal class Senders
private constructor(
    val readers: Readers,
    val index: Index,
    private val earlier: Map<String, List<Document>>,
    private val names: Map<String, Name>,
    except: String?,
) {
    private val shared: Set<String> =
        names.values.flatMap { it.words.toSet() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    private val mentions = Mentions(index, except, earlier.keys)

    fun without(document: Document): Senders {
        val sender = document.details.correspondent.orEmpty()
        val left = earlier[sender].orEmpty().filterNot { it.id == document.id }
        val documents = if (left.isEmpty()) earlier - sender else earlier + (sender to left)
        val names = if (left.isEmpty()) names - sender else names + (sender to Name(sender, left))
        return Senders(readers, index, documents, names, document.id)
    }

    fun documents(sender: String): List<Document> = earlier[sender].orEmpty()

    fun isOwn(letter: Letter, sender: String?): Boolean =
        sender != null && readers.isReader(nameWords(sender)) || writes(letter) != null

    fun writes(letter: Letter): String? {
        val head = Letterhead(letter, readers)
        val isForeign = head.home == null && head.returned != null
        return if (isForeign) null else head.home ?: readers.writes(letter.rows.joinToString("\n"))
    }

    fun of(letter: Letter, isFamiliar: Boolean = false): Found? {
        val head = Letterhead(letter, readers)
        val seen =
            names.values
                .filter { it.words.isNotEmpty() }
                .filterNot { name -> isAddressed(name, letter, head) }
                .map { it to head.sight(it, shared) }
                .filter { (_, sight) -> sight.score >= 4 }
        val (common, known) = seen.partition { (name, _) -> mentions.isCommon(name.printed) }
        val (best, sight) = first(known) ?: (null to null)
        if (best != null && sight?.isSure == true) return Found(best.name, Clue.KNOWN)
        val printed = head.printed?.takeIf { found -> common.none { isPart(it.first.words, found.name) } }
        val isNew = printed != null && !(mentions.isEmpty && names.isNotEmpty()) && !mentions.isPrinted(printed.name)
        val traced = traced(head, listOfNotNull(printed?.name), common.map { it.first.name })
        return when {
            traced != null -> Found(traced, Clue.MARK)
            best != null ->
                Found(best.name, Clue.KNOWN).takeIf {
                    !mentions.isEmpty || letter.isReceipt || sight?.isAnchored == true
                }
            printed != null -> printed.takeIf { isNew && !isFamiliar }
            else -> common.singleOrNull { it.second.isSure }?.let { Found(it.first.name, Clue.KNOWN) }
        }
    }

    fun named(title: String): String? {
        val words = nameWords(title)
        return names.values
            .filter { it.words.isNotEmpty() && words.containsAll(it.words) }
            .maxByOrNull { it.words.size }
            ?.name
    }

    private fun isAddressed(name: Name, letter: Letter, head: Letterhead): Boolean =
        name.words.any { it in letter.readers } ||
            readers.isReader(name.words) && head.origins.none { isPart(name.words, it.name) }

    private fun isPart(words: List<String>, name: String): Boolean = nameWords(name).containsAll(words)

    private fun first(seen: List<Pair<Name, Sight>>): Pair<Name, Sight>? {
        val best = seen.maxWithOrNull(compareBy({ it.second.score }, { it.first.words.size })) ?: return null
        val rivals = seen.filter { (name, sight) ->
            sight.score * 2 >= best.second.score && !best.first.words.containsAll(name.words)
        }
        return (rivals + best).minBy { it.second.line }
    }

    private fun traced(head: Letterhead, printed: List<String>, common: List<String>): String? {
        val marks = head.signs.filterNot { Iban.parse(it) in readers.accounts } + head.firms + printed
        val owners =
            marks.distinct().mapNotNull(mentions::owner).filterNot { it in common }.groupingBy { it }.eachCount()
        val best = owners.maxByOrNull { it.value } ?: return null
        return best.key.takeIf { best.value * 2 > owners.values.sum() }
    }

    companion object {
        fun of(library: List<Document>, readers: Readers, isForMany: Boolean): Senders {
            val earlier =
                library
                    .filter { !it.details.correspondent.isNullOrBlank() }
                    .groupBy { it.details.correspondent.orEmpty() }
            return Senders(
                readers = readers,
                index = Index(library, isForMany),
                earlier = earlier,
                names = earlier.mapValues { (name, documents) -> Name(name, documents) },
                except = null,
            )
        }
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
internal fun nameWords(name: String): List<String> = plainWords(name).filter { it !in legalForms && it !in fillers }

/** @agent claude-opus-5-6 */
internal fun short(name: String): String =
    name
        .split(' ')
        .dropLastWhile { word -> plainWords(word).all { it in legalForms || it.length == 1 } }
        .joinToString(" ")
        .trim(' ', ',', '&', '·', '-')

/** @agent claude-opus-5-6 */
internal class Letterhead(private val letter: Letter, private val readers: Readers) {
    private val lines = letter.wordsByLine.map { line -> line.filter { it !in fillers } }
    private val vocabulary = lines.flatten().toSet()
    private val present = HashMap<String, Boolean>()
    private val end = letter.salutation ?: minOf(20, lines.size)
    private val towns = Readers.towns(letter.plain).toSet()
    private val places = letter.plain.flatMap { place.findAll(it).map { found -> found.groupValues[1] } }.toSet()
    private val addresses = letter.plain.map { zip.containsMatchIn(it) }
    private val domains = letter.plain.flatMap { web.findAll(it).map { found -> flat(found.value) } }
    private val accounts = letter.plain.joinToString("").filter { it.isLetterOrDigit() }.uppercase()

    val firms: List<String> by lazy {
        letter.lines.flatMap { line -> firm.findAll(line).map { it.groupValues[1].trim() } }.distinct().take(12)
    }

    val signs: List<String> by lazy {
        val numbers =
            letter.lines.indices.mapNotNull { index ->
                val label = customer.find(letter.plain[index]) ?: return@mapNotNull null
                val rest = letter.lines[index].drop(label.range.last + 1).ifBlank { letter.value(index).orEmpty() }
                number.find(rest)?.value?.trim()?.takeIf { text -> text.count { it.isDigit() } >= 6 }
            }
        val signs = letter.lines.flatMap { line -> sign.findAll(line).map { it.value.trimEnd('.') } }
        (numbers + signs).distinct().take(24)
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

    private fun isThere(word: String, name: String): Boolean =
        present.getOrPut(word) { word in vocabulary || word.length >= 6 && vocabulary.any { isAlike(it, word) } } ||
            name.length >= 6 && vocabulary.any { name.startsWith(it) || it.startsWith(name) }

    private fun seen(words: List<String>): Senders.Sight {
        val name = words.joinToString("")
        val near = if (isThere(words.first(), name)) lines.indices else IntRange.EMPTY
        val places = near.mapNotNull { index -> position(words, lines[index], name)?.let { index to it } }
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

    /** @agent claude-opus-5-6 */
    class Origin(val index: Int, val name: String)

    val origins: List<Origin> by lazy {
        letter.lines.indices.mapNotNull { index -> origin(index)?.let { Origin(index, it) } }
    }

    val home: String?
        get() =
            origins
                .firstOrNull { it.index < end && readers.isFromHome(letter.lines[it.index]) && isAbove(it.index) }
                ?.name

    private val origin: Origin? by lazy {
        origins.firstOrNull { isName(it.name) && (isAbove(it.index) || isRepeated(it.name, it.index, 1)) }
    }

    val isOnTop: Boolean
        get() = origin?.let { letter.rowOf(it.index) < 9 } == true

    val returned: String? by lazy { origin?.let { origin -> short(brand(origin) ?: origin.name) } }

    private fun brand(origin: Origin): String? {
        val index =
            letter.lines.indices.take(3).firstOrNull { it < origin.index && isName(letter.lines[it]) } ?: return null
        val words = nameWords(letter.lines[index])
        if (words.size > 3 || words.any { it in nameWords(origin.name) }) return null
        val count = letter.wordsByLine.count { line -> words.all { word -> line.any { isAlike(it, word) } } }
        return letter.lines[index].takeIf { words.any(::isSite) || count > 2 }
    }

    val address: Found? by lazy { first(Clue.RETURN_ADDRESS to { returned }) }

    val shop: Found? by lazy { first(Clue.SHOP to ::branch) }

    val printed: Found? by lazy {
        address ?: first(Clue.PAYEE to ::paid) ?: shop ?: first(Clue.HEADING to ::heading, Clue.FOOTER to ::footer)
    }

    private fun first(vararg clues: Pair<Clue, () -> String?>): Found? = clues.firstNotNullOfOrNull { (clue, name) ->
        name()?.let(::short)?.ifEmpty { null }?.let { Found(it, clue) }
    }

    private fun origin(index: Int): String? {
        val line = letter.lines[index]
        val start = line.take(Readers.postcode.find(line)?.range?.first ?: return null)
        val parts = start.split(Readers.separator).map { it.trim(' ', '.', '-', '–') }.filter { it.isNotEmpty() }
        val isAmerican = start.trimEnd().lastOrNull()?.isLetter() == true && parts.last().none { it.isDigit() }
        val own = if (isAmerican) parts.dropLast(2) else parts
        val name = if (Readers.separator.containsMatchIn(start)) own.firstOrNull() else repeated(start, index)
        val isPerson = name != null && owner.containsMatchIn(plain(name))
        return name
            ?.substringAfter(": ")
            ?.takeUnless { isPerson || Subject.street.matches(plain(it)) }
            ?.ifEmpty { null }
    }

    private fun repeated(start: String, index: Int): String? {
        val words = start.trim().split(' ')
        val count =
            letter.lines.indices
                .filter { it != index && !addresses[it] }
                .maxOfOrNull { at -> words.zip(words(letter.lines[at])).takeWhile { it.first == it.second }.size } ?: 0
        val rest = plain(words.drop(count).joinToString(" "))
        return words.take(count).joinToString(" ").takeIf { rest.isEmpty() || Subject.street.matches(rest) }
    }

    private fun isAbove(index: Int): Boolean {
        val row = letter.rowOf(index)
        val next = (index + 1 until lines.size).takeWhile { letter.rowOf(it) <= row + 11 }
        val isTop = row < 4 && plainWords(letter.lines[index].split(Readers.separator).first()).any { it in legalForms }
        return index < end && (isTop || next.any { addresses[it] })
    }

    private fun isRepeated(name: String, index: Int, distance: Int): Boolean {
        val words = plainWords(name)
        return letter.wordsByLine.indices.any { abs(it - index) >= distance && isStart(words, letter.wordsByLine[it]) }
    }

    private fun isStart(words: List<String>, line: List<String>): Boolean =
        line.size >= words.size && words.indices.all { isAlike(words[it], line[it]) }

    private fun words(line: String): List<String> = line.split(' ').map { it.trimEnd(',', ';', '·', '•', '|') }

    private fun paid(): String? {
        val payee = letter.payee ?: return null
        val isFirm = plainWords(payee).any { it in legalForms }
        return payee.takeIf { isFirm && isName(it) && letter.lines.count { line -> payee in line } > 1 }
    }

    private fun branch(): String? =
        letter.lines
            .take(8)
            .windowed(3)
            .firstOrNull { (_, street, city) -> street(plain(street)) && zip.containsMatchIn(plain(city)) }
            ?.first()
            ?.takeIf { letter.isReceipt && isName(it) }

    private fun heading(): String? {
        val index = (0 until minOf(4, end)).firstOrNull { isHeading(it) } ?: return null
        return letter.lines.subList(0, index + 1).takeLastWhile(::isName).firstOrNull()
    }

    private fun isHeading(index: Int): Boolean {
        val name = letter.lines[index]
        if (!isName(name)) return false
        val next = letter.plain.getOrNull(index + 1).orEmpty()
        val isBlock = isAddress(index)
        val hasPlace =
            place(next) ||
                place(letter.plain.getOrNull(index + 2).orEmpty()) ||
                isBlock && (index + 4 until end).any { addresses[it] }
        val isOwn = nameWords(name).any(::isSite) || plainWords(name).last() in legalForms || isRepeated(name, index, 6)
        return hasPlace || !isBlock && isOwn
    }

    private fun place(plain: String): Boolean =
        Readers.separator.split(plain).let { parts ->
            parts.size in 2..3 &&
                Subject.street.matches(parts[parts.lastIndex - 1]) &&
                abroad.containsMatchIn(parts.last())
        }

    private fun footer(): String? =
        origins
            .filter { it.index >= end && isName(it.name) }
            .firstOrNull { origin ->
                val row = letter.rows.first { letter.lines[origin.index] in it }
                !court.containsMatchIn(plain(origin.name)) && plainWords(origin.name).any { it in legalForms } ||
                    contact.containsMatchIn(plain(row))
            }
            ?.name

    private fun street(plain: String): Boolean = Regex("""\p{L}{3,}.* \d{1,4} ?[a-z]?""").matches(plain)

    private fun isName(text: String): Boolean {
        val words = plainWords(text)
        return text.length in 4..60 &&
            words.any { it.length >= 3 && it !in legalForms && it !in fillers && !isCommonplace(it) } &&
            text.none { it in "·•|" } &&
            !site.containsMatchIn(text) &&
            words.joinToString(" ").let { it !in towns && it !in readers.towns } &&
            text.replace(founded, "").none { it.isDigit() || it == ':' || it == '@' } &&
            words.none { it in letter.readers } &&
            !Subject.kind.containsMatchIn(plain(text)) &&
            !readers.isReader(nameWords(text))
    }

    private fun flat(text: String): String =
        plain(text).replace("ae", "a").replace("oe", "o").replace("ue", "u").filter { it.isLetterOrDigit() }

    private companion object {
        val city = Regex("""^\d{5} \p{L}""")
        val abroad = Regex("""^(\p{L}{1,2}[ -]+)?\d{4,5} \p{L}""")
        val zip = Regex("""(?<!\d)\d{5} \p{L}""")
        val site = Regex("""(?i)www\.|\.(de|com|net|org|eu|example)$""")
        val court = Regex("""^(amtsgericht|registergericht|handelsregister)""")
        val owner = Regex("""^(inh\.|inhaber(in)?|geschaftsfuhrer(in)?)(\s|$)""")
        val founded = Regex("""\b1[89]\d{2}\b""")
        val contact = Regex("""\b(tel|telefon|fax|telefax|hr[ab]|ust|iban)\b|www\.|@""")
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
