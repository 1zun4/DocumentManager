package net.ccbluex.documentmanager.sorting

import kotlin.math.abs
import net.ccbluex.documentmanager.payment.Amount

/** @agent claude-opus-5-6 */
internal class Statement(passages: List<Passage>) {
    private val listed = passages.filter { it.isListed && !it.isPosition }.flatMap { it.figures }.filter(::counts)

    private val told =
        passages
            .filter { !it.isPosition }
            .flatMap { passage -> passage.figures.filterNot { !passage.isListed && it.isOf(beside) } }
            .filter(::counts)

    private val items = passages.filter { it.isListed }.flatMap { it.figures }.filter(::counts)

    private val sums = listed.filter { it.amount.cents > 0 }

    private fun counts(figure: Figure): Boolean =
        !figure.isOf(aside) && (!figure.isMinus || figure.hasCurrency || figure.isOf(paid))

    private fun isTaken(figure: Figure): Boolean = figure.isMinus || figure.isOf(paid) && !figure.isOf(owed)

    private class Rest(val amount: Amount, val isOwed: Boolean)

    private val rest: Rest? by lazy {
        val all = items.filter { it.amount.cents > 0 }
        listOf(all, all.filterNot { it.isOf(tax) }).firstNotNullOfOrNull { chain ->
            chain.indices.reversed().firstNotNullOfOrNull { last -> rest(chain.subList(maxOf(0, last - 30), last + 1)) }
        }
    }

    private fun rest(chain: List<Figure>): Rest? {
        val last = chain.last().takeUnless(::isTaken) ?: return null
        var left = 0L
        var isReduced = false
        return chain.dropLast(1).asReversed().firstNotNullOfOrNull { figure ->
            isReduced = isReduced || isTaken(figure)
            left += if (isTaken(figure)) -figure.amount.cents else figure.amount.cents
            val isSum = isReduced && !isTaken(figure) && abs(left) == last.amount.cents
            if (isSum) Rest(last.amount, isOwed = left > 0) else null
        }
    }

    fun supports(amount: Amount): Boolean {
        val own = told.filter { it.amount == amount }
        val isResult = rest?.amount == amount || summed() == amount || gross(sums) == amount
        return own.size > 1 || isResult || own.any { it.isOf(owed) || it.isOf(total) } || only(told) { true } == amount
    }

    val isSettled: Boolean
        get() {
            val left = told.filter { it.isOf(owed) }
            val whole = sums.filterNot(::isTaken).map { it.amount }.distinct().singleOrNull()
            val isSquare = left.isEmpty() && sums.any { isTaken(it) && it.amount == whole }
            val isZero = left.isNotEmpty() && left.all { it.isMinus || it.amount.cents == 0L }
            return rest?.isOwed == false || isSquare || isZero
        }

    val isPartlyPaid: Boolean
        get() = rest?.isOwed == true || sums.any(::isTaken) && sums.any { !isTaken(it) && it.isOf(owed) }

    fun owed(nouns: Set<String>, above: List<Passage>): Amount? {
        stated(above)?.let {
            return it
        }
        val positive = told.filter { it.amount.cents > 0 && !it.isMinus }
        val named = nouns.map { Regex("""\b$it\b""") }
        only(positive) { figure -> named.any(figure::isOf) }
            ?.let {
                return it
            }
        val left = positive.filter { it.isOf(owed) }.map { it.amount }.distinct()
        val counted = rest?.takeIf { it.isOwed }?.amount
        return when {
            left.size == 1 -> left.single().takeIf { counted == null || counted == it }
            left.isNotEmpty() -> counted?.takeIf { it in left }
            else -> counted ?: whole()
        }
    }

    private fun stated(above: List<Passage>): Amount? {
        val rows = above.filter { it.isListed && !it.isPosition }.flatMap { it.figures }.filter(::counts)
        val last = rows.lastOrNull { it.isOf(owed) || it.isOf(due) || it.isOf(total) } ?: return null
        val isMeant = !last.isMinus && last.amount.cents > 0
        val isSum = summed(rows) == last.amount
        val isDue = last.isOf(due) || last.isOf(owed) && rows.none { it.isOf(due) }
        return last.amount.takeIf { isMeant && (isDue || isSum && rows.any { it.isOf(due) }) }
    }

    private fun only(figures: List<Figure>, isMeant: (Figure) -> Boolean): Amount? =
        figures.filter(isMeant).map { it.amount }.distinct().singleOrNull()

    private fun whole(): Amount? {
        if (sums.isEmpty()) return only(items.ifEmpty { told }) { it.amount.cents > 0 }
        val open = sums.drop(sums.indexOfLast(::isTaken) + 1)
        val said = if (open.size == sums.size) told else open
        val totals = said.filter { it.isOf(total) }.map { it.amount }.distinct()
        val found =
            totals.singleOrNull()
                ?: listOfNotNull(gross(open), summed()).firstOrNull { totals.isEmpty() || it in totals }
                ?: open.takeIf { totals.isEmpty() }?.let { only(items + told) { it.amount.cents > 0 } }
        return found?.takeIf { isLast(it, open) }
    }

    private fun isLast(whole: Amount, open: List<Figure>): Boolean {
        val rest = open.drop(open.indexOfLast { it.amount == whole } + 1)
        val isPlain = rest.all { it.isOf(tax) || it.isOf(part) }
        val isMost = sums.all { it.amount.cents <= whole.cents || isTaken(it) }
        val isRepeated = told.count { it.amount == whole } > 1
        return isPlain && (isMost || isRepeated || open.size < sums.size || summed() == whole)
    }

    private fun gross(open: List<Figure>): Amount? {
        val most = open.maxByOrNull { it.amount.cents }?.amount ?: return null
        val isTaxed =
            (sums + told).any { part ->
                listOf(7, 19, 20).any { abs(most.cents * it / (100 + it) - part.amount.cents) <= 1 } ||
                    part.isOf(tax) && sums.any { it.amount.cents + part.amount.cents == most.cents }
            }
        return most.takeIf { isTaxed }
    }

    private fun summed(items: List<Figure> = this.items): Amount? {
        val last = items.lastOrNull { !it.isOf(tax) || it.isOf(total) } ?: return null
        val before = items.subList(0, items.lastIndexOf(last)).reversed().map { it.amount.cents }
        return last.amount.takeIf { before.isNotEmpty() && it.cents in before.runningReduce(Long::plus).drop(1) }
    }

    companion object {
        val aside =
            Regex(
                """monatlich|(im|pro|je) monat|\bmtl\b|monatsbeitrag|(neue[rn]?|kunftige[rn]?) .{0,25}(abschlag|""" +
                    """vorauszahlung|beitrag)|abschlag ab|skonto|discount|\bcent\b|\bje$|\ba$|%( \p{L}+)? (von|""" +
                    """aus|auf)$"""
            )

        private val beside =
            Regex(
                """mahn|verzug|kostet|bestellwert|lohn|letzte zahlung|eingegangen|bieten|stammkapital|sparen|gespart"""
            )

        val due =
            Regex(
                """(noch |^)offen\b|offene[rn]? (gesamt)?(betrag|forderung|summe)|zu (be)?zahlen|zahlbetrag|""" +
                    """fallige[rn]? (gesamt)?betrag|noch zu (entrichten|leisten|uberweisen)|""" +
                    """zu uberweisen|nachzuzahlen|(total|amount|balance) due"""
            )

        val owed =
            Regex(
                """(noch|^) ?offen\b|offene[rn]? (gesamt)?(betrag|rest|forderung|posten|summe)|""" +
                    """zu (be)?zahlen(de[rn]? betrag)?|""" +
                    """zahlbetrag|zahlungsbetrag|nachzahlung|nachforderung|nachschuss|zuzahlung|fehlbetrag|""" +
                    """rest(betrag|forderung|summe)|verbleib\p{L}*|\brest\b|eigenanteil|gesamtforderung|""" +
                    """abschlagsforderung|^forderung\b|differenz|zu (uberweisen|entrichten|begleichen|tragen|""" +
                    """leisten)|""" +
                    """ausstehend|(total|amount|balance) due|to pay|verwarnungsgeld"""
            )

        private val paid =
            Regex(
                """\babzug|abzuglich|abzgl|bereits|erhalten|geleistet|angezahlt|gezahlt|\bbezahlt|entrichtet|""" +
                    """vorauszahlung|vorausgezahlt|vorschuss|zahlung(en)? (vom|am)|ihre (abschlags)?zahlungen|""" +
                    """anzahlung(en)? (vom|am)|abschlage\b|abschlagszahlung|teilzahlung|zuschuss|erstattung|""" +
                    """ubernimmt|ubernommen|ubernahme|(tragt|zahlt) .{0,15}kasse|kassen(anteil|leistung)|""" +
                    """inzahlungnahme|guthaben|gutschrift|\bless\b|\bpaid\b|received|deposit"""
            )

        private val tax = Regex("""mwst|\bust\b|umsatzsteuer|mehrwertsteuer|\bvat\b|versicherungsteuer""")

        private val part =
            Regex("""netto|enthalten|\bdavon\b|\bdarin\b|\binkl|zwischensumme|vorjahr|\bnet\b|subtotal""")

        val total =
            Regex(
                """rechnungsbetrag|rechnungssumme|rechnungsendbetrag|end(betrag|summe)|brutto\p{L}*|jahresbeitrag|""" +
                    """(gesamt\p{L}*|\btotal|^summe)\b(?!.* netto| (mwst|ust|umsatz|mehrwert|vat|tax))|zusammen|""" +
                    """\bbetrag$|berechnen? (wir|ich)( \p{L}+){0,2}$|stellen? (wir|ich) \p{L}+$|""" +
                    """(betragt|betragen|belauft sich auf|belaufen sich auf)( \p{L}+){0,3}$"""
            )

        val result = Regex("${owed.pattern}|${total.pattern}|${tax.pattern}|${part.pattern}")
    }
}
