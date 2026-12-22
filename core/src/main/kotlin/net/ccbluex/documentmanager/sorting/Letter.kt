package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
public class Letter(private val text: String, private val today: LocalDate) {
    internal val rows: List<String> =
        text.take(12_000).lines().map { row -> cells(row).joinToString(CELL) }.filter { it.isNotEmpty() }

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

    internal val plain: List<String> = lines.map(::plain)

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
        till.findAll(plain.joinToString("\n")).map { it.value }.toSet().size >= 3
    }

    internal val subject: String? by lazy { Subject(this).line }

    public val date: LocalDate? by lazy { issued() }

    public val payment: Payment? by lazy { PaymentRequest(this).payment }

    public val deadline: Deadline? by lazy { Deadlines(this, today).next }

    private fun cells(row: String): List<String> =
        row.split(gap).map { it.replace(spaces, " ").trim() }.filter { it.isNotEmpty() }

    public fun fill(draft: Draft, library: List<Document>): Draft {
        val date = draft.created ?: date
        val senders = Senders(library)
        val sender = draft.correspondent ?: senders.of(this)
        val earlier = Precedents(sender?.let(senders::documents).orEmpty(), this, date, folders(library))
        val types = library.mapNotNull { it.details.type }.toSet()
        val type = draft.type ?: earlier.type(types)
        return draft.copy(
            created = date,
            correspondent = sender,
            project = draft.project ?: earlier.project,
            type = type,
            title = draft.title.ifBlank { earlier.title ?: Subject(this).title(date, type, sender).orEmpty() },
            payment =
                draft.payment?.let(::dated)
                    ?: payment?.takeIf { draft.title.isBlank() }?.let { earlier.completed(it, sender) },
            deadline = deadline,
        )
    }

    private fun folders(library: List<Document>): Set<List<String>> =
        library.map { it.project }.toSet().flatMap { path -> path.indices.map { path.take(it + 1) } }.toSet()

    private fun dated(known: Payment): Payment =
        known.copy(due = known.due ?: payment?.takeIf { it.iban == known.iban }?.due)

    private fun issued(): LocalDate? {
        val all = plain.indices.flatMap { index -> PrintedDate.all(plain[index]).map { index to it } }
        val found =
            all.filter { (_, printed) -> printed.date <= today && printed.date.year >= 1950 }
                .groupBy(
                    { (index, printed) -> evidence(index, printed) },
                    { (index, printed) -> index to printed.date },
                )
        val sure = listOf(Evidence.LABEL, Evidence.PLACE).firstNotNullOfOrNull { found[it]?.first()?.second }
        val placed = found[Evidence.POSITION].orEmpty()
        val written = found[Evidence.WRITTEN].orEmpty()
        val loose = placed + written + found[Evidence.LOOSE].orEmpty()
        val head = loose.filter { (index, _) -> places[index] < 10 }
        val only = loose.takeIf { all.distinctBy { it.second.date }.size == 1 }.orEmpty()
        val latest = year.findAll(plain.joinToString("\n")).map { it.value.toInt() }.filter { it <= today.year }
        return sure
            ?: listOf(placed, written, only, head)
                .firstNotNullOfOrNull { dates -> dates.map { it.second }.distinct().singleOrNull() }
                ?.takeIf { it.year >= (latest.maxOrNull() ?: it.year) - 1 }
    }

    private fun evidence(index: Int, found: PrintedDate): Evidence {
        val line = plain[index]
        val before = line.substring(0, found.range.first).trimEnd()
        val after = line.substring(found.range.last + 1).trimStart()
        val labels = if (before.isEmpty()) labels(index) else listOf(before)
        val isAlone = before.isEmpty() && after.isEmpty()
        val hasRow = row(places[index]).count() == 1
        fun follows(label: Regex) = labels.any(label::containsMatchIn)
        return when {
            titled.matches(before) -> Evidence.POSITION
            follows(combined) -> Evidence.LABEL
            follows(other) || until.containsMatchIn(after) || isAlone && isColumn(index) -> Evidence.NONE
            follows(label) -> Evidence.LABEL
            placed.matches(lines[index].take(before.length)) && after.length < 3 -> Evidence.PLACE
            isAlone && (hasRow || labels.isNotEmpty() && labels.all { it.length > 12 }) -> Evidence.POSITION
            time.containsMatchIn(after) || time.containsMatchIn(value(index).orEmpty()) -> Evidence.POSITION
            told.containsMatchIn(before) || after.any { it.isLetter() } -> Evidence.NONE
            starts[places[index]] == index && before.isEmpty() -> Evidence.NONE
            places[index] < 15 && line.substring(found.range).any { it.isLetter() } -> Evidence.WRITTEN
            else -> Evidence.LOOSE
        }
    }

    private fun isColumn(index: Int): Boolean = isDate(index - 1) || isDate(index + 1)

    private fun isDate(index: Int): Boolean {
        val line = plain.getOrNull(index) ?: return false
        return PrintedDate.all(line).any { it.range.first == 0 && it.range.last == line.lastIndex }
    }

    /** @agent claude-opus-5-6 */
    private enum class Evidence {
        LABEL,
        PLACE,
        POSITION,
        WRITTEN,
        LOOSE,
        NONE,
    }

    private companion object {
        val spaces = Regex("""\s+""")
        val gap = Regex("""\s{3,}|\t|\f""")
        val greeting =
            Regex(
                """^(sehr geehrte|liebe[rs]? \w|hallo\b(?!\s?@)|guten (tag|morgen|abend)\b|moin\b|dear \w|hello\b|""" +
                    """hi \w|good (morning|afternoon)\b|werte[rs]? \w)"""
            )
        val addressed =
            Regex(
                """(?:frau|herrn?|familie|mr|mrs|ms|miss|guten tag|hallo|dear)\.? (?:dr\.? |""" +
                    """prof\.? )*(?:\p{L}+ )??(\p{L}[\p{L}-]+)(?=,|$| und | and |:)"""
            )
        val till =
            Regex(
                """\bkasse\b|\bbon\b|\btse\b|\bmwst\b|kartenzahlung|girocard|\bsumme\b|\bbrutto\b|einkauf|cashier|""" +
                    """receipt"""
            )
        val title =
            Regex("""(frau|herrn?|familie|eheleute|mr|mrs|ms|bill to|ship to|rechnungsadresse|lieferadresse):?""")
        val label =
            Regex(
                """(^|[\s,(])((rechnungs|ausstellungs|beleg|brief|schreibens|bescheid|erstellungs|dokument|""" +
                    """pruf)?-?datum( der rechnung| des bescheids)?|(invoice |issue |letter |""" +
                    """statement )?date( of issue)?|dated|issued( on)?|ausgestellt am|erstellt am|den|""" +
                    """date/datum)\s?[:.]?$"""
            )
        val combined = Regex("""rechnungs(datum)?-?\s?(/|und|=)\s?(liefer|leistungs)-?(datum|zeitpunkt)\s?:?$""")
        val told =
            Regex(
                """\b(am|um|on|bestellung|bestellt|order|behandlung|termin|einzug|abbuchung|vertrag|tel(efon)?|fax)$"""
            )
        val titled =
            Regex(
                """(ihre )?(\p{L}*(?:rechnung|bescheid|auszug|gutschrift|angebot|police|""" +
                    """bestatigung)|invoice)( (nr|no)\.?)?[^a-z]{0,25} (vom|of|dated)"""
            )
        val placed = Regex("""\p{Lu}[\p{L} ./()-]{1,40},( den| am)?""")
        val year = Regex("""\b(19|20)\d{2}\b""")
        val time = Regex("""^,?\s?(um )?\d{1,2}:\d{2}""")
        val until = Regex("""^(bis|to|until|–|-|und)(\s|$)""")
        val other =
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
