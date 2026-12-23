package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** @agent claude-opus-5-6 */
internal class Subject(private val letter: Letter) {
    val line: String? by lazy { above() ?: if (letter.isReceipt) null else named() }

    private fun above(): String? {
        val end = letter.salutation ?: return null
        val index = (end - 1 downTo maxOf(0, end - 4)).firstOrNull { !isAside(it) && !isCell(it) } ?: return null
        val isNear = index == end - 1 || kind.containsMatchIn(letter.plain[index])
        return if (isNear && isTitle(index)) joined(index) else null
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
                kind.containsMatchIn(plain) &&
                    !numbered.containsMatchIn(plain) &&
                    !isAside(index) &&
                    !letter.isListed(index) &&
                    isTitle(index)
            }
            ?.let { index ->
                val next = letter.lines.getOrNull(index + 1).orEmpty()
                val goesOn = next.firstOrNull()?.isLowerCase() == true || month.matches(plain(next))
                if (goesOn && isTitle(index + 1)) "${letter.lines[index]} $next" else letter.lines[index]
            }

    private fun isCell(index: Int): Boolean =
        letter.isListed(index) || (index == 0 || !letter.isAlone(index)) && !kind.containsMatchIn(letter.plain[index])

    private fun isTitle(index: Int): Boolean {
        val line = letter.lines[index]
        val isLong = line.contains(' ') || kind.containsMatchIn(letter.plain[index])
        val isKind = kind.containsMatchIn(letter.plain[index])
        val isHalf = half.containsMatchIn(letter.plain[index]) || !isKind && spoken.containsMatchIn(letter.plain[index])
        return line.length in 5..110 && line.count { it.isLetter() } >= 5 && !line.endsWith(".") && isLong && !isHalf
    }

    private fun isAside(index: Int): Boolean {
        val line = letter.plain[index]
        val next = letter.plain.getOrNull(index + 1).orEmpty()
        return aside.containsMatchIn(line) ||
            stamped.containsMatchIn(plain(letter.rows[letter.rowOf(index)])) ||
            place.matches(line) ||
            month.matches(line) && PrintedDate.month(line.substringBefore(' ')) != null ||
            road.containsMatchIn(line) ||
            street.matches(line) && city.containsMatchIn(next) ||
            street.matches(next) && city.containsMatchIn(letter.plain.getOrNull(index + 2).orEmpty()) ||
            letter.readers.any { it in line } ||
            !kind.containsMatchIn(line) && (isRepeated(index) || listOf(office, fact).any { it.containsMatchIn(line) })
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
        val (words, numbers) = short.orEmpty().split(' ').partition { word -> word.any { it.isLetter() } }
        val isBare = words.isNotEmpty() && words.all { plain(it) in bare || ending.containsMatchIn(plain(it)) }
        val isUndated = numbers.none(::isYear)
        return when {
            short == null -> (type ?: "Kassenbon".takeIf { letter.isReceipt })?.let { dated(it, date) }
            isBare && isUndated -> dated(words.joinToString(" "), date) ?: short
            else -> short
        }
    }

    private fun isYear(number: String): Boolean {
        val (first, second) = year.matchEntire(number)?.destructured ?: return false
        return second.isEmpty() || second.toInt() == first.toInt() + 1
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
        val all = named.replace(Regex("""\s+"""), " ").trim(' ', ':', '-', '–', ',', '·', '.').split(' ')
        val words = all.filterNot { counted.matches(it) && !isYear(it) }.ifEmpty { all }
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
                    """abschrift|kostenplan|kostenvoranschlag|kostenberechnung)\b"""
            )
        val numbered = Regex("""(nummer|datum|number|date)\b|:$""")
        val street = Regex("""\p{L}[\p{L} .-]+ \d{1,4}\s?[a-z]?""")
        val road =
            Regex("""(strasse|str\.|weg|platz|allee|gasse|ring|damm|ufer|street|road|avenue|lane) \d{1,4}\s?[a-z]?$""")
        val city = Regex("""^\d{5} \p{L}""")
        val counted = Regex("""20\d{2}[-/]\d{1,4}""")
        val ending = Regex("""(rechnung|bestatigung)$""")
        val year = Regex("""(?:\d{1,2}[./-])?20(\d{2})(?:[-/](?:20)?(\d{2}))?""")
        val half =
            Regex(
                """(,| (und|oder|der|die|das|den|dem|des|fur|von|vom|mit|zu|zum|zur|in|im|auf|an|am|bis|wir|sie|""" +
                    """wenn|""" +
                    """dass|ob|weil|als|sowie|bei|nach|vor|aus|ihre?[rnms]?|unsere?[rnms]?|eine?[rnms]?))$|""" +
                    """^(den|dem|des|und|oder|sowie|mit|bei|als|dass|wenn|ob|zu|zum|zur|bis)\b"""
            )
        val spoken =
            Regex(
                """\b(bitte|wir|sie|ihnen|uns|ich|ist|sind|wird|werden|wurden?|haben|hat|kann|konnen|mochten?|muss|""" +
                    """mussen|soll|sollte|darf|gilt|gelten|gehort|gehoren|betragt|endet|beginnt|lauft|umfasst|""" +
                    """enthalt|erhalten|bestatigen|bleibt|steigt|kostet|liegt|steht|findet|bitten|danken|freuen|""" +
                    """gemass|please|we|you|are|is|has|have|will)\b"""
            )
        val office =
            Regex(
                """^(\p{L}[\p{L}.-]* ){0,3}\p{L}*(amt|abteilung|referat|dezernat|fachbereich|fachdienst|sachgebiet|""" +
                    """stelle|behorde|kasse|buro|verwaltung|zentrum|center|dienst|direktion|ministerium|gericht|""" +
                    """kammer|verband|sekretariat|kanzlei|praxis|zentrale|kundenservice)( \p{L}+| \d+)?$|""" +
                    """\b(g?gmbh|mbh|ag|kg|e\. ?v\.?|inh\.|inhaber(in)?)(\s|$)"""
            )
        val fact =
            Regex(
                """\d ?(m²|m2|qm|zimmer|kwh|etage|og\b|eg\b)|wohnflache|\betage|geschoss|^(umfang|gegenstand|lage|""" +
                    """objekt|grundstuck|wohnung|leistungen|versichert\p{L}*|tarif|laufzeit|beginn)\b|""" +
                    """(strasse|str\.|weg|platz|allee|gasse|ring|damm|ufer) \d"""
            )
        val month = Regex("""\p{L}{3,9} 20\d{2}""")
        val stamped = Regex("""^\d{1,2}[./]\d{1,2}[./]\d{2,4},? \d{1,2}:\d{2}\b""")
        val shouted = Regex("""\p{Lu}{5,}""")
        val place = Regex("""\p{L}[\p{L} ./()-]+,( den)? [\d. ]*\p{L}* ?\d{4}""")
        val aside =
            Regex(
                """^\(|^(vielen|herzlichen) dank|^thank|willkommen|welcome|\b\d{5} \p{L}|@|www\.|""" +
                    """https?:|^(tel|fax|telefon|phone|mobil|seite|page)\b|^[\d\s./:-]+$|""" +
                    """nummer\b|\bnr\. ?:|zeichen\b|datum\b|^date\b|^unser|^ihre? (nachricht|""" +
                    """zeichen|ansprech)|iban|""" +
                    """auskunft|bearbeiter|\bblz\b|bankleitzahl|\bbic\b|^(frau|herrn?|familie)\b|""" +
                    """verwendungszweck|(verbrauchs|liefer|zahler|""" +
                    """abnahme)""" +
                    """stelle\b|zeitraum\b|^(objekt|kunde|kundin|konto|patient(in)?|mieter(in)?|mitglied)\b"""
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
                Regex("""(?i)\b(seite|blatt|page) \d{1,2}( (von|of) \d{1,2})?\b|\s\d{1,2} (von|of) \d{1,2}$""") to "",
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
