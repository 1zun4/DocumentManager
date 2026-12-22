package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** @agent claude-opus-5-6 */
internal class Subject(private val letter: Letter) {
    val line: String? by lazy { above() ?: if (letter.isReceipt) null else named() }

    private fun above(): String? {
        val end = letter.salutation ?: return null
        return (end - 1 downTo maxOf(0, end - 4)).firstOrNull { !isAside(it) }?.takeIf(::isTitle)?.let(::joined)
    }

    private fun joined(index: Int): String {
        val line = letter.lines[index]
        val before = letter.lines.getOrNull(index - 1) ?: return line
        val goesOn = line.first().isLowerCase() && isTitle(index - 1) && !isAside(index - 1)
        return if (goesOn) "$before $line" else line
    }

    private fun named(): String? =
        letter.plain.indices
            .take(40)
            .firstOrNull { index ->
                val plain = letter.plain[index]
                kind.containsMatchIn(plain) && !numbered.containsMatchIn(plain) && !isAside(index) && isTitle(index)
            }
            ?.let { index ->
                val next = letter.lines.getOrNull(index + 1).orEmpty()
                val goesOn = next.firstOrNull()?.isLowerCase() == true || month.matches(plain(next))
                if (goesOn && isTitle(index + 1)) "${letter.lines[index]} $next" else letter.lines[index]
            }

    private fun isTitle(index: Int): Boolean {
        val line = letter.lines[index]
        val isLong = line.contains(' ') || kind.containsMatchIn(letter.plain[index])
        return line.length in 5..110 && line.count { it.isLetter() } >= 5 && !line.endsWith(".") && isLong
    }

    private fun isAside(index: Int): Boolean {
        val line = letter.plain[index]
        val next = letter.plain.getOrNull(index + 1).orEmpty()
        return aside.containsMatchIn(line) ||
            place.matches(line) ||
            road.containsMatchIn(line) ||
            street.matches(line) && city.containsMatchIn(next) ||
            street.matches(next) && city.containsMatchIn(letter.plain.getOrNull(index + 2).orEmpty()) ||
            letter.readers.any { it in line } ||
            !kind.containsMatchIn(line) && isRepeated(index)
    }

    private fun isRepeated(index: Int): Boolean {
        val words = letter.wordsByLine[index]
        return letter.plain.indices.any { at ->
            val other = if (at == index) emptyList() else letter.wordsByLine[at]
            other.size >= words.size && words.indices.all { isAlike(words[it], other[it]) }
        }
    }

    fun title(date: LocalDate?, type: String?, sender: String?): String? {
        val short = line?.let { shortened(without(it, sender)) }?.takeIf { it.length >= 4 }
        val words = plainWords(short.orEmpty())
        val isBare = words.isNotEmpty() && words.all { it in bare }
        return when {
            short == null -> (type ?: "Kassenbon".takeIf { letter.isReceipt })?.let { dated(it, date) }
            isBare -> dated(short, date) ?: short
            else -> short
        }
    }

    private fun without(line: String, sender: String?): String {
        val at = line.indexOf(sender ?: return line, ignoreCase = true)
        if (at <= 0) return line
        val isAtEnd = plainWords(line.drop(at + sender.length)).all { it in legalForms }
        return if (isAtEnd) line.take(at).trim() else line
    }

    private fun dated(word: String, date: LocalDate?): String? {
        val language = if (plain(word) in english) Locale.ENGLISH else Locale.GERMAN
        return date?.let { "$word ${it.month.getDisplayName(TextStyle.FULL, language)} ${it.year}" }
    }

    private fun shortened(line: String): String {
        val period = Period.spanned(plain(line))
        val open = if (period == null) line else "${line.replace(span, " ")} $period"
        val named = rewrites.fold(open) { text, (pattern, replacement) -> text.replace(pattern, replacement) }
        val words = named.replace(Regex("""\s+"""), " ").trim(' ', ':', '-', '–', ',', '·', '.').split(' ')
        val kept = words.runningReduce { all, word -> "$all $word" }.lastOrNull { it.length <= 60 } ?: words.first()
        val text = kept.trim(' ', ':', '-', '–', ',', '·', '.')
        val isShouted = text.none { it.isLowerCase() }
        val shown = if (isShouted) text.lowercase() else text.replace(shouted) { it.value.lowercase().titled() }
        return shown.titled()
    }

    private fun String.titled(): String = replaceFirstChar { it.titlecase() }

    companion object {
        val kind =
            Regex(
                """((?<!be)rechnung|invoice|bescheid|vertrag|contract|agreement|mahnung|zahlungserinnerung|""" +
                    """zusammenfassung|bestatigung|confirmation|urkunde|certificate|zeugnis|abrechnung|gutschrift|""" +
                    """credit note|angebot|quotation|lieferschein|delivery note|protokoll|bescheinigung|quittung|""" +
                    """statement|kontoauszug|versicherungsschein|police|bericht|report|einladung|festsetzung|""" +
                    """payslip|""" +
                    """abschrift)\b"""
            )
        val numbered = Regex("""(nummer|datum|number|date)\b|:$""")
        val street = Regex("""\p{L}[\p{L} .-]+ \d{1,4}\s?[a-z]?""")
        val road =
            Regex("""(strasse|str\.|weg|platz|allee|gasse|ring|damm|ufer|street|road|avenue|lane) \d{1,4}\s?[a-z]?$""")
        val city = Regex("""^\d{5} \p{L}""")
        val month = Regex("""\p{L}{3,9} 20\d{2}""")
        val shouted = Regex("""\p{Lu}{5,}""")
        val place = Regex("""\p{L}[\p{L} ./()-]+,( den)? [\d. ]*\p{L}* ?\d{4}""")
        val aside =
            Regex(
                """^\(|^(vielen|herzlichen) dank|^thank|willkommen|welcome|\b\d{5} \p{L}|@|www\.|""" +
                    """https?:|^(tel|fax|telefon|phone|mobil|seite|page)\b|^[\d\s./:-]+$|""" +
                    """nummer\b|\bnr\. ?:|zeichen\b|datum\b|^date\b|^unser|^ihre? (nachricht|""" +
                    """zeichen|ansprech)|iban|""" +
                    """auskunft|bearbeiter|^(frau|herrn?|familie)\b"""
            )
        val bare =
            "rechnung invoice mahnung gutschrift abrechnung quittung angebot lieferschein kassenbon entgeltabrechnung"
                .split(' ')
                .toSet()
        val english = setOf("invoice", "receipt", "contract", "statement", "letter", "bill", "payslip")
        val span =
            Regex(
                """(?i)(f[üu]r )?(d[ei]e |den |das )?(zeit(raum)?|abrechnungszeitraum)?\s?(vom|""" +
                    """von) .*?\b(20\d{2}) bis (zum )?.*?\b(20\d{2})"""
            )
        val rewrites =
            listOf(
                Regex("""(?i)\s(zum|ab|ab dem|vom|am|bis zum) \d{1,2}\. ?(\p{L}+|\d{1,2}\.) ?20\d{2}""") to "",
                Regex("""(?i)^(betreff|betr\.?|subject|re)\s?:\s*""") to "",
                Regex("""(?i)^(ihre?|unsere?|your|our)\s+(neuer?s?\s+)?""") to "",
                Regex("""\([^)]*\)?""") to " ",
                Regex("""(?i)\b(f[üu]r|for|zum|im)\s+(das|die|den)\s+(jahr|kalenderjahr|monat|zeitraum)\s+""") to "",
                Regex("""(?i)\b(f[üu]r|for)\s+(?=(\d{1,2}/|\p{L}{3,9} )?20\d{2}\b)""") to "",
                Regex("""(?i)\b(nr|no|nummer|number)\b[.:]?\s*""") to "",
                Regex(
                    """#?\b(?=[\p{L}\d/._-]*\d{3})(?!(19|20)\d{2}([-/](19|""" +
                        """20)?\d{2})?\b(?![-/]?\d))(?!\d{1,2}[./]20\d{2}\b)[\p{L}\d][\p{L}\d/._-]{3,}"""
                ) to " ",
            )
    }
}
