package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** @agent claude-opus-5-6 */
class LetterTest {
    private val today = LocalDate.of(2026, 12, 22)
    private val sent = LocalDate.of(2026, 12, 3)

    @ParameterizedTest
    @ValueSource(
        strings =
            [
                "Datum 03.12.2026",
                "Datum: 3.12.26",
                "Rechnungsdatum   03.12.2026",
                "Rechnungsdatum:\n03. Dezember 2026",
                "Wiesenbrück, den 3. Dezember 2026",
                "Wiesenbrück, 03.12.2026",
                "2026-12-03",
                "3.12.26",
                "Wiesenbrück 3. Dezember 2026",
                "Ihr Ansprechpartner Tjark Behrens   03.12.2026",
                "Bescheinigung ausgegeben 03.12.2026",
                "December 3, 2026",
                "Invoice date   3 December 2026",
                "Date: 3rd Dec 2026",
                "Invoice Date: 2026-12-03",
                "Datum 03. 12. 2026",
                "Datum 3. Dezernber 2026",
                "03.12.2026   11:18   Kasse 5",
                "Rechnung Nr. 4711 vom 03.12.2026",
                "Bescheid vom 3. Dezember 2026",
                "Rechnungsnummer 123   Rechnungsdatum 03.12.2026   Fällig 17.12.2026",
                "Rechnungsdatum   Kundennummer   Fällig am\n03.12.2026   4711   17.12.2026",
                "Kundennummer   Rechnungsdatum\n4711   03.12.2026",
                "Rechnungsdatum / Lieferdatum: 03.12.2026",
                "Rechnungs- und Leistungsdatum   03.12.2026",
            ]
    )
    fun readsTheDate(line: String) {
        assertEquals(
            sent,
            letter(page("Musterwerk GmbH", "$line", "Sehr geehrte Damen und Herren,", "vielen Dank.")).date,
        )
    }

    @ParameterizedTest
    @ValueSource(
        strings =
            [
                "geboren am 03.12.1986",
                "Geburtsdatum: 03.12.1986",
                "geb. 03.12.1986 in Wiesenbrück",
                "Date of birth 3 December 1986",
                "Fällig am 03.12.2026",
                "Zahlbar bis 03.12.2026",
                "Due date: 3 December 2026",
                "Lieferdatum   03.12.2026",
                "Leistungszeitraum 03.11.2026 - 03.12.2026",
                "vom 03.11.2026 bis 03.12.2026",
                "Vertragsbeginn: 03.12.2026",
                "Datum 03.02.2027",
                "Ihr Schreiben vom 03.12.2026",
                "Order date 3 December 2026",
                "Telefon 03.12.20 26 99",
                "Eintritt 03.12.2016",
                "Kunde seit 03.12.2016",
                "Betrag   Datum\n03.12.2026   Einkauf   12,00",
                "Am Donnerstag, den 03.12.2026, um 19 Uhr laden wir Sie ein.",
                "Kundennummer   Lieferdatum\n4711   03.12.2026",
            ]
    )
    fun leavesOtherDatesAlone(line: String) {
        assertNull(letter(page("Musterwerk GmbH", "$line", "Sehr geehrte Damen und Herren,", "vielen Dank.")).date)
    }

    @Test
    fun picksTheLettersDateAmongOthers() {
        val text =
            page(
                "Praxis Dr. Muster",
                "Patientin Erika Muster, geb. 14.05.1986",
                "Datum 03.12.2026",
                "Behandlung am 20.11.2026",
                "Bitte zahlen Sie bis zum 03.01.2027.",
            )
        assertEquals(sent, letter(text).date)
    }

    @Test
    fun aPageWithoutFullStopsStaysFast() {
        val page = "Die Frist für den Widerspruch und den Einspruch ".repeat(240)
        assertNull(letter("Datum 03.12.2026\n$page").deadline)
    }

    @Test
    fun leavesTheDateEmptyWhenTwoAreEquallyLikely() {
        assertNull(letter(page("29.09.2026", "30.09.2026", "Sehr geehrte Damen und Herren,")).date)
    }

    @Test
    fun findsAKnownSenderInTheLetterhead() {
        val library =
            listOf(
                document("Moorlicht Energie"),
                document("BKK Küstenwind"),
                document("Erika Muster"),
                document("Stadt Moor"),
            )
        val text =
            page(
                "Moorlicht Energie GmbH",
                "Moorlicht Energie GmbH · Pappelallee 201 · 43705 Moor",
                "Frau",
                "Erika Muster",
                "Teichstraße 2",
                "43705 Moor",
                "Ihre Rechnung",
                "Sehr geehrte Frau Muster,",
                "Sie sind bei der BKK Küstenwind versichert.",
            )
        assertEquals("Moorlicht Energie", fill(text, library).correspondent)
    }

    @Test
    fun aSenderInTheAddressOrTheBodyIsNotTheSender() {
        val library = listOf(document("Musterwerk"), document("Amazon"))
        val body = "Amazon verlangt von Ihnen eine Antwort."
        val text =
            page("Musterwerk GmbH", "Teichstraße 2", "43712 Wiesenbrück", "Guten Tag,", body, "www.amazon.example")
        assertNull(fill(text, library).correspondent)
    }

    @Test
    fun findsASenderDespiteMisreadLetters() {
        val library = listOf(document("Spielzeugladen Kreiselpeter"), document("Möbelhaus Ankerplatz"))
        assertEquals("Möbelhaus Ankerplatz", fill("Möbe lhaus Ankerplatz\nLieferschein", library).correspondent)
        assertEquals("Spielzeugladen Kreiselpeter", fill("Spielzeugladen Kreise1peter\nBon", library).correspondent)
    }

    @Test
    fun namesTheSenderAboveTheAddress() {
        val address = page("Frau", "Erika Muster", "Teichstraße 2", "43712 Musterstadt", "Sehr geehrte Frau Muster,")
        fun sender(vararg head: String) = fill(page(*head, address)).correspondent
        assertEquals("Fernwort Deutschland", sender("Fernwort Deutschland GmbH, 43171 Hafenstedt"))
        assertEquals("Rahmenladen", sender("Rahmenladen", "Brunnenstraße 5, 43712 Musterstadt", "Tel. 040 123"))
        assertEquals("Alpenhof Versand", sender("Alpenhof Versand GesmbH, Dorfplatz 1, A-6020 Innstadt"))
        assertNull(sender("Kundenservice", "Turmweg 1, 43171 Hafenstedt"))
        assertEquals("Maple Works", sender("Maple Works, 12 Oak Street, Springfield, IL 62701 USA"))
        assertNull(sender("12 Oak Street", "Springfield, IL 62701 USA"))
        assertNull(sender("12 Oak Street", "Springfield, Illinois 62701 USA"))
        assertNull(sender("Ihr Vertrag", "Datum 03.12.2026"))
    }

    @Test
    fun namesANewSenderOnlyWhenTheLetterheadRepeatsIt() {
        val certain =
            page(
                "Malerbetrieb Tiedgen GmbH",
                "Malerbetrieb Tiedgen GmbH · Gewerbering 9 · 43711 Wiesenbrück",
                "Rechnung",
            )
        assertEquals("Malerbetrieb Tiedgen", fill(certain).correspondent)
        assertNull(fill("Erika Muster, Teichstraße 2, 43712 Wiesenbrück\nRechnung").correspondent)
        val own =
            page(
                "Frau",
                "Erika Muster",
                "Teichstraße 2",
                "43712 Wiesenbrück",
                "Erika Muster, Teichstraße 2, 43712 Wiesenbrück",
            )
        assertNull(fill(own).correspondent)
    }

    private val brand =
        listOf("2025-09-04", "2025-10-04").map { day ->
            val text =
                page(
                    "Nordfunk Netzbetrieb GmbH & Co. KG · Turmallee 8 · 43020 Oberfeldingen",
                    "Kundennummer   5512 0098 71",
                    "Datum   $day",
                    "Ihre Rechnung",
                    "Nordfunk Netzbetrieb GmbH & Co. KG   USt-IdNr. DE999115511",
                )
            document("Sternfunk", "Mobilfunk $day", listOf("Telefon"), "Rechnung", text)
        }

    @Test
    fun aLegalNameLeadsToTheBrandTheLibraryKnows() {
        val named =
            page(
                "Nordfunk Netzbetrieb GmbH & Co. KG · Turmallee 8 · 43020 Oberfeldingen",
                "Störung in Ihrem Gebiet",
                "Nordfunk Netzbetrieb GmbH & Co. KG",
            )
        assertEquals("Sternfunk", fill(named, brand).correspondent)
        assertEquals("Sternfunk", fill("Kundennummer: 5512 0098 71\nStörung in Ihrem Gebiet", brand).correspondent)
        assertEquals("Sternfunk", fill("Störung in Ihrem Gebiet\nUSt-IdNr. DE999115511", brand).correspondent)
        assertEquals("Nordfunk Netzbetrieb", fill(named).correspondent)
        assertNull(fill(named, listOf(document("Sternfunk"))).correspondent)
    }

    @Test
    fun leavesTheSenderOpenWhenTheAiServiceDid() {
        val text = page("Sternfunk", "Ihre Rechnung", "Sternfunk · Turmallee 8 · 43020 Oberfeldingen")
        val sorted = Draft(listOf(0), title = "Rechnung")
        assertEquals("Sternfunk", fill(text, brand).correspondent)
        assertNull(letter(text).fill(sorted, brand).correspondent)
    }

    @Test
    fun aNameOnlyMentionedInOtherLettersIsNoOnesName() {
        val payslip = page("Tischlerei Vossberg", "Krankenkasse BKK Küstenwind", "Auszahlungsbetrag 2.434,66")
        val library = listOf(document("Tischlerei Vossberg", text = payslip))
        val text = page("BKK Küstenwind", "BKK Küstenwind · Molenstraße 60 · 43100 Hafenstedt", "Ihr Bonus")
        assertNull(fill(text, library).correspondent)
    }

    @Test
    fun theReadersOwnCompanyOnlySendsItsOwnLetters() {
        val own = "Moorblick Grafik"
        val field = page(own, "Svenja Hollerbach", "Rohrdommelweg 14", "43712 Wiesenbrück")
        val others =
            listOf("Druckhaus Seestern", "Künstlerkasse Nord", "Schriftenwerk Kontur", "Marktweg").map { sender ->
                document(sender, text = page(field, "Guten Tag,", "$sender, Hafenkante 5, 43100 Hafenstedt"))
            }
        val invoice =
            page(own, "$own · Rohrdommelweg 14 · 43712 Wiesenbrück", "Café Morgenrot", "Marktplatz 7", "43711 Moor")
        val library = others + document(own, text = invoice)
        val incoming =
            page(field, "Guten Tag,", "$own   Auftraggeber", "Druckhaus Seestern, Hafenkante 5, 43100 Hafenstedt")
        assertEquals("Druckhaus Seestern", fill(incoming, library).correspondent)
        assertNull(fill(page(field, "Guten Tag,", "$own   Auftraggeber"), library).correspondent)
        assertEquals(own, fill(page(invoice, "Rechnung", "Guten Tag,"), library).correspondent)
    }

    @Test
    fun theFirstOfTwoKnownSendersWins() {
        val library = listOf(document("Marktweg"), document("Druckhaus Seestern"))
        val text =
            page(
                "Marktweg",
                "Kaufbestätigung",
                "Druckhaus Seestern",
                "Guten Tag,",
                "Druckhaus Seestern verschickt die Ware.",
            )
        assertEquals("Marktweg", fill(text, library).correspondent)
    }

    @Test
    fun aFolderPerYearFollowsTheDate() {
        val library =
            listOf(
                document("Kurvenschutz", "Beitrag 2025", listOf("Auto", "2024")),
                document("Kurvenschutz", "Beitrag 2026", listOf("Auto", "2025")),
                document("Hantelhof", "Kurse", listOf("Sport", "2025")),
                document("Moorlicht", "Strom", listOf("Haus", "2026")),
            )
        fun project(sender: String, date: String) = fill("$sender\nDatum $date\nNeues für Sie", library).project
        assertEquals(listOf("Auto", "2024"), project("Kurvenschutz", "13.11.2024"))
        assertEquals(listOf("Auto"), project("Kurvenschutz", "13.11.2026"))
        assertEquals(listOf("Sport"), project("Hantelhof", "13.11.2026"))
    }

    @Test
    fun aSenderFiledEverywhereGetsNoProject() {
        val library =
            listOf("Büro", "Einkäufe", "Kinder", "Technik").map { document("Kaufinsel", "Kauf $it", listOf(it)) }
        assertNull(fill("Kaufinsel\nKauf Büro\nGuten Tag,", library).project)
        val shared = library.map { it.copy(project = listOf("Firma") + it.project) }
        assertEquals(listOf("Firma"), fill("Kaufinsel\nKauf Büro\nGuten Tag,", shared).project)
    }

    @Test
    fun filesWhereTheSendersDocumentsAre() {
        val rent = listOf("Miete")
        val costs = listOf("Miete", "Nebenkosten")
        val library =
            listOf(
                document("Hausverwaltung Petersmann", "Betriebskosten 2024", costs, "Rechnung"),
                document("Hausverwaltung Petersmann", "Mietvertrag", rent, "Vertrag"),
                document("Hantelhof", "Mitgliedsvertrag", listOf("Verträge"), "Vertrag"),
            )
        val head = page("Hausverwaltung Petersmann", "Datum 03.12.2026", "")
        val bill = fill("${head}Betriebskostenabrechnung 2025\nSehr geehrte Frau Muster,", library)
        assertEquals(costs, bill.project)
        assertEquals("Betriebskosten 2025", bill.title)
        assertEquals("Rechnung", bill.type)
        val notice = fill("${head}Schornsteinfeger kommt\nSehr geehrte Frau Muster,", library)
        assertEquals(rent, notice.project)
        assertEquals("Schornsteinfeger kommt", notice.title)
        assertNull(notice.type)
        assertEquals(listOf("Verträge"), fill("Hantelhof\nNeue Zeiten", library).project)
        assertNull(fill("Kreiselpeter\nNeue Zeiten", library).project)
    }

    @Test
    fun leavesTheProjectEmptyWhenNothingDecides() {
        val library =
            listOf(
                document("Stadt Wiesenbrück", "Kita-Beitrag", listOf("Kinder"), "Bescheid"),
                document("Stadt Wiesenbrück", "Fahrzeugschein", listOf("Auto"), "Urkunde"),
            )
        assertNull(
            fill(page("Stadt Wiesenbrück", "Baustelle vor Ihrem Haus", "Sehr geehrte Frau Muster,"), library).project
        )
    }

    @Test
    fun knownNumbersDecideTheProject() {
        val library =
            listOf(
                document("Kurvenschutz", "Police", listOf("Auto"), text = "Vertrag KFZ 4410 2076 11"),
                document("Kurvenschutz", "Schein", listOf("Haus"), text = "Vertrag 7700 1234 55"),
            )
        assertEquals(listOf("Haus"), fill(page("Kurvenschutz", "Vertrag 7700 1234 55", "Änderung"), library).project)
    }

    @ParameterizedTest
    @ValueSource(
        strings =
            [
                "Rechnung HK-2026-1873",
                "Rechnung Nr. 2741",
                "Ihre Rechnung",
                "RECHNUNG",
                "Rechnung 2026/0338",
                "Rechnung Dezember 2026",
                "Rechnung für Dezember 2026",
            ]
    )
    fun aBareInvoiceGetsItsMonth(line: String) {
        val text = page("Datum 03.12.2026", "$line", "Sehr geehrte Frau Muster,", "wir berechnen:")
        assertEquals("Rechnung Dezember 2026", fill(text).title)
    }

    @Test
    fun shortensTheSubject() {
        fun title(line: String) =
            fill(page("Datum 03.12.2026", "$line", "Sehr geehrte Frau Muster,", "vielen Dank.")).title
        assertEquals("Stromrechnung 2025-2026", title("Ihre Stromrechnung für die Zeit vom 12.11.2025 bis 11.11.2026"))
        assertEquals("Beitrag 2027", title("Ihr Beitrag für 2027"))
        assertEquals("Rechnung für ärztliche Leistungen", title("RECHNUNG für ärztliche Leistungen"))
        assertEquals("", title("Vielen Dank für Ihre Bestellung!"))
        assertEquals("", title("Buchungsdatum 11.02.2026"))
        assertEquals("Kostenplan der Praxis", title("Kostenplan der Praxis\nBerlin, 02.12.2026"))
        assertEquals("Mieterhöhung", title("Betreff: Mieterhöhung zum 01.02.2027 (§ 558 BGB)"))
        assertEquals("Jahresabrechnung Erdgas 2025/2026", title("Jahresabrechnung Erdgas 2025/2026"))
        assertEquals(
            "Invoice December 2026",
            fill(page("Invoice date 3 December 2026", "INVOICE", "Invoice number 77")).title,
        )
    }

    @Test
    fun readsATransfer() {
        val text =
            page(
                "Musterwerk GmbH",
                "Datum 03.12.2026",
                "Netto 100,00 €",
                "Umsatzsteuer 19 % 19,00 €",
                "Rechnungsbetrag 119,00 €",
                "Bitte überweisen Sie den Betrag innerhalb von 14 Tagen.",
                "IBAN DE89 3704 0044 0532 0130 00",
                "Verwendungszweck: RG 4711",
            )
        val payment = Payment("", iban, amount = Amount(11900), reference = "RG 4711", due = LocalDate.of(2026, 12, 17))
        assertEquals(payment, letter(text).payment)
    }

    @Test
    fun readsAmountsInColumns() {
        val text =
            page(
                "Rechnungsdatum   Fällig am   Rechnungsbetrag",
                "03.12.2026   17.12.2026   1.119,00 €",
                "Bitte überweisen Sie den Betrag auf IBAN DE89 3704 0044 0532 0130 00",
            )
        assertEquals(Amount(111900), letter(text).payment?.amount)
        assertEquals(LocalDate.of(2026, 12, 17), letter(text).payment?.due)
    }

    @Test
    fun readsAnEnglishTransfer() {
        val text =
            page(
                "Invoice date 3 December 2026",
                "Total due £1,187.00",
                "Please pay by bank transfer within 30 days.",
                "Account name: Thimble & Fen Ltd",
                "IBAN: DE89 3704 0044 0532 0130 00",
                "Payment reference: TF-20418",
            )
        val due = LocalDate.of(2027, 1, 2)
        assertEquals(
            Payment("Thimble & Fen Ltd", iban, null, Amount(118700, "GBP"), "TF-20418", due),
            letter(text).payment,
        )
    }

    @Test
    fun repairsAMisreadIban() {
        val text = page("Rechnungsbetrag 119,00 €", "Zahlbar bis 03.01.2027", "IBAN DE89 37O4 0044 O532 013O 00")
        assertEquals(iban, letter(text).payment?.iban)
        assertNull(letter(text.replace("0044", "0045")).payment)
    }

    @ParameterizedTest
    @ValueSource(
        strings =
            [
                "Wir buchen den Betrag am 11.12.2026 von Ihrem Konto ab.",
                "Der Betrag wird per Lastschrift eingezogen.",
                "Bezahlt mit Karte am 03.12.2026.",
                "Betrag dankend erhalten.",
                "Das Guthaben überweisen wir auf Ihr Konto.",
                "Sie müssen nichts überweisen.",
                "Gutschrift: Wir erstatten Ihnen den Betrag.",
                "The amount will be collected by direct debit.",
                "Paid by credit card.",
            ]
    )
    fun asksForNothingWithoutATransfer(line: String) {
        assertNull(
            letter(page("Datum 03.12.2026", "Gesamtbetrag 119,00 €", "$line", "IBAN DE89 3704 0044 0532 0130 00"))
                .payment
        )
    }

    @Test
    fun anAmountWithTwoAnswersStaysEmpty() {
        val text =
            page(
                "Gesamtbetrag 119,00 €",
                "Gesamtbetrag 98,00 €",
                "Zahlbar bis 03.01.2027",
                "IBAN DE89 3704 0044 0532 0130 00",
            )
        assertNull(letter(text).payment?.amount)
    }

    @Test
    fun quotesTheSentenceThatNamesADeadline() {
        fun reminder(text: String) = letter("Datum 03.12.2026\n$text").deadline?.reminder(today)
        val objection = "Gegen diesen Bescheid kann innerhalb eines Monats nach Bekanntgabe Widerspruch erhoben werden."
        assertEquals(
            Deadline(objection, LocalDate.of(2027, 1, 3), isPrinted = false),
            letter(page("Datum 03.12.2026", "Rechtsbehelfsbelehrung", "$objection Er ist schriftlich einzulegen."))
                .deadline,
        )
        assertEquals(LocalDate.of(2027, 1, 8), reminder("Bitte antworten Sie uns bis zum 15. Januar 2027."))
        val split = "Bitte zahlen Sie auf das Konto 4711 00. Bitte antworten Sie uns bis zum 15. Januar 2027."
        assertEquals(LocalDate.of(2027, 1, 8), reminder(split))
        assertEquals(LocalDate.of(2027, 1, 8), reminder("Please reply by January 15, 2027."))
        assertEquals(LocalDate.of(2027, 1, 24), reminder("Der Vertrag kann bis zum 31.01.2027 gekündigt werden."))
        assertEquals(
            LocalDate.of(2027, 9, 23),
            reminder(
                page(
                    "Laufzeit   zwölf Monate, bis 31.12.2027",
                    "Er ist mit einer Frist von drei Monaten zum Ende der Laufzeit kündbar.",
                )
            ),
        )
        assertEquals(
            LocalDate.of(2031, 11, 26),
            reminder("Kaufdatum   03.12.2026\nGarantiezeit   fünf Jahre ab Kaufdatum"),
        )
        assertEquals(LocalDate.of(2026, 12, 23), reminder("Bitte antworten Sie uns bis zum 24.12.2026."))
        val notice =
            "Sie können innerhalb eines Monats nach Zugang dieses Schreibens kündigen, frühestens zum 1.3.2027."
        assertEquals(LocalDate.of(2027, 1, 3), letter("Datum 03.12.2026\n$notice").deadline?.last)
    }

    @ParameterizedTest
    @ValueSource(
        strings =
            [
                "Sie können den Vertrag jederzeit kündigen, die Frist beträgt einen Monat.",
                "Sie haben das Recht, binnen vierzehn Tagen ohne Angabe von Gründen diesen Vertrag zu widerrufen.",
                "Einwendungen gegen die Rechnung können Sie binnen acht Wochen erheben.",
                "Artikel können Sie innerhalb von 30 Tagen nach Erhalt zurückschicken.",
                "Änderungen gelten als genehmigt, wenn Sie nicht innerhalb von sechs Wochen widersprechen.",
                "Bitte überweisen Sie den Betrag bis zum 15. Januar 2027.",
                "Bitte antworten Sie uns bis zum 15. November 2026.",
                "Returns are accepted within 28 days in unused condition.",
                "Wir bestätigen die Kündigung Ihres Vertrags zum 31.01.2027.",
                "Eine Kündigung ist frühestens zum 31.01.2027 möglich.",
                "Der Vertrag ist erstmals zum 31.01.2027 kündbar.",
                "Sie können Ihren Vertrag nicht vor dem 31.01.2027 kündigen.",
                "Sie können mit einer Frist von einem Monat zum 31.01.2027 kündigen.",
                "Der Vertrag läuft bis zum 31.01.2027 und kann mit einer Frist von einem Monat gekündigt werden.",
                "Bitte beachten Sie, dass Ihr Vertrag nur noch bis zum 31.01.2027 läuft.",
                "Please cancel at least 3 months before January 31, 2027.",
                "Letzter Tag der Arbeitsunfähigkeit, arbeitsunfähig bis einschließlich   31.01.2027",
            ]
    )
    fun staysSilentAboutSmallPrint(line: String) {
        assertNull(letter("Datum 03.12.2026\n$line").deadline)
    }

    @ParameterizedTest
    @ValueSource(
        strings =
            [
                "Angebot 4711|Zahlbar innerhalb von 14 Tagen nach Abnahme   86,00 €",
                "Heil- und Kostenplan|Gesamtkosten   730,00 €|Zahlungsziel: 14 Tage",
                "Rechnung|Gesamtbetrag   86,00 €|Zahlungsart: PayPal|Verwendungszweck 4711",
                "Rechnung|Bezahlt|Zahlbetrag   86,00 €|Verwendungszweck 4711",
            ]
    )
    fun asksForNothingInOffersAndPaidBills(lines: String) {
        assertNull(
            letter(page("Datum 03.12.2026", lines.replace('|', '\n'), "IBAN DE89 3704 0044 0532 0130 00")).payment
        )
    }

    @Test
    fun asksForTheNextInstalment() {
        val plan = page("01.12.2026   80,00 €", "01.02.2027   86,00 €", "01.03.2027   87,00 €")
        val request = page("Datum 03.12.2026", "Bitte überweisen Sie folgende Abschläge:", plan)
        val payment = letter(page(request, "IBAN DE89 3704 0044 0532 0130 00")).payment
        assertEquals(Amount(8600) to LocalDate.of(2027, 2, 1), payment?.amount to payment?.due)
    }

    @Test
    fun countsPaymentTermsFromTheSentenceThatAsks() {
        fun due(line: String) =
            letter(page("Datum 03.12.2026", "Rechnung 4711", "Betrag 119,00 €", line, "IBAN $iban")).payment?.due
        assertEquals(sent.plusDays(14), due("Ich bitte um Überweisung innerhalb von zwei Wochen."))
        assertEquals(sent.plusDays(30), due("Zahlbar innerhalb von 8 Tagen mit 2 % Skonto oder 30 Tagen ohne Abzug."))
        assertEquals(
            LocalDate.of(2026, 12, 20),
            due("Für die Zeit vom 01.11.2026 bis 30.11.2026 bitte überweisen Sie bis zum 20.12.2026."),
        )
        assertNull(due("Bitte zahlen Sie. Einspruch ist innerhalb von zwei Wochen möglich."))
    }

    @Test
    fun findsTheIbanAfterAWordThatLooksLikeOne() {
        val payment = letter("Rechnung 1\nBitte zahlen Sie 5,00 €\nKarla Voss IBAN DE89 3704 0044 0532 0130 00").payment
        assertEquals("DE89370400440532013000", payment?.iban?.value)
    }

    @Test
    fun aReminderCountsToItsNewDate() {
        fun payment(vararg lines: String) =
            letter(page("Datum 03.12.2026", "Mahnung", *lines, "Betrag 119,00 €", "IBAN DE89 3704 0044 0532 0130 00"))
                .payment
        val reminder = payment("Fällig am 12.11.2026", "Bitte zahlen Sie bis 17.12.2026")
        assertEquals(Amount(11900) to LocalDate.of(2026, 12, 17), reminder?.amount to reminder?.due)
        val asked = payment("Fällig am 10.12.2026", "Bitte zahlen Sie bis 17.12.2026")
        assertEquals(LocalDate.of(2026, 12, 17), asked?.due)
        val unclear = payment("Bitte zahlen Sie bis 17.12.2026", "Bitte überweisen Sie bis 20.12.2026")
        assertEquals(Amount(11900) to null, unclear?.amount to unclear?.due)
    }

    @Test
    fun keepsWhatIsAlreadyKnown() {
        val code = Payment("Musterwerk", iban, amount = Amount(100), reference = "RG 1")
        val draft = Draft(listOf(0), title = "Mein Titel", created = today, payment = code)
        val text =
            page(
                "Datum 03.12.2026",
                "Rechnung",
                "Zahlbar bis 03.01.2027",
                "Betrag 119,00 €",
                "IBAN DE89 3704 0044 0532 0130 00",
            )
        val filled = Letter(text, today).fill(draft, emptyList())
        assertEquals("Mein Titel", filled.title)
        assertEquals(today, filled.created)
        assertEquals(code.copy(due = LocalDate.of(2027, 1, 3)), filled.payment)
    }

    @Test
    fun fillsTheGapsOfAPaymentCode() {
        val code = Payment("Musterwerk", iban, reference = "RG 1")
        val text =
            page(
                "Datum 03.12.2026",
                "Rechnung",
                "Zahlbar bis 03.01.2027",
                "Betrag 119,00 €",
                "IBAN DE89 3704 0044 0532 0130 00",
            )
        val filled = Letter(text, today).fill(Draft(listOf(0), payment = code), emptyList())
        assertEquals(code.copy(amount = Amount(11900), due = LocalDate.of(2027, 1, 3)), filled.payment)
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["", " ", "\n\n", "-", "€", "Betrag", "Datum", "DE", "31.02.2026", "99.99.9999", "bis", "·   ·"]
    )
    fun copesWithAlmostNothing(text: String) {
        val draft = fill(text, listOf(document(""), document("GmbH"), document("A", "2026")))
        assertNull(draft.created)
        assertNull(draft.payment)
        assertNull(draft.deadline)
    }

    private val iban = Iban.parse("DE89370400440532013000")

    private fun page(vararg lines: String): String = lines.joinToString("\n")

    private fun letter(text: String) = Letter(text, today)

    private fun fill(text: String, library: List<Document> = emptyList()): Draft =
        letter(text).fill(Draft(listOf(0)), library)

    private fun document(
        sender: String,
        title: String = "Brief",
        project: List<String> = listOf("Ordner"),
        type: String? = null,
        text: String? = null,
    ): Document =
        Document(title, "$title.pdf", project, Details(title, LocalDate.of(2025, 12, 5), sender, type, text = text))
}
