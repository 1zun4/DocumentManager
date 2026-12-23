package net.ccbluex.documentmanager.sorting

import net.ccbluex.documentmanager.payment.Amount

/** @agent claude-opus-5-6 */
internal class Figure(val amount: Amount, val label: String, val isMinus: Boolean, val hasCurrency: Boolean) {
    fun isOf(label: Regex): Boolean = label.containsMatchIn(this.label)

    companion object {
        private const val CURRENCY = """€|£|\$|euro\b|eur(?!\p{L})|gbp|usd|s?fr\.|chf"""

        private val money =
            Regex(
                """(-\s?)?($CURRENCY)?\s?(?<![\d.,/]|[\p{L}\d]-)(\d{1,3}(?:\.\d{3})+(?:,\s?\d{2}|""" +
                    """\.\d{2}(?=\s?(?:€|eur))|""" +
                    """,?[-–]{1,2})?|\d{1,3}(?:[ ']\d{3})+(?:[.,]\s?\d{2}|[.,]?[-–]{1,2})?|""" +
                    """\d{1,3}(?:,\d{3})+\.\d{2}|""" +
                    """\d+(?:,\s?\d{2}|\.\s?\d{2}(?!\.))|\d+[.,][-–]{1,2}|\d+)""" +
                    """(?![\d.,/]*\d|\s?%)\s?($CURRENCY)?(-(?![\d-]))?"""
            )

        private val unit =
            Regex(
                """^\s*(stk|stuck|std|stunden|tage|kg|km|l|m|m2|m²|qm|m3|m³|cbm|kwh|x|psch|liter|cent|ct|ziffer|""" +
                    """min)\b"""
            )

        private val fraction = Regex("""[.,]\s?\d{2}$""")
        private val day = Regex("""([0-3]?\d)\.(0\d|1[0-2])""")

        fun all(text: String): List<Figure> {
            var start = 0
            return money
                .findAll(text)
                .mapNotNull { match ->
                    val (minus, sign, number, currency) = match.groupValues.drop(1)
                    val isTrailing = match.groupValues[5].isNotEmpty()
                    val before = text.substring(start, match.range.first)
                    val after = text.drop(match.range.last + 1)
                    val at = match.groups[3]?.range?.first ?: return@mapNotNull null
                    val isTorn = sign.isEmpty() && text.getOrNull(at - 1)?.isLetter() == true
                    val amount = parsed(number, sign + currency, after).takeUnless { isTorn } ?: return@mapNotNull null
                    start = match.range.last + 1
                    val isDash = minus.endsWith(' ') && before.isNotBlank() && !before.endsWith(CELL)
                    Figure(
                        amount = amount,
                        label = before.replace(CELL, " ").trim(),
                        isMinus = minus.isNotEmpty() && !isDash || isTrailing,
                        hasCurrency = sign.isNotEmpty() || currency.isNotEmpty(),
                    )
                }
                .toList()
        }

        private fun parsed(figures: String, sign: String, after: String): Amount? {
            val currency =
                when {
                    "£" in sign || "gbp" in sign -> "GBP"
                    "$" in sign || "usd" in sign -> "USD"
                    "chf" in sign || "fr" in sign -> "CHF"
                    else -> "EUR"
                }
            val isMoney = fraction.containsMatchIn(figures) && !day.matches(figures) && !unit.containsMatchIn(after)
            if (sign.isEmpty() && !isMoney) return null
            return Amount.parse(figures.trimEnd('-', '–', '.', ','), currency)
        }
    }
}

/** @agent claude-opus-5-6 */
internal class Passage(
    val text: String,
    val before: String,
    val figures: List<Figure>,
    val isListed: Boolean,
    val isPosition: Boolean,
    val isRate: Boolean,
) {
    val dates: List<PrintedDate> by lazy { PrintedDate.all(text) }

    fun speaksOf(words: Regex): Boolean = words.containsMatchIn(text)

    companion object {
        private val rates =
            Regex("""folgende|wie folgt|\braten\b|abschlage|falligkeit|zahlungstermin|zahlungsplan|\bfallig\b""")

        private fun isPlan(heading: String): Boolean = rates.containsMatchIn(heading) || heading.endsWith(":")

        fun all(letter: Letter): List<Passage> {
            val found = mutableListOf<Passage>()
            var heading = ""
            letter.paragraphs.forEach { (row, paragraph) ->
                val isRow = CELL in paragraph
                val texts = if (isRow) listOf(paragraph) else letter.sentences(paragraph)
                texts.forEach { text ->
                    val before = found.lastOrNull()?.text.orEmpty()
                    val passage = passage(repaired(figured(plain(text))), row, letter, before, heading)
                    if (!isRow) heading = passage.text
                    found += passage
                }
            }
            return found
        }

        private fun passage(plain: String, row: Int, letter: Letter, before: String, heading: String): Passage {
            val header = if (CELL in plain) letter.header(row).map(::plain) else emptyList()
            val cells = plain.split(CELL)
            val isLabelled = cells.size == header.size && cells.all { cell -> cell.any { it.isDigit() } }
            val labelled = if (isLabelled) header.zip(cells) { label, cell -> "$label $cell" } else cells
            val text = labelled.joinToString(CELL)
            val figures = Figure.all(text)
            val isPosition = letter.isPosition(row) && CELL in plain
            val isShort = text.length - figures.size * 8 < 50 && !text.endsWith('.')
            val name = figures.firstOrNull()?.label.orEmpty()
            val above = before.takeIf { words -> words.length < 60 && words.none { it.isDigit() } }.orEmpty()
            return Passage(
                text = text.replace(CELL, " "),
                before = before,
                figures =
                    figures.map { figure ->
                        val label = listOf(figure.label, name, above).firstOrNull { it.any(Char::isLetter) }.orEmpty()
                        Figure(figure.amount, label.takeLast(70), figure.isMinus, figure.hasCurrency)
                    },
                isListed = CELL in plain || isShort,
                isPosition = isPosition,
                isRate = CELL in plain && !isPosition && (isPlan(heading) || header.any(rates::containsMatchIn)),
            )
        }
    }
}
