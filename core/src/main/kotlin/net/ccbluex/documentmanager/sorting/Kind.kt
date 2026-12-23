package net.ccbluex.documentmanager.sorting

/** @agent claude-opus-5-6 */
internal enum class Kind(val german: String, val english: String, val isBill: Boolean, pattern: String) {
    PAYSLIP(
        "Gehaltsabrechnung",
        "Payslip",
        false,
        """(gehalts?|lohn|entgelt|bezuge|verdienst)-?(abrechnung|nachweis|mitteilung)|payslip|salary statement""",
    ),
    STATEMENT(
        "Kontoauszug",
        "Statement",
        false,
        """(konto|depot)-?auszug|kreditkarten-?abrechnung|(bank|account|card) statement""",
    ),
    REMINDER("Mahnung", "Reminder", true, """mahnung|zahlungserinnerung|payment reminder"""),
    CREDIT("Gutschrift", "Credit note", false, """gutschrift|credit note"""),
    OFFER("Angebot", "Quote", false, """angebot|kosten(voranschlag|plan|schatzung)|quotation|quote"""),
    CONFIRMATION(
        "Bestätigung",
        "Confirmation",
        false,
        """bestatigung|confirmation""",
    ),
    BILL("Rechnung", "Invoice", true, """(?<!be)rechnung|invoice|kostenberechnung|liquidation|honorarnote|faktura"""),
    DELIVERY("Lieferschein", "Delivery note", false, """lieferschein|delivery note|packing slip"""),
    NOTICE("Bescheid", "Notice", true, """bescheid|festsetzung|verwarnung"""),
    POLICY("Versicherungsschein", "Policy", true, """versicherungsschein|police|insurance policy"""),
    CONTRACT("Vertrag", "Contract", false, """vertrag|vertragszusammenfassung|contract|agreement"""),
    CANCELLATION("Kündigung", "Cancellation", false, """kundigung|cancellation"""),
    REPORT_CARD("Zeugnis", "Report card", false, """zeugnis|report card"""),
    CERTIFICATE("Urkunde", "Certificate", false, """urkunde|abschrift|certificate"""),
    ATTESTATION("Bescheinigung", "Attestation", false, """bescheinigung"""),
    RECEIPT("Kassenbon", "Receipt", false, """kassenbon|kassenzettel|quittung|receipt""");

    private val word = Regex("""\p{L}*($pattern)\b(?!-?(nr|nummer|no|number)\b)""")
    private val title =
        Regex("""^(\d\. |ihre? |unsere? |neuer? |your |schriftliche |letzte |heil- und )?\p{L}*($pattern)\b(?!-)""")

    private fun start(plain: String): Int? = word.find(plain)?.range?.first

    private fun opens(line: String): Boolean = title.containsMatchIn(line)

    companion object {
        private val numbered = Regex("""^(rechnungs?-?\s?(nummer|nr|datum|betrag|summe)|invoice (number|no|date))\b""")
        private val labels =
            mapOf(
                DELIVERY to Regex("""^(lieferschein|delivery note)-?\s?(nummer|nr|no)\b"""),
                OFFER to Regex("""^(angebots?|quote)-?\s?(nummer|nr|no)\b"""),
                CREDIT to Regex("""^(gutschrifts?|credit note)-?\s?(nummer|nr|no)\b"""),
            )
        private val referring = Regex("""^(zu |laut |gemass |zum |zur |ihr schreiben|unser schreiben)""")
        private val till = Regex("""\b(kasse|bon|tse|girocard|kartenzahlung|cashier|bar gegeben)\b""")

        fun named(word: String): Kind? = entries.find { it.opens(word) }

        fun of(letter: Letter): Kind? {
            val lines = letter.plain
            val head =
                (0 until minOf(letter.salutation ?: 25, 25, lines.size)).filterNot { at ->
                    val isLabel = lines[at] in setOf("vertrag", "police") && letter.value(at) != null
                    isLabel || '@' in lines[at] || referring.containsMatchIn(lines[at])
                }
            val subject = letter.subject?.let(::plain)?.takeUnless { referring.containsMatchIn(it) }?.let(::first)
            val headings = head.mapNotNull { at -> entries.find { it.opens(lines[at]) } }
            val bill =
                headings.firstOrNull { it == BILL || it == REMINDER }
                    ?: BILL.takeIf { head.any { numbered.containsMatchIn(lines[it]) } }
            val isAboutBill = subject in setOf(OFFER, DELIVERY, CONFIRMATION, CONTRACT, ATTESTATION)
            val labelled = head.firstNotNullOfOrNull { at ->
                labels.entries.find { it.value.containsMatchIn(lines[at]) }?.key
            }
            val found = if (isAboutBill && bill != null) bill else subject ?: bill ?: headings.firstOrNull() ?: labelled
            return found?.takeUnless { it == CONTRACT && letter.salutation != null }
                ?: RECEIPT.takeIf { letter.isReceipt && till.containsMatchIn(letter.plain.joinToString(" ")) }
        }

        private fun first(line: String): Kind? {
            val found = entries.mapNotNull { kind -> kind.start(line)?.let { kind to it } }.sortedBy { it.second }
            val kinds = found.map { it.first }
            val isBilled = BILL in kinds && (kinds - BILL).all { it == CONFIRMATION || it == DELIVERY }
            return if (isBilled) BILL else kinds.firstOrNull()
        }
    }
}
