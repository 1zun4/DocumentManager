package net.ccbluex.documentmanager.sorting

import java.time.LocalDate

/** @agent claude-opus-5-6 */
public data class Deadline(val sentence: String, val reminder: LocalDate)

/** @agent claude-opus-5-6 */
internal class Deadlines(private val letter: Letter, private val today: LocalDate) {
    val next: Deadline? by lazy {
        val sent = letter.date ?: return@lazy null
        (sentences() + letter.rows.filter { CELL in it })
            .filter { it.length <= 400 }
            .mapNotNull { sentence -> last(sentence, sent)?.let { sentence to it } }
            .filter { (_, last) -> last > sent && last > today }
            .minByOrNull { it.second }
            ?.let { (sentence, last) ->
                Deadline(sentence.replace(CELL, " "), maxOf(last.minusDays(7), today.plusDays(1)))
            }
    }

    private fun sentences(): List<String> {
        val body = letter.rows.filterNot { CELL in it }
        val width = body.map { it.length }.sorted().let { it.getOrElse(it.size * 9 / 10) { 0 } }
        val paragraphs = mutableListOf<String>()
        var isOpen = false
        letter.rows.forEach { row ->
            val goesOn = isOpen && CELL !in row && !row.startsWith("-") && !row.startsWith("•")
            when {
                goesOn && paragraphs.last().endsWith("-") && row.first().isLowerCase() ->
                    paragraphs += paragraphs.removeAt(paragraphs.lastIndex).dropLast(1) + row
                goesOn -> paragraphs += "${paragraphs.removeAt(paragraphs.lastIndex)} $row"
                else -> paragraphs += row
            }
            isOpen = CELL !in row && row.length >= width * 0.7
        }
        return paragraphs.filterNot { CELL in it }.flatMap { it.split(end) }.map { it.trim() }
    }

    private fun last(sentence: String, sent: LocalDate): LocalDate? {
        val plain = plain(sentence)
        if (!action.containsMatchIn(plain) || noise.containsMatchIn(plain)) return null
        return named(plain) ?: agreed(plain) ?: counted(plain, sent) ?: warranted(plain, sent)
    }

    private fun named(plain: String): LocalDate? =
        PrintedDate.all(plain)
            .firstOrNull { found ->
                val before = plain.substring(0, found.range.first)
                until.containsMatchIn(before) || before.endsWith("zum ") && ends.containsMatchIn(plain)
            }
            ?.date

    private fun counted(plain: String, sent: LocalDate): LocalDate? {
        if (!received.containsMatchIn(plain) && !objection.containsMatchIn(plain)) return null
        return within.find(plain)?.let { after(sent, it, 1) }
    }

    private fun agreed(plain: String): LocalDate? {
        val notice = notice.find(plain) ?: return null
        return letter.plain.indices.firstNotNullOfOrNull { index ->
            val term = term.find(letter.plain[index]) ?: return@firstNotNullOfOrNull null
            val rest =
                letter.plain[index].drop(term.range.last + 1).ifBlank { letter.plain.getOrNull(index + 1).orEmpty() }
            PrintedDate.all(rest).firstOrNull()?.let { after(it.date, notice, -1) }
        }
    }

    private fun warranted(plain: String, sent: LocalDate): LocalDate? {
        val length = warranty.find(plain) ?: return null
        val bought =
            letter.plain.indices.firstNotNullOfOrNull { index ->
                val line = letter.plain[index]
                val isPurchase = line.startsWith("kaufdatum") || line.startsWith("date of purchase")
                val next = letter.plain.getOrNull(index + 1).orEmpty()
                if (isPurchase) PrintedDate.all("$line $next").firstOrNull()?.date else null
            }
        return after(bought ?: sent, length, 1)
    }

    private fun after(date: LocalDate, match: MatchResult, sign: Int): LocalDate? {
        val count = (numbers[match.groupValues[1]] ?: match.groupValues[1].toIntOrNull() ?: return null) * sign.toLong()
        val unit = match.groupValues[2]
        return when {
            unit.startsWith("tag") || unit.startsWith("day") -> date.plusDays(count)
            unit.startsWith("woche") || unit.startsWith("week") -> date.plusWeeks(count)
            unit.startsWith("monat") || unit.startsWith("month") -> date.plusMonths(count)
            else -> date.plusYears(count)
        }
    }

    private companion object {
        val numbers: Map<String, Int> =
            listOf(
                    "ein eine einen einem einer eines a one" to 1,
                    "zwei two" to 2,
                    "drei three" to 3,
                    "vier four" to 4,
                    "funf five" to 5,
                    "sechs six" to 6,
                    "acht eight" to 8,
                    "zehn ten" to 10,
                    "zwolf twelve" to 12,
                    "vierzehn fourteen" to 14,
                    "dreissig thirty" to 30,
                )
                .flatMap { (words, number) -> words.split(' ').map { it to number } }
                .toMap()

        private const val LENGTH =
            """(\d{1,3}|[a-z]+) (tag(?:e[ns]?)?|wochen?|monat(?:e[ns]?|s)?|jahre?[ns]?|days?|weeks?|months?|""" +
                """years?)\b"""
        val end =
            Regex(
                """(?<=[.!?])(?<!\b(?:Abs|Nr|Dr|Str|St|bzw|ca|Art|Mr|Mrs|Ms|No|z|B|d|h|i|S|u|a)\.)""" +
                    """(?!(?<=\b\d{1,2}\.)\s+(?:Jan|Feb|M[äa]r|Apr|Mai|Jun|Jul|Aug|Sep|Okt|Nov|Dez))""" +
                    """\s+(?=[\p{Lu}„"(])"""
            )
        val action =
            Regex(
                """widerspr|einspruch|bekanntgabe|klage\b|rechtsbehelf|anfecht|angefochten|kundig|kundbar|beenden|""" +
                    """antwort|ruckmeld|zuruck|(senden|schicken|reichen|geben|teilen|melden|stimmen|fullen|""" +
                    """legen) sie|""" +
                    """einreichen|einzureichen|zustimm|garantie|gewahrleistung|herstellungsfehler|object|""" +
                    """appeal|cancel|""" +
                    """terminate|reply|respond|return|send (us|back)|warranty|let us know"""
            )
        val noise =
            Regex(
                """widerruf|bestatig|confirm|withdraw|einwendung|jederzeit|ruckgabe|umtausch|""" +
                    """zuruckschicken|artikel|\bware|unused|""" +
                    """refund|uberweis|zahlen sie|\bzahlung|\bpay|wenn sie nicht widersprechen"""
            )
        val until = Regex("""(bis|spatestens|by|until|before|no later than)( spatestens)?( zum| am| dem| the)?\s*$""")
        val ends = Regex("""beenden|kundig|terminate|cancel""")
        val received =
            Regex(
                """bekanntgabe|(zustellung|zugang|erhalt|eingang) dies|dies(es|er) (schreiben|brief|mitteilung|""" +
                    """bescheid)|(of|after) this (letter|notice|decision)|date of this"""
            )
        val objection =
            Regex("""frist .*(einspruch|widerspruch|klage).* betragt|(einspruch|widerspruch|klage).* frist betragt""")
        val within = Regex("""(?:innerhalb|binnen|within|betragt)(?: von)? $LENGTH""")
        val notice =
            Regex(
                """(?:frist von|spatestens|notice of) $LENGTH (?:zum ende|vor (?:dem )?(?:ablauf|ende)|to the end|""" +
                    """before the end)"""
            )
        val term = Regex("""(erst|mindest|vertrags)?(laufzeit|ablauf|vertragsende)\b(?! der| des)(?!.*kundig)""")
        val warranty = Regex("""$LENGTH (?:ab kaufdatum|ab kauf|from (?:the )?(?:date of )?purchase)""")
    }
}
