package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import kotlin.math.abs
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
internal class PaymentRequest(private val letter: Letter) {
    private val lines = letter.lines
    private val plain = letter.plain
    private val sent = letter.date
    private val isBill = letter.kind == Kind.BILL || letter.kind == Kind.REMINDER
    private val passages = body(Passage.all(letter))
    private val statement = Statement(passages)

    private val open = passages.filterNot { passage ->
        val isOther = listOf(refunding, standing, otherwise, objecting).any(passage::speaksOf)
        val isRule = !passage.isListed && passage.speaksOf(general)
        passage.isPosition || isOther || isRule || !isBill && passage.speaksOf(later)
    }

    private val requests = open.filter { (it.speaksOf(asking) || it.speaksOf(telling)) && !it.speaksOf(declining) }

    private val terms = open.filter { it.speaksOf(term) || isPart(it) }

    private val firm = requests.filter { it.speaksOf(asking) || isPlain(it) }

    private fun body(all: List<Passage>): List<Passage> {
        val end = all.indexOfFirst { it.speaksOf(closing) }
        val body = all.take(maxOf(0, end))
        val isWhole = body.any { passage -> listOf(asking, telling, term, Statement.due).any(passage::speaksOf) }
        return if (isWhole) body else all
    }

    private fun isPlain(passage: Passage): Boolean =
        passage.figures.isNotEmpty() || dues(passage).isNotEmpty() || passage.speaksOf(within)

    val payee: String? by lazy { after(recipient) }

    val isExplicit: Boolean
        get() = requests.isNotEmpty()

    val payment: Payment? by lazy {
        val iban = (if (isAsked()) iban() else null) ?: return@lazy null
        val demand = demand()
        if (demand.amount == null && demand.due == null) return@lazy null
        Payment(
            recipient = payee.orEmpty(),
            iban = iban,
            amount = demand.amount,
            reference = reference(),
            due = demand.due,
        )
    }

    private fun isPart(passage: Passage): Boolean =
        passage.isListed &&
            (passage.isRate || passage.speaksOf(rate)) &&
            passage.figures.size == 1 &&
            dues(passage).isNotEmpty()

    fun confirmed(code: Payment): Payment? =
        code.takeUnless { it.amount == null || isRefused }?.copy(due = printed(about(code.amount, requests + terms)))

    private fun says(words: Regex, except: Regex): Boolean = passages.any { it.speaksOf(words) && !it.speaksOf(except) }

    private val isDone: Boolean by lazy { says(debit, offering) || !statement.isPartlyPaid && says(settled, partial) }

    private val isDemanded: Boolean by lazy { firm.any { !isDone || isPlain(it) } }

    private val isRefused: Boolean by lazy {
        letter.kind in never || statement.isSettled || !isDemanded && (isDone || says(declining, conditional))
    }

    private fun isAsked(): Boolean {
        val isPayable = terms.any { it.speaksOf(payable) }
        val isDue = isBill || isPayable || requests.isNotEmpty() || terms.any { dues(it).isNotEmpty() }
        val isMeant = isDemanded || isBill && isPayable || isDue && !says(credited, conditional)
        return isMeant && !isRefused
    }

    /** @agent claude-opus-5-6 */
    private class Demand(
        val amount: Amount?,
        val due: LocalDate?,
        val isUrgent: Boolean = false,
        val isRate: Boolean = false,
    )

    private fun demand(): Demand {
        val end = passages.indexOfFirst { it in firm }.takeIf { it >= 0 } ?: passages.indexOfFirst { it in terms }
        val above = if (end < 0) passages else passages.take(end)
        val owed = statement.owed(nouns(requests), above) ?: statement.owed(nouns(terms), above)
        val found = demand(requests, owed) ?: demand(requests + terms, owed)
        val amount = if (found == null) owed else found.amount?.takeIf { isSure(found, owed) }
        val due = found?.due ?: due(amount, if (found?.isUrgent == true) requests else requests + terms)
        val isUnclear = found?.isRate != true && firm.flatMap(::dues).filter(::isAhead).distinct().size > 1
        return Demand(amount, due.takeUnless { isUnclear })
    }

    private fun demand(from: List<Passage>, owed: Amount?): Demand? {
        val all = from.distinct().flatMap(::demands).filter { it.due == null || isAhead(it.due) }
        val amounts = all.mapNotNull { it.amount }.distinct()
        val dated = all.filter { it.due != null }.sortedBy { it.due }
        val isPlan = dated.size == all.size && dated.distinctBy { it.due }.size == dated.size
        return when {
            amounts.isEmpty() -> null
            amounts.size == 1 -> dated.firstOrNull() ?: all.first()
            isPlan -> Demand(dated.first().amount, dated.first().due, isRate = true)
            all.count { it.isUrgent } == 1 -> all.single { it.isUrgent }
            dated.size == 1 -> Demand(dated.single().amount, dated.single().due, isRate = true)
            else -> Demand(owed?.takeIf { it in amounts }, due = null)
        }
    }

    private fun nouns(passages: List<Passage>): Set<String> =
        passages.flatMap { said -> noun.findAll(said.text).map { it.groupValues[1] } }.toSet()

    private fun isSure(demand: Demand, owed: Amount?): Boolean {
        val isAsked = requests.any { it.speaksOf(asking) && it.figures.any { sum -> sum.amount == demand.amount } }
        val isNamed = isAsked || demand.due != null || demand.isUrgent
        return demand.isRate ||
            isAsked && demand.due != null ||
            demand.amount?.let(statement::supports) == true ||
            isNamed && (owed == null || owed == demand.amount)
    }

    private fun demands(passage: Passage): List<Demand> {
        val figures = passage.figures.filterNot { it.isMinus || it.isOf(reduced) || it.amount.cents == 0L }
        val amounts = figures.map { it.amount }.distinct()
        val dues = dues(passage)
        return when {
            figures.size == dues.size -> figures.zip(dues) { figure, due -> Demand(figure.amount, due) }
            amounts.size == 1 -> listOf(Demand(amounts.single(), dues.singleOrNull(), passage.speaksOf(urgent)))
            else -> amounts.map { Demand(it, null) }
        }
    }

    private fun isAhead(day: LocalDate): Boolean = sent == null || day >= sent

    private fun dues(passage: Passage): List<LocalDate> {
        val days =
            passage.dates
                .filter { found ->
                    val start = passage.text.substring(0, found.range.first)
                    val before = if (start.isBlank()) passage.before.takeLast(90) else start
                    val isOnly = passage.isRate && passage.dates.size == 1
                    isOnly || isDue(before, passage.text.substring(found.range.last + 1))
                }
                .map { it.date }
                .distinct()
        return if (passage.speaksOf(discount)) listOfNotNull(days.maxOrNull().takeIf { days.size > 1 }) else days
    }

    private fun isDue(before: String, after: String): Boolean {
        val isLast = until.containsMatchIn(before) && !isPeriod(before) || dueLabel.containsMatchIn(before)
        return isLast ||
            on.containsMatchIn(before) && (falling.containsMatchIn(after) || fallen.containsMatchIn(before))
    }

    private fun isPeriod(before: String): Boolean {
        val start = before.replace(until, "").trimEnd()
        return started.containsMatchIn(start) ||
            PrintedDate.all(start).lastOrNull()?.range?.last == start.lastIndex && start.isNotEmpty()
    }

    private fun due(amount: Amount?, from: List<Passage>): LocalDate? {
        val all = about(amount, from)
        val isDated = passages.any { !it.isPosition && !it.speaksOf(objecting) && dues(it).any(::isAhead) }
        return when {
            all.any { dues(it).any(::isAhead) } -> printed(all)
            sent == null || !letter.isDateSure || isDated -> null
            else -> named(all, sent) ?: agreed(all.filter { it in requests }, all, sent)
        }
    }

    private fun about(amount: Amount?, from: List<Passage>): List<Passage> =
        from.distinct().filter { passage ->
            val figures = passage.figures.filterNot { it.isOf(reduced) }
            figures.isEmpty() || figures.any { it.amount == amount }
        }

    private fun printed(all: List<Passage>): LocalDate? {
        val told = all.filter { it in requests }.flatMap(::dues).filter(::isAhead).distinct()
        val days = all.flatMap(::dues).filter(::isAhead).distinct()
        val isReduced = passages.any { it.speaksOf(discount) }
        return told.singleOrNull() ?: days.singleOrNull() ?: days.maxOrNull().takeIf { isReduced }
    }

    private fun named(passages: List<Passage>, sent: LocalDate): LocalDate? {
        if (passages.any { it.speaksOf(monthEnd) }) return sent.withDayOfMonth(sent.lengthOfMonth())
        passages
            .firstNotNullOfOrNull { yearless.find(it.text) }
            ?.let { match ->
                val (day, month) = match.destructured
                return listOf(sent.year, sent.year + 1)
                    .mapNotNull { year -> PrintedDate.all("$day.$month.$year").firstOrNull()?.date }
                    .firstOrNull { it >= sent }
            }
        val (day, next) = passages.firstNotNullOfOrNull { monthDay.find(it.text) }?.destructured ?: return null
        val month = if (next.isNotEmpty() || day.toInt() < sent.dayOfMonth) sent.plusMonths(1) else sent
        return month.withDayOfMonth(day.toInt().coerceIn(1, month.lengthOfMonth()))
    }

    private fun agreed(asked: List<Passage>, all: List<Passage>, sent: LocalDate): LocalDate? {
        fun day(pattern: Regex, from: List<Passage>) =
            from
                .flatMap { pattern.findAll(it.text).mapNotNull(Term::of) }
                .map { it.after(sent) }
                .distinct()
                .singleOrNull()
        val full = all.filterNot { it.speaksOf(discount) }
        return day(net, all) ?: day(within, asked.filter { it in full }) ?: day(within, full)
    }

    private fun iban(): Iban? {
        val found = mutableListOf<Pair<Int, Iban>>()
        val joined = lines.joinToString("\n")
        account.findAll(joined).forEach { match ->
            val before = plain(joined.substring(maxOf(0, match.range.first - 90), match.range.first))
            val iban = longest(match.groupValues[1]) ?: return@forEach
            if (!own.containsMatchIn(before)) found += match.range.first to iban
        }
        val distinct = found.map { it.second }.distinct()
        if (distinct.size < 2) return distinct.firstOrNull()
        val anchor =
            Regex("""(?i)verwendungszweck|payment reference|[üu]berweisen sie|zahlbar""").find(joined)?.range?.first
                ?: 0
        return found.minByOrNull { abs(it.first - anchor) }?.second
    }

    private fun longest(text: String): Iban? {
        val compact = text.filterNot { it.isWhitespace() }.uppercase()
        val length = if (compact.startsWith("DE")) 22 else compact.length
        val head = compact.take(2)
        val digits = compact.drop(2).map { misread[it] ?: it }.joinToString("")
        return (minOf(length, compact.length) downTo 15).firstNotNullOfOrNull { end ->
            Iban.parse(compact.take(end))
                ?: if (head == "DE" && end == 22) Iban.parse(head + digits.take(end - 2)) else null
        }
    }

    private fun reference(): String? {
        val asked = passages.firstNotNullOfOrNull { quoted.find(it.text) }?.groupValues?.get(1)?.take(9)
        val purpose = after(purpose)?.takeUnless { instruction.containsMatchIn(plain(it)) }
        val named = asked?.let { noun -> numbered(Regex("""^(\p{L}+ )?\p{L}*$noun[\p{L}.-]*\s?:?""")) }
        return named ?: purpose ?: if (asked == null) numbered(invoice) ?: numbered(number) else null
    }

    private fun numbered(label: Regex): String? =
        plain.indices.firstNotNullOfOrNull { index ->
            val match = label.find(plain[index]) ?: return@firstNotNullOfOrNull null
            val rest = lines[index].drop(match.range.last + 1).trim(' ', ':').ifEmpty { letter.value(index) }
            rest?.replace(sentOn, "")?.takeIf { it.length in 2..30 && it.any(Char::isDigit) && !aYear.matches(it) }
        }

    private fun after(label: Regex): String? {
        plain.forEachIndexed { index, line ->
            val match = label.find(line) ?: return@forEachIndexed
            val rest = lines[index].drop(match.range.last + 1).trim(' ', ':', '-')
            val value = rest.ifEmpty { letter.value(index).orEmpty() }.trimEnd('.')
            if (value.length in 3..140) return value
        }
        return null
    }

    private companion object {
        val never =
            setOf(
                Kind.OFFER,
                Kind.DELIVERY,
                Kind.PAYSLIP,
                Kind.STATEMENT,
                Kind.CREDIT,
                Kind.CONTRACT,
                Kind.CANCELLATION,
            )

        const val PAY = """(uberweis|bezahl|einzahl|begleich|ausgleich|entricht|anweis|zahl(?=en\b|e\b|t\b|ung))"""
        const val SOON = """(bis|innerhalb|binnen|innert|spatestens|sofort|konto|iban)"""

        val asking =
            Regex(
                """zur zahlung (angefordert|fallig)|\bbitte\b.{0,90}(eingeht|eingegangen|eintrifft|gutgeschrieben)|""" +
                    """\berwarten\b.{0,60}(zahlung|eingang|betrag)|\b${PAY}en sie\b|\bbitte\b.{0,120}$PAY|""" +
                    """$PAY\p{L}* .{0,30}\bbitte\b|\bsie zahlen .{3,30} nach\b|""" +
                    """\b(bitten|gebeten|fordern|aufgefordert|ersuchen|ersucht|dankbar|verpflichtet)\b.{0,140}$PAY|""" +
                    """\b${PAY}ung (bitte|bis|innerhalb|binnen|innert|erbeten)\b|please .{0,60}\b(pay|transfer|""" +
                    """remit|settle|arrange payment)\b|\bdank\b.{0,40}${PAY}ung.{0,40}$SOON|\bpay(ment)? (by|""" +
                    """within|is due|must)\b"""
            )
        val telling =
            Regex(
                """($SOON|betrag|€|\beur).*\b(zu |einzu|auszu)${PAY}en\b|\b(zu |einzu|auszu)${PAY}en\b.*$SOON|""" +
                    """\bwenn sie den .{0,80}${PAY}en\b|\b$SOON\b.{0,80}\bgezahlt werden"""
            )
        val closing =
            Regex(
                """^(mit )?(freundliche[nr]?|beste[nr]?|herzliche[nr]?|viele[nr]?|liebe[nr]?) (grussen?|grusse|""" +
                    """gruss)\b|""" +
                    """hochachtungsvoll|^(kind|best|warm) regards|^yours (sincerely|faithfully)|""" +
                    """^((allgemeine|wichtige) )?(hinweise?|erlauterung(en)?|rechtsbehelfsbelehrung|""" +
                    """zahlungshinweise|""" +
                    """wissenswertes|gut zu wissen|informationen|widerrufsbelehrung|datenschutz\p{L}*|agb)$|""" +
                    """\bkopie\)?$|^anlagen?:|^\p{L}*kopie\b"""
            )
        val general =
            Regex(
                """^(werden|wird|wurden?|ist|sind|kommen|wer|bei)\b.*\b(nicht|kein\p{L}*|verspatet\p{L}*|verzug)\b|""" +
                    """^(rechnungen|beitrage|gebuhren|steuern|betrage|zahlungen|forderungen|""" +
                    """\p{L}+beitrage) (sind|werden)\b|""" +
                    """mindestens|hochstens|saumnis|angefangene|in der regel|grundsatzlich|im schnitt|satzung|""" +
                    """ordnung:"""
            )
        val conditional = Regex("""\b(wenn|falls|sollten|sofern|oft|kann|konnen)\b""")
        val payable = Regex("""zahlbar|zahlungsziel|zahlungsfrist|\bnetto\b|\bnet\b""")
        val declining =
            Regex(
                """nicht (mehr )?zu ${PAY}en|(brauchen|mussen) .{0,50}\b(nichts|keine)\b|(ist|""" +
                    """sind) nichts zu|""" +
                    """${PAY}en sie (den betrag |das geld |bitte )*nichts?\b|kein(e|en|er)? (zahlung|""" +
                    """uberweisung|rechnung)\b|""" +
                    """nichts (weiter )?(zu )?($PAY|tun|veranlassen|unternehmen)|do not pay|""" +
                    """no payment (is )?(due|required|necessary)"""
            )
        val refunding =
            Regex(
                """\bwir (uberweisen|zahlen|erstatten)|(uberweisen|zahlen|erstatten) wir|auf ihr(em)? konto|""" +
                    """\bich (uberweise|zahle|erstatte)|ihnen .{0,40}(uberwiesen|ausgezahlt|erstattet|gutgeschrieben)"""
            )
        val standing =
            Regex(
                """\bmonatlich|\bjeweils|dauerauftrag|(jeden|im|pro) monat\b|\bkunftig|\bspende|ihrer wahl|\bjahrlich"""
            )
        val otherwise =
            Regex(
                """(ander(en)?falls|ansonsten|\bsonst\b|selbstzahler|(falls|sofern|sollten) sie|""" +
                    """wenn sie (nicht|kein|noch kein|lieber|selbst)|ohne (sepa|lastschrift|einzug)).*$PAY"""
            )
        val objecting =
            Regex("""widerspr|einspruch|\bklage|rechtsbehelf|anfecht|einwend|beanstand|widerruf|umtausch|ruckgabe""")
        val later =
            Regex(
                """nach (dem )?(rechnungs?(erhalt|stellung|eingang)|erhalt (der|unserer|einer) rechnung|abnahme|""" +
                    """fertigstellung|lieferung|transport|ausfuhrung|abschluss)|rechnung folgt|bei (auftrag|""" +
                    """ubergabe|abholung|abnahme|lieferung|anreise|erteilung)|vor ort|\bin bar\b"""
            )
        val term =
            Regex(
                """zahlbar|zahlungsziel|zahlungsfrist|zahlungsbedingung|\bfallig|rein netto|netto kasse|""" +
                    """(tagen?|wochen?) netto|\bdue\b|\bpayable|payment terms|days net|\bnet \d+"""
            )
        val rate = Regex("""anzahlung|\brest|\brate\b|abschlag|teilzahlung|schlusszahlung|\bzahlung|^betrag""")
        val urgent = Regex("""(sofort|jetzt|nun|heute|umgehend) (fallig|zu zahlen|zahlbar)|fallig sofort""")
        val settled =
            Regex(
                """bezahlt (mit|am|per|durch|in)\b|^bezahlt$|^paid$|dankend|kartenzahlung|""" +
                    """\b(bereits|wurde|ist)\b(?!.* nicht ).{0,40}\b(bezahlt|beglichen|entrichtet)\b|""" +
                    """(betrag|zahlung) .{0,25}erhalten|(bar|ec-karte|karte) (bezahlt|erhalten)|""" +
                    """paid (by|with|on|in full)|(amount|date) paid|already (been )?paid|payment received|""" +
                    """(zahlungs|bezahl)(art|weise|methode|mittel):? (per |mit |via )?(paypal|kredit|visa|master|""" +
                    """amex|sofort|giropay|klarna|amazon|apple|google|girocard|ec|bar\b|lastschrift|sepa)"""
            )
        val partial =
            Regex(
                """anzahlung|angezahlt|teilzahlung|teilbetrag|abschlag|vorschuss|\braten?\b|vorauszahl|sollten|""" +
                    """falls|wenn sie"""
            )
        val credited =
            Regex(
                """zu ihren gunsten|\bguthaben\b|\berstatt|gutgeschrieben|gutschrift|\bauszahlung|""" +
                    """zu ?viel (ge|ent)|refund"""
            )
        val debit =
            Regex(
                """lastschrift|abgebucht|abbuch|\bbuch(t|en) .{0,80}\bab\b|\bzieh(t|en) .{0,80}\bein\b|eingezogen|""" +
                    """einziehen|belastet|mandat|direct debit|be charged|be collected|automatically"""
            )
        val offering =
            Regex(
                """mochten|konnen|konnten|wunsch|\?|\bfalls\b|wenn sie|erteil|bequem|formular|\bstatt|rucklast|""" +
                    """zuruck|nicht eingelost|\bkein"""
            )
        val own =
            Regex(
                """ihr(em|es|e|er)? konto|uberwiesen auf|your (bank )?account|erstatt|gutschrift|""" +
                    """(uberweisen|zahlen) wir|wir (uberweisen|zahlen)"""
            )
        val account =
            Regex("""(?i)(?:\b|(?<=iban))(?=([A-Z]{2}\s?[\dOISB]{2}(?:\s?[\dA-Z]{4}){2,7}(?:\s?[\dA-Z]{1,4})?))""")
        val misread = mapOf('O' to '0', 'I' to '1', 'L' to '1', 'S' to '5', 'B' to '8')

        val dueLabel =
            Regex(
                """(zahlbar bis|zu (be)?zahlen bis|fallig(keit)?( am| bis| zum)?|\bdue( date| by| on)?|""" +
                    """zahlungsziel|""" +
                    """zahlungsfrist|zahlungstermin|falligkeitsdatum)( zum)?[:\s]*$"""
            )
        val until = Regex("""(bis|spatestens)( spatestens)?( zum| am)?\s*$|\bby\s*$""")
        val on = Regex("""\b(am|zum|ab|der|den|on)\s*$""")
        val falling = Regex("""^\s*(fallig|zahlbar|zur zahlung|zu (be)?zahlen)""")
        val started = Regex("""(?<!\d)\d{1,2}\.\s?(\d{1,2}\.)?$|(?<!\d)\d{1,2}[./]20\d{2}$""")
        val within =
            Regex(
                """(?:innerhalb|binnen|innert|within|\bin|zahlungsziel|zahlungsfrist|zahlbar|frist)""" +
                    """(?: von| der| den| the)?:? (?:nachsten |kommenden |next )?${Term.PATTERN}"""
            )
        val net =
            Regex(
                """${Term.PATTERN} ?(?:rein )?(?:netto|net\b|ohne (?:jeden )?abzug|to pay|(?:ab|nach) (?:rechnung|""" +
                    """datum|ausstellung|zugang|erhalt)|(?:after|from|of) (?:the )?(?:invoice|date|receipt))"""
            )
        val yearless = Regex("""(?:bis|spatestens)(?: zum| am)* (\d{1,2})\.\s?(\d{1,2})\.(?!\s?\d)""")
        val fallen = Regex("""\bfallig\b""")
        val reduced =
            Regex(
                """skonto|discount|nachlass|bei zahlung (bis|innerhalb|binnen)|\bje$|\ba$|mahn|verzug|saumnis|""" +
                    """kostet|\(bisher"""
            )
        val monthEnd =
            Regex("""bis (zum |spatestens )*(ende des monats|monatsende|ende (dieses|des laufenden) monats)""")
        val monthDay =
            Regex(
                """bis (?:zum |spatestens )*(\d{1,2})\. (?:des |dieses )?(?:laufenden )?""" +
                    """(nachsten |folge|kommenden )?monats"""
            )
        val discount = Regex("""\bskonto|discount|nachlass|^bei zahlung (bis|innerhalb|binnen)""")
        val noun =
            Regex(
                """\b(?:die|den|das|der|diese[ns]?|ihren?) (?:\p{L}+e[rn]? )?(?!betrag\b|summe\b|rechnung\b|""" +
                    """zahlung|konto\b|angabe)(\p{L}{5,})\b"""
            )
        val purpose = Regex("""(verwendungszweck|payment reference|zahlungsreferenz|\bzweck)\b:?""")
        val instruction = Regex("""\b(bitte|an|angeben|nur|ihre[rn]?|die|ohne)\b""")
        val quoted =
            Regex(
                """(?:unter angabe|verwendungszweck|geben sie|zahlung|uberweisung).{0,40}?""" +
                    """\b(?:der|des|die|das|ihre[rsn]?) (\p{L}*(?:nummer|zeichen|konto))"""
            )
        val recipient = Regex("""^(zahlungs)?(empfanger|kontoinhaber|account name|beneficiary|payee)\b:?""")
        val invoice =
            Regex(
                """(rechnungsnummer|rechnungs-?nr\.?|rechnung nr\.?|^\p{L}*rechnung\b(?=$| [\p{L}-]{0,4}\d)|""" +
                    """invoice (number|no\.?))\s?:?"""
            )
        val number =
            Regex(
                """(kassenzeichen|buchungszeichen|vertragskonto|^vorgang\b|(beitrags|vorgangs|fall|""" +
                    """versicherungsschein)-?""" +
                    """(nummer|nr\.?))\s?:?"""
            )
        val sentOn = Regex("""(?i),?\s+(vom|v\.|dated|of|/)\s.*""")
        val aYear = Regex("""20\d\d""")
    }
}
