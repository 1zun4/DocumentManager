package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
public class Letter(private val text: String, private val today: LocalDate) {
    internal val rows: List<String> =
        text.take(LONGEST).lines().map { row -> cells(row).joinToString(CELL) }.filter { it.isNotEmpty() }

    internal val lines: List<String> = rows.flatMap { it.split(CELL) }

    private val starts: List<Int> = rows.runningFold(0) { sum, row -> sum + row.split(CELL).size }

    private val places: List<Int> = rows.flatMapIndexed { row, text -> List(text.split(CELL).size) { row } }

    private fun row(number: Int): IntRange =
        if (number in rows.indices) starts[number] until starts[number + 1] else IntRange.EMPTY

    private fun inColumn(index: Int, distance: Int): Int? {
        val own = row(places[index])
        val other = row(places[index] + distance)
        return (other.first + index - own.first).takeIf { own.count() == other.count() }
    }

    internal fun rowOf(index: Int): Int = places[index]

    internal fun isAlone(index: Int): Boolean =
        row(places[index]).all {
            it == index || PrintedDate.all(plain[it]).any { date -> date.range.count() > plain[it].length - 3 }
        }

    internal fun isListed(index: Int): Boolean =
        isPosition(places[index]) ||
            CELL in rows[places[index]] && Figure.all(plain(rows[places[index]])).any { it.hasCurrency }

    internal fun value(label: Int): String? {
        val beside = (label + 1).takeIf { places.getOrNull(it) == places[label] }
        val below = inColumn(label, 1)?.takeIf { row(places[label]).count() > 1 && inColumn(label, 2) == null }
        return listOfNotNull(beside, below).map(lines::get).firstOrNull { text -> text.any { it.isDigit() } }
            ?: beside?.let(lines::get)
    }

    internal fun labels(value: Int): List<String> =
        listOfNotNull((value - 1).takeIf { places.getOrNull(it) == places[value] }, inColumn(value, -1))
            .map(plain::get)
            .filter { it.length < 40 }

    internal val plain: List<String> = lines.map { figured(repaired(plain(it))) }

    internal val paragraphs: List<IndexedValue<String>> by lazy {
        val body = rows.filterNot { CELL in it }
        val width = body.map { it.length }.sorted().let { it.getOrElse(it.size * 9 / 10) { 0 } }
        val paragraphs = mutableListOf<IndexedValue<String>>()
        var isOpen = false
        rows.forEachIndexed { index, row ->
            val isAfterSum = paragraphs.lastOrNull()?.value?.let(sum::containsMatchIn) == true
            val isNew = opening.containsMatchIn(row) || row.first().isUpperCase() && isAfterSum
            val goesOn = isOpen && !isNew && CELL !in row && !row.startsWith("-") && !row.startsWith("•")
            if (goesOn) {
                val (start, text) = paragraphs.removeAt(paragraphs.lastIndex)
                val isTorn = text.endsWith("-") && row.first().isLowerCase()
                paragraphs += IndexedValue(start, if (isTorn) text.dropLast(1) + row else "$text $row")
            } else {
                paragraphs += IndexedValue(index, row)
            }
            isOpen = CELL !in row && row.length >= width * 0.7
        }
        paragraphs
    }

    internal val sentences: List<String> by lazy {
        paragraphs.map { it.value }.filterNot { CELL in it }.flatMap(::sentences)
    }

    internal fun sentences(paragraph: String): List<String> = paragraph.split(stop).map { it.trim() }

    internal fun header(row: Int): List<String> =
        (row - 1 downTo 0)
            .asSequence()
            .map(rows::get)
            .takeWhile {
                CELL in it && !Statement.total.containsMatchIn(plain(it).takeWhile { sign -> !sign.isDigit() }) ||
                    isHeader(it)
            }
            .firstOrNull(::isHeader)
            ?.split(CELL)
            .orEmpty()

    private fun isHeader(row: String): Boolean = CELL in row && row.none { it.isDigit() }

    internal fun isPosition(row: Int): Boolean {
        val isRow =
            CELL in rows[row] && rows[row].any { it.isDigit() } && !Statement.result.containsMatchIn(plain(rows[row]))
        return isRow && header(row).any { positional.containsMatchIn(plain(it)) }
    }

    internal val wordsByLine: List<List<String>> by lazy { plain.map(::plainWords) }

    internal val words: Set<String> by lazy { wordsByLine.flatten().toSet() }

    internal val vocabulary: Set<String> by lazy { vocabulary(text) }

    internal val salutation: Int? = plain.indexOfFirst { greeting.containsMatchIn(it) }.takeIf { it >= 0 }

    internal val readers: Set<String> by lazy {
        val greeted = salutation?.let { addressed.findAll(plain[it]).map { found -> found.groupValues[1] } }.orEmpty()
        val named =
            plain.indices
                .filter { title.matches(plain[it]) }
                .mapNotNull { plain.getOrNull(it + 1)?.let(::plainWords)?.lastOrNull() }
        (greeted + named)
            .filter { it.length > 2 && it !in setOf("damen", "herren", "eltern", "kunde", "kundin", "sir", "madam") }
            .toSet()
    }

    internal val isReceipt: Boolean by lazy {
        val isLetter = salutation != null || plain.any { "iban" in it }
        !isLetter && till.findAll(plain.joinToString("\n")).map { it.value }.toSet().size >= 3
    }

    internal val subject: String? by lazy { Subject(this).line }

    internal val kind: Kind? by lazy { Kind.of(this) }

    private val issued: Pair<LocalDate, Boolean>? by lazy { issued() }

    public val date: LocalDate?
        get() = issued?.first

    internal val isDateSure: Boolean
        get() = issued?.second == true

    private val request by lazy { PaymentRequest(this) }

    public val payment: Payment?
        get() = request.payment

    internal fun confirmed(code: Payment): Payment? = request.confirmed(code)

    internal val payee: String?
        get() = request.payee

    internal val isRequest: Boolean
        get() = request.isExplicit

    private val expected by lazy { Deadlines(this) }

    public val deadlines: List<Deadline>
        get() = expected.all

    internal val answers: List<Deadline>
        get() = expected.answers

    public val deadline: Deadline?
        get() = deadlines.firstOrNull { it.last > today }

    private fun cells(row: String): List<String> =
        row.split(gap).map { it.replace(spaces, " ").trim() }.filter { it.isNotEmpty() }

    public fun fill(draft: Draft, library: List<Document>): Draft = fill(draft, Knowledge(library))

    internal fun fill(draft: Draft, known: Knowledge, kind: Kind? = null): Draft {
        val date = draft.created ?: date
        val senders = known.senders
        val isSorted = draft.title.isNotBlank()
        val sender = draft.correspondent ?: if (isSorted) null else senders.of(this)?.name
        val earlier = Precedents(sender?.let(senders::documents).orEmpty(), this, date, known)
        val type = draft.type ?: earlier.type ?: kind?.german
        return draft.copy(
            created = date,
            correspondent = sender,
            project = draft.project ?: earlier.project,
            type = type,
            title = draft.title.ifBlank { earlier.title ?: Subject(this).title(date, type, sender).orEmpty() },
            payment =
                draft.payment?.let { known -> known.filledFrom(payment?.takeIf { it.iban == known.iban }) }
                    ?: payment?.takeUnless { isSorted }?.let { earlier.completed(it, sender) },
            deadline = deadline,
        )
    }

    private fun issued(): Pair<LocalDate, Boolean>? {
        val all = plain.indices.flatMap { index -> PrintedDate.all(plain[index]).map { index to it } }
        val found =
            all.filter { (_, printed) -> printed.date <= today && printed.date.year >= 1950 }
                .groupBy(
                    { (index, printed) -> evidence(index, printed) },
                    { (index, printed) -> index to printed.date },
                )
        val sure =
            listOf(Evidence.LABEL, Evidence.PLACE, Evidence.DATE).firstNotNullOfOrNull { found[it]?.first()?.second }
        val placed = found[Evidence.POSITION] ?: found[Evidence.SIGNED]?.take(1).orEmpty()
        val written = found[Evidence.WRITTEN].orEmpty()
        val loose = placed + written + found[Evidence.LOOSE].orEmpty()
        val only = loose.takeIf { all.distinctBy { it.second.date }.size == 1 }.orEmpty()
        val latest = year.findAll(plain.joinToString("\n")).map { it.value.toInt() }.filter { it <= today.year }
        val likely = placed.map { it.second }.distinct().singleOrNull()
        return (sure ?: likely)?.let { it to true }
            ?: listOf(written, only)
                .firstNotNullOfOrNull { dates -> dates.map { it.second }.distinct().singleOrNull() }
                ?.takeIf { it.year >= (latest.maxOrNull() ?: it.year) - 1 }
                ?.let { it to false }
    }

    private fun evidence(index: Int, found: PrintedDate): Evidence {
        val line = plain[index]
        val before = line.substring(0, found.range.first).trimEnd()
        val after = line.substring(found.range.last + 1).trimStart()
        return labelled(index, before, after) ?: seen(index, before, after, line.substring(found.range))
    }

    private fun labelled(index: Int, before: String, after: String): Evidence? {
        val labels = if (before.isEmpty()) labels(index) else listOf(before)
        val isBesideTitle = beside(index)?.let { isOwnTitle("$it $before") } == true
        val isBelowTitle = before.isEmpty() && after.isEmpty() && labels.any(::isOwnTitle)
        fun follows(label: Regex) = labels.any(label::containsMatchIn)
        return when {
            isPosition(places[index]) || isBelowOthers(index) -> Evidence.NONE
            isOwnTitle(before) -> Evidence.POSITION
            isBesideTitle || isBelowTitle -> Evidence.LABEL
            weekday.matches(before) -> Evidence.WRITTEN
            weekday.containsMatchIn(before) -> Evidence.NONE
            follows(combined) -> Evidence.LABEL
            work.containsMatchIn(before) || work.containsMatchIn(after) -> Evidence.NONE
            follows(other) || until.containsMatchIn(after) -> Evidence.NONE
            kind == Kind.REMINDER && labels.any { "rechnung" in it } -> Evidence.NONE
            else -> Evidence.LABEL.takeIf { follows(clear) }
        }
    }

    private fun seen(index: Int, before: String, after: String, date: String): Evidence {
        val labels = if (before.isEmpty()) labels(index) else listOf(before)
        val isWhole = before.isEmpty() && after.isEmpty()
        val isPlaced = isWhole && (isAlone(index) || labels.isNotEmpty() && labels.all { it.length > 12 })
        val hasTown = placed.matches(lines[index].take(before.length)) && after.length < 3 && !isListed(index)
        val isTimed = time.containsMatchIn(after) || time.containsMatchIn(value(index).orEmpty())
        return when {
            isWhole && isColumn(index) -> Evidence.NONE
            hasTown && index < (salutation ?: 40) && isTown(before) -> Evidence.PLACE
            hasTown -> Evidence.SIGNED
            labels.any(label::containsMatchIn) -> Evidence.DATE
            isPlaced -> Evidence.POSITION
            told.containsMatchIn(before) -> Evidence.NONE
            isTimed -> Evidence.POSITION
            after.any { it.isLetter() } || isFirst(index) && before.isEmpty() -> Evidence.NONE
            places[index] < 15 && date.any { it.isLetter() } -> Evidence.WRITTEN
            else -> Evidence.LOOSE
        }
    }

    private fun beside(index: Int): String? =
        (index - 1).takeIf { places.getOrNull(it) == places[index] }?.let(plain::get)

    private fun isOwnTitle(before: String): Boolean {
        val word = titled.matchEntire(before)?.groupValues?.get(2) ?: return false
        return kind == null || kind == Kind.named(word)
    }

    private fun isTown(place: String): Boolean {
        val town = place.substringBefore(',')
        return plain.any { Regex("""\d{4,5} \Q$town\E""").containsMatchIn(it) }
    }

    private fun isBelowOthers(index: Int): Boolean =
        isFirst(index) && !isAlone(index) && listOf(-1, 1).any { inColumn(index, it)?.let(::isDate) == true }

    private fun isFirst(index: Int): Boolean = starts[places[index]] == index

    private fun isColumn(index: Int): Boolean = isDate(index - 1) || isDate(index + 1)

    private fun isDate(index: Int): Boolean {
        val line = plain.getOrNull(index) ?: return false
        return PrintedDate.all(line).any { it.range.first == 0 && it.range.last == line.lastIndex }
    }

    /** @agent claude-opus-5-6 */
    private enum class Evidence {
        LABEL,
        PLACE,
        DATE,
        SIGNED,
        POSITION,
        WRITTEN,
        LOOSE,
        NONE,
    }

    public companion object {
        public const val LONGEST: Int = 12_000

        private val spaces = Regex("""\s+""")
        private val gap = Regex("""\s{3,}|\t|\f""")
        private val greeting =
            Regex(
                """^(sehr geehrte|liebe[rs]? \w|hallo\b(?!\s?@)|guten (tag|morgen|abend)\b|moin\b|dear \w|hello\b|""" +
                    """hi \w|good (morning|afternoon)\b|werte[rs]? \w)"""
            )
        private val addressed =
            Regex(
                """(?:frau|herrn?|familie|mr|mrs|ms|miss|guten tag|hallo|dear)\.? (?:dr\.? |""" +
                    """prof\.? )*(?:\p{L}+ )??(\p{L}[\p{L}-]+)(?=,|$| und | and |:)"""
            )
        private val till =
            Regex(
                """\bkasse\b|\bbon\b|\btse\b|\bmwst\b|kartenzahlung|girocard|\bsumme\b|\bbrutto\b|einkauf|cashier|""" +
                    """receipt"""
            )
        private val title =
            Regex("""(frau|herrn?|familie|eheleute|mr|mrs|ms|bill to|ship to|rechnungsadresse|lieferadresse):?""")
        private val label =
            Regex(
                """(^|[\s,(])((rechnungs|ausstellungs|beleg|brief|schreibens|bescheid|erstellungs|dokument|""" +
                    """pruf)?-?datum( der rechnung| des bescheids)?|(invoice |issue |letter |""" +
                    """statement )?date( of issue)?|dated|issued( on)?|(ausgestellt|erstellt)( am)?|den|""" +
                    """date/datum)\s?[:.]?$"""
            )
        private val clear =
            Regex(
                """((rechnungs|ausstellungs|brief|schreibens|bescheid|erstellungs)-?datum( der rechnung)?|""" +
                    """(invoice|issue|letter) date|date of issue|dated|(ausgestellt|erstellt)( am)?)\s?[:.]?$"""
            )
        private val combined =
            Regex("""rechnungs(datum)?-?\s?(/|und|=)\s?(liefer|leistungs)-?(datum|zeitpunkt)\s?:?$""")
        private val told =
            Regex(
                """\b(am|um|on|bestellung|bestellt|order|behandlung|termin|einzug|abbuchung|vertrag|tel(efon)?|fax)$"""
            )
        private val titled =
            Regex(
                """(ihre )?(\p{L}*(?:rechnung|bescheid|auszug|gutschrift|angebot|police|""" +
                    """bestatigung)|invoice)( (nr|no)\.?)?[^a-z]{0,25} (vom|of|dated|/)"""
            )
        private val placed = Regex("""\p{Lu}[\p{L} ./()-]{1,40},( den| am)?""")
        private val weekday =
            Regex(
                """\b((mon|diens|donners|frei|sams|sonn)tag|mittwoch|sonnabend|(mon|tues|wednes|thurs|fri|satur|""" +
                    """sun)day)s?,?( den| der)?$"""
            )
        private val stop =
            Regex(
                """(?<=[.!?])(?<!\b(?:Abs|Nr|Dr|Str|St|bzw|ca|Art|Mr|Mrs|Ms|No|z|B|d|h|i|S|u|a)\.)""" +
                    """(?!(?<=\b\d{1,2}\.)\s+(?:Jan|Feb|M[äa]r|Apr|Mai|Jun|Jul|Aug|Sep|Okt|Nov|Dez))""" +
                    """\s+(?=[\p{Lu}„"(])"""
            )
        private val work =
            Regex(
                """behandl|leistung|ausgefuhrt|ausfuhrung|liefer|bestell|termin|einsatz|montage|besuch|aufenthalt|""" +
                    """\b(an|ab)reise|\bkurs|beginn|vertrag|auftrag|angebot|schreiben|unfall|\breise|\bflug|fahrt|""" +
                    """aufnahme|entlassung|untersuchung|bezahlt|gezahlt|anzahlung|veranstaltung|laufzeit"""
            )
        private val positional =
            Regex(
                """\b(leistung|tatigkeit|menge|anzahl|einzel(preis)?|ziffer|faktor|stunden?|std|dauer|""" +
                    """pos(ition)?|artikel|""" +
                    """bezeichnung|beschreibung|fach|buchung|text|termin|einheit|ware|behandlung|description|""" +
                    """quantity|qty)\b"""
            )
        private val opening =
            Regex(
                """^(Bitte|Zahlbar|Zahlungsziel|Fällig|Überweisen Sie|Zahlen Sie|Begleichen Sie|Wir|Ich|Es|Der|""" +
                    """Die|Das|""" +
                    """Den|Dem|Dies|Diese[rnms]?|Für|Bei|Mit|Im|In|Am|An|Auf|Nach|Vor|Zu|Zum|Zur|Falls|Wenn|""" +
                    """Sollten|""" +
                    """Unsere?|Nur|Auch|Hier|Please|The|We)\b"""
            )
        private val sum = Regex("""(\d,\d{2}( ?€| EUR| Euro)?|:)$""")
        private val year = Regex("""\b(19|20)\d{2}\b""")
        private val time = Regex("""^,?\s?(um )?\d{1,2}:\d{2}""")
        private val until = Regex("""^(bis|to|until|–|-|und)(\s|$)""")
        private val other =
            Regex(
                """(geb\.?|geboren( am)?|geburt\p{L}*|birth|born|fallig\p{L}*|zahlbar|due( date)?|bis|until|by|""" +
                    """spatestens|zum|vom|von|ab|from|since|seit|(liefer|leistungs|kauf|druck|buchungs|valuta|""" +
                    """bestell|""" +
                    """eintritts?|ablauf|ruckgabe|mahn)-?datum|lieferung|eintritt|beginn|gultig( ab| bis)?|""" +
                    """erstzulassung|zulassung|valid( from| until)?|ablauf|stand|zeitraum|period|ausgefuhrt am|""" +
                    """annahme|""" +
                    """(order|delivery|print|service|start|end|expiry) date|–|-|/)\s?:?( am| zum| on)?$"""
            )
    }
}

internal const val CELL: String = "   "
