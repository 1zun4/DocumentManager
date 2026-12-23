package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DaySerializer

/** @agent claude-opus-5-6 */
@Serializable
public data class Deadline(
    val sentence: String,
    @Serializable(with = DaySerializer::class) val last: LocalDate,
    val isPrinted: Boolean = true,
) {
    public fun reminder(today: LocalDate): LocalDate = maxOf(last.minusDays(7), today.plusDays(1))
}

/** @agent claude-opus-5-6 */
internal class Deadlines(private val letter: Letter) {
    val all: List<Deadline> by lazy {
        val sent = letter.date ?: return@lazy emptyList()
        (letter.sentences + letter.rows.filter { CELL in it })
            .filter { it.length <= 400 }
            .mapNotNull { last(it, sent) }
            .filter { it.last > sent }
            .sortedBy { it.last }
    }

    val answers: List<Deadline> by lazy { all.filterNot { assured.containsMatchIn(plain(it.sentence)) } }

    private fun last(sentence: String, sent: LocalDate): Deadline? {
        val plain = plain(sentence)
        val isAsked = listOf(action, asking, needing, allowing).any { it.containsMatchIn(plain) }
        if (!isAsked || noise.containsMatchIn(plain)) return null
        val shown = sentence.replace(CELL, " ")
        return (named(plain) ?: agreed(plain))?.let { Deadline(shown, it) }
            ?: counted(plain, sent)?.let { Deadline(shown, it, isPrinted = false) }
            ?: warranted(plain, sent)?.let { Deadline(shown, it) }
    }

    private fun named(plain: String): LocalDate? = PrintedDate.all(plain).firstOrNull { isLast(it, plain) }?.date

    private fun isLast(found: PrintedDate, plain: String): Boolean {
        val before = plain.substring(0, found.range.first)
        val start = before.replace(until, "").trimEnd()
        val isRange = period.containsMatchIn(start) || PrintedDate.all(start).any { it.range.last == start.lastIndex }
        val isState = lasting.containsMatchIn(start) || lasts.containsMatchIn(plain.substring(found.range.last + 1))
        return when {
            earliest.containsMatchIn(before) -> false
            closing.containsMatchIn(before) -> true
            until.containsMatchIn(before) -> !isRange && !isState
            else -> before.endsWith("zum ") && ends.containsMatchIn(plain)
        }
    }

    private fun counted(plain: String, sent: LocalDate): LocalDate? {
        if (!received.containsMatchIn(plain) && !objection.containsMatchIn(plain)) return null
        return within.find(plain)?.let(Term::of)?.after(sent)
    }

    private fun agreed(plain: String): LocalDate? {
        val notice = notice.find(plain)?.let(Term::of) ?: return null
        return letter.plain.indices.firstNotNullOfOrNull { index ->
            val term = term.find(letter.plain[index]) ?: return@firstNotNullOfOrNull null
            val rest =
                letter.plain[index].drop(term.range.last + 1).ifBlank { letter.plain.getOrNull(index + 1).orEmpty() }
            PrintedDate.all(rest).firstOrNull()?.let { notice.before(it.date) }
        }
    }

    private fun warranted(plain: String, sent: LocalDate): LocalDate? {
        val length = warranty.find(plain)?.let(Term::of) ?: return null
        val bought =
            letter.plain.indices.firstNotNullOfOrNull { index ->
                val line = letter.plain[index]
                val isPurchase = line.startsWith("kaufdatum") || line.startsWith("date of purchase")
                val next = letter.plain.getOrNull(index + 1).orEmpty()
                if (isPurchase) PrintedDate.all("$line $next").firstOrNull()?.date else null
            }
        return length.after(bought ?: sent)
    }

    private companion object {
        val action =
            Regex(
                """widerspr|einspruch|bekanntgabe|klage\b|rechtsbehelf|anfecht|angefochten|kundig|kundbar|beenden|""" +
                    """ruckmeld|einreichen|einzureichen|zustimm|garantie|gewahrleistung|herstellungsfehler|object|""" +
                    """appeal|cancel|terminate|reply|respond|return|send (us|back)|warranty|let us know"""
            )
        val asking =
            Regex(
                """\bbitte\b|\bplease\b|(^|, |: | und )(?!(erhalten|bekommen|finden|haben|sind|werden|konnen|""" +
                    """mussen|wollen|sollen|durfen|mochten) )\p{L}{3,}n sie\b|\bu\. ?a\. ?w\. ?g"""
            )
        val needing =
            Regex(
                """\b(wir|ich) (bitten|brauchen|benotigen|erwarten|erbitten|nehmen)\b|erbeten|""" +
                    """\b(bitten|brauchen|benotigen|erwarten|erbitten|nehmen) wir\b|\bmuss(en)? .{0,80}(vorliegen|""" +
                    """eingehen|eingegangen|bei uns|vollstandig|abgegeben|eingereicht|zuruck|unterschrieben)|""" +
                    """(frist|schluss|letzter tag|stichtag|ruckantwort|abgabe|anmeldung)\b.*(:|   )"""
            )
        val allowing =
            Regex(
                """\b(anmeldung|abgabe|antrag|bewerbung|abmeldung|teilnahme|stornierung|wechsel)\b.*\bmoglich|""" +
                    """zeit,? (sich|um|fur)|\b(frist|schluss|recht)\b.*\b(endet|ist der|lauft)|you can .*(until|by)"""
            )
        val noise =
            Regex(
                """widerruf|bestatigen wir|wir bestatigen|bestatigung|bestatigt|confirm|withdraw|einwendung|""" +
                    """arbeitsunfahig|geduld|\bbewahren|aufbewahr|betrag(?!t)|ausgleich|\bkonto\b|jederzeit|""" +
                    """ruckgabe|umtausch|""" +
                    """zuruckschicken|artikel|\bware|""" +
                    """unused|refund|uberweis|\bzahlen|""" +
                    """bezahl|begleich|\bzahlung|\bpay|wenn sie nicht widersprechen|haben wir|wir haben|""" +
                    """geschlossen|""" +
                    """gesperrt|\bwir (melden|senden|schicken|antworten)|(melden|senden|schicken) wir|""" +
                    """sie (erhalten|bekommen)|(erhalten|bekommen) sie|antwortet"""
            )
        val period = Regex("""(?<!\d)\d{1,2}\.\s?(\d{1,2}\.)?$""")
        val until = Regex("""(bis|spatestens|by|until|before|no later than)( spatestens)?( zum| am| dem| the)?\s*$""")
        val earliest =
            Regex("""\b(fruhestens|erst(mals)?|ab|nicht vor|earliest|from|not before)( zum| ab| am| dem| the)*\s*$""")
        val lasting =
            Regex(
                """\b(lauft|laufen|gilt|gelten|gultig|befristet|voraussichtlich|bleibt|besteht|dauert|verlangert|""" +
                    """valid|(day|week|month|year)s?)( (sich|nur|noch|zunachst|fest|mindestens))*$"""
            )
        val lasts = Regex("""^ (befristet|gultig|gesperrt|lauft|laufen|gilt|bestehen|besteht|dauert|valid)\b""")
        val closing =
            Regex(
                """(frist|schluss|recht|letzter tag|stichtag)\b.{0,40}?""" +
                    """( ist der| endet am| lauft bis( zum)?|:|   )\s*$"""
            )
        val assured = Regex("""garantie|gewahrleistung|herstellungsfehler|warranty""")
        val ends = Regex("""ohne (einhaltung einer )?(kundigungs)?frist|without notice""")
        val received =
            Regex(
                """bekanntgabe|nach (der )?(zustellung|zugang|erhalt)|(zustellung|zugang|erhalt|eingang) dies|""" +
                    """dies(es|er) (schreiben|brief|mitteilung|""" +
                    """bescheid)|(of|after) this (letter|notice|decision)|date of this"""
            )
        val objection =
            Regex("""frist .*(einspruch|widerspruch|klage).* betragt|(einspruch|widerspruch|klage).* frist betragt""")
        val within = Regex("""(?:innerhalb|binnen|within|betragt)(?: von)? ${Term.PATTERN}""")
        val notice =
            Regex(
                """(?:frist von|spatestens|notice of) ${Term.PATTERN} (?:zum ende|vor (?:dem )?(?:ablauf|ende)|""" +
                    """to the end|""" +
                    """before the end)"""
            )
        val term = Regex("""(erst|mindest|vertrags)?(laufzeit|ablauf|vertragsende)\b(?! der| des)(?!.*kundig)""")
        val warranty = Regex("""${Term.PATTERN} (?:ab kaufdatum|ab kauf|from (?:the )?(?:date of )?purchase)""")
    }
}
