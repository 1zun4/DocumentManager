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
    private val text = plain.joinToString(" ")

    val payee: String? by lazy { after(recipient) }

    val payment: Payment? by lazy {
        val iban = if (isAsked()) iban() else null
        val amount = iban?.let { amount() }
        val due = iban?.let { due() }
        if (amount == null && due == null) return@lazy null
        Payment(recipient = payee.orEmpty(), iban = iban, amount = amount, reference = reference(), due = due)
    }

    private fun isAsked(): Boolean {
        if (settled.containsMatchIn(text) || !asks.containsMatchIn(text)) return false
        return !debit.containsMatchIn(text) || firm.containsMatchIn(text)
    }

    private fun iban(): Iban? {
        val found = mutableListOf<Pair<Int, Iban>>()
        val joined = lines.joinToString("\n")
        account.findAll(joined).forEach { match ->
            val before = plain(joined.substring(maxOf(0, match.range.first - 60), match.range.first))
            val iban = longest(match.value) ?: return@forEach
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

    private fun amount(): Amount? {
        ranks.forEach { rank ->
            val found = plain.indices.flatMap { index -> labelled(index, rank) }.distinct()
            if (found.size == 1) return found.single()
            if (found.isNotEmpty()) {
                val counts = found.associateWith { amount -> amounts.count { it == amount } }
                val most = counts.values.max()
                return counts.filterValues { it == most }.keys.singleOrNull()
            }
        }
        return null
    }

    private val amounts: List<Amount> by lazy { plain.flatMap { line -> money.findAll(line).mapNotNull(::parsed) } }

    private fun parsed(match: MatchResult): Amount? {
        val sign = match.groupValues[1] + match.groupValues[2] + match.groupValues[4]
        val currency =
            when {
                "£" in sign || "gbp" in sign -> "GBP"
                "$" in sign || "usd" in sign -> "USD"
                "chf" in sign -> "CHF"
                else -> "EUR"
            }
        return Amount.parse(match.groupValues[3], currency)?.takeIf { it.cents > 0 && "-" !in match.groupValues[1] }
    }

    private fun labelled(index: Int, rank: Regex): List<Amount> {
        val line = plain[index]
        val label = rank.find(line) ?: return emptyList()
        val rest = line.substring(label.range.last + 1).replace(Regex("""\([^)]*\)"""), " ")
        val same = money.findAll(rest).mapNotNull(::parsed).toList()
        if (same.isNotEmpty()) return listOf(same.last())
        val next = if (sentence.containsMatchIn(line)) plain.getOrNull(index + 1) else letter.value(index)?.let(::plain)
        return listOfNotNull(next?.takeIf { rest.length < 25 }?.let { money.find(it) }?.let(::parsed))
    }

    private fun due(): LocalDate? {
        val labelled = dates { before, _ -> dueLabel.containsMatchIn(before) }
        val dates = labelled.ifEmpty { dates { before, after -> isDue(before, after) } }
        val sent = letter.date
        if (dates.isNotEmpty()) return dates.singleOrNull()?.takeIf { sent == null || it >= sent }
        val days =
            within
                .findAll(text)
                .map { (it.groupValues[1] + it.groupValues[2] + it.groupValues[3]).toLong() }
                .toSet()
                .singleOrNull()
        return if (days == null || skonto.containsMatchIn(text)) null else sent?.plusDays(days)
    }

    private fun isDue(before: String, after: String): Boolean =
        until.containsMatchIn(before) && !since.containsMatchIn(before) && paying.containsMatchIn(before + " " + after)

    private fun dates(isDue: (String, String) -> Boolean): Set<LocalDate> =
        plain.indices
            .flatMap { index ->
                val line = plain[index]
                PrintedDate.all(line).filter { found ->
                    val start = line.substring(0, found.range.first)
                    val after = "${line.substring(found.range.last + 1)} ${plain.getOrNull(index + 1).orEmpty()}"
                    val labels = if (start.isEmpty()) letter.labels(index) else emptyList()
                    (labels + "${plain.getOrNull(index - 1).orEmpty()} $start").any {
                        isDue(it.takeLast(90), after.take(60))
                    }
                }
            }
            .map { it.date }
            .toSet()

    private fun reference(): String? {
        after(purpose)?.let {
            return it
        }
        val number =
            plain.indices.firstNotNullOfOrNull { index ->
                val match = numbered.find(plain[index]) ?: return@firstNotNullOfOrNull null
                val rest = lines[index].drop(match.range.last + 1).trim(' ', ':')
                rest.ifEmpty { letter.value(index) }?.takeIf { it.length in 3..30 && it.any(Char::isDigit) }
            }
        return number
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
        val asks =
            Regex(
                """uberweisen sie|bitte (uberweisen|zahlen|begleichen|bezahlen)|um uberweisung|zahlbar (bis|""" +
                    """innerhalb|ohne|sofort|binnen|nach)|zahlungsziel|zahlen sie (bitte|bis|den|diesen|innerhalb|""" +
                    """spatestens)|(ist|sind|wird) (am|bis|zum|spatestens) .{5,25}fallig|fallig (am|bis|zum)|""" +
                    """falligkeit|verwendungszweck|erwarten wir|bis (zum )?.{6,20} (zu )?(uberweisen|zahlen)|""" +
                    """pay by|""" +
                    """please (pay|transfer|remit)|due date|amount due|total due|payment terms"""
            )
        val firm =
            Regex("""uberweisen sie|um uberweisung|verwendungszweck|zahlbar bis|bitte zahlen|payment reference""")
        val settled =
            Regex(
                """bezahlt (mit|am|per)|bereits (bezahlt|beglichen)|(dankend|betrag) .{0,20}erhalten|paid (by|with|""" +
                    """on|in full)|already (been )?paid|nichts (zu )?uberweisen|keine (uberweisung|zahlung) (notig|""" +
                    """erforderlich)|no payment (is )?(due|required)|keine rechnung|kartenzahlung"""
            )
        val debit =
            Regex("""lastschrift|abgebucht|buchen .{0,60}\bab\b|ziehen .{0,60}\bein\b|eingezogen|direct debit|mandat""")
        val own = Regex("""(ihr(em|es|e|er)?|auf das) konto|uberwiesen auf|your (bank )?account|erstatt|gutschrift""")
        val account = Regex("""(?i)\b[A-Z]{2}\s?[\dOISB]{2}(?:\s?[\dA-Z]{4}){2,7}(?:\s?[\dA-Z]{1,4})?""")
        val misread = mapOf('O' to '0', 'I' to '1', 'L' to '1', 'S' to '5', 'B' to '8')
        val money =
            Regex(
                """(-\s?)?(€|£|\$|eur|gbp|usd|chf)?\s?(?<![\d.,])(\d{1,3}(?:[. ']\d{3})+[.,]\s?\d{2}|""" +
                    """\d{1,3}(?:,\d{3})+\.\d{2}|\d+[.,]\s?\d{2})(?![\d.,]*\d|\s?%)\s?(€|£|\$|eur|gbp|usd|chf)?"""
            )
        val ranks =
            listOf(
                Regex(
                    """zu zahlen(der betrag)?|zahlbetrag|zahlungsbetrag|offener betrag|nachzahlung|total due|""" +
                        """amount due|balance due|to pay|^betrag\b|gesamtforderung|(uberweisen|zahlen) sie|""" +
                        """verwarnungsgeld von"""
                ),
                Regex(
                    """rechnungsbetrag|rechnungssumme|rechnungsendbetrag|gesamtbetrag|endbetrag|gesamtsumme|""" +
                        """bruttobetrag|jahresbeitrag|\btotal\b|^gesamt\b|^summe\b(?! netto)"""
                ),
            )
        val dueLabel =
            Regex(
                """(zahlbar bis|fallig(keit)?( am| bis| zum)?|due( date| by| on)?|zahlungsziel|ist am|""" +
                    """falligkeitsdatum)( zum)?[:\s]*$"""
            )
        val sentence = Regex("""(uberweisen|zahlen) sie|\bvon$""")
        val until = Regex("""(bis|spatestens)( spatestens)?( zum| am)?\s*$|\bby\s*$""")
        val since = Regex("""\bvo[mn] [^a-z]{6,14}(\p{L}+ \d{4} )?bis""")
        val paying = Regex("""zahl|uberweis|begleich|erwarten|konto|\bpay|transfer|betrag|fallig""")
        val within =
            Regex(
                """(?:innerhalb von|binnen|within|zahlungsziel:?) (\d{1,2}) (?:tage|days)|(\d{1,2}) (?:tage|""" +
                    """days) (?:netto|net|ohne abzug)|(\d{1,2}) days to pay"""
            )
        val skonto = Regex("""skonto|discount""")
        val purpose = Regex("""(verwendungszweck|payment reference|zahlungsreferenz)\b:?""")
        val recipient = Regex("""^(zahlungs)?(empfanger|kontoinhaber|account name|beneficiary|payee)\b:?""")
        val numbered =
            Regex(
                """(rechnungsnummer|rechnungs-?nr\.?|rechnung nr\.?|^rechnung|invoice (number|no\.?)|""" +
                    """kassenzeichen)\s?:?"""
            )
    }
}
