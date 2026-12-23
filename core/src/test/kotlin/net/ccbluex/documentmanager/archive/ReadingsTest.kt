package net.ccbluex.documentmanager.archive

import java.io.File
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Invoice
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.sorting.Transcript
import org.junit.jupiter.api.io.TempDir

/** @agent claude-opus-5-6 */
class ReadingsTest {
    @TempDir lateinit var folder: Path

    private val today = LocalDate.of(2026, 12, 23)
    private val file: File
        get() = folder.resolve("library.readings.json").toFile()

    private val texts by lazy { Texts(folder.resolve("library.texts").toFile()) }

    private fun readings(version: Long = 1) = Readings(file, texts, version)

    private fun bill(
        due: String,
        sender: String = "Wiesengas",
        number: String = "26-0815",
        sent: String = "10.12.2026",
    ) =
        """
        $sender GmbH · Am Deich 4 · 43711 Wiesenbrück
        Frau
        Erika Muster
        Teichstraße 2
        43712 Wiesenbrück
        Datum   $sent
        Rechnung $number
        Sehr geehrte Frau Muster,
        Rechnungsbetrag   119,00 €
        Bitte überweisen Sie den Betrag bis zum $due.
        IBAN   DE89 3704 0044 0532 0130 00
        $sender GmbH
        """
            .trimIndent()

    private suspend fun paper(
        path: String,
        text: String,
        details: Details = Details(),
        size: Long = 10,
        invoice: Invoice? = null,
        code: Payment? = null,
    ): Document {
        val names = path.split('/')
        val modified = today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val document = Document(path, names.last(), names.dropLast(1), details, size, modified)
        texts.keep(document, text, letter = Transcript(text, code, invoice))
        return document
    }

    private suspend fun invoice(
        path: String,
        due: LocalDate,
        number: String = "26-0815",
        details: Details = Details(),
        size: Long = 10,
    ): Document {
        val iban = Iban.parse("DE89370400440532013000")
        val payment = Payment("Wiesengas GmbH", iban, amount = Amount(11900), reference = number, due = due)
        val invoice = Invoice("Wiesengas GmbH", number, due.minusDays(18), "Rechnung $number", payment)
        return paper(path, "Wiesengas GmbH\nRechnung $number", details, size, invoice)
    }

    private fun day(month: Int, day: Int, year: Int = 2026): LocalDate = LocalDate.of(year, month, day)

    private suspend fun Readings.read(vararg documents: Document, isComplete: Boolean = true): Contents {
        val contents = Contents(documents.toList())
        assertTrue(look(contents, today, isComplete))
        return notes.value.over(contents, today)
    }

    private fun Contents.only(): Document = documents.single()

    @Test
    fun `a paper nobody described tells what is in it`() = runBlocking {
        val readings = readings()
        val scan = readings.read(paper("Haus/Scan_0070.pdf", bill("28.12.2026"))).only()
        assertEquals("Rechnung Dezember 2026", scan.title)
        assertEquals("Wiesengas", scan.details.correspondent)
        assertEquals("Rechnung", scan.details.type)
        assertEquals(day(12, 10), scan.date)
        assertTrue(scan.isRead)

        val named = readings.read(paper("Haus/Gas für die Werkstatt.pdf", bill("28.12.2026"))).only()
        assertEquals("Gas für die Werkstatt", named.title)
        assertEquals("Wiesengas", named.details.correspondent)
    }

    @Test
    fun `an amount in the text only fills the form`() = runBlocking {
        val open = readings().read(paper("Scan_0070.pdf", bill("28.12.2026"))).only()
        assertNull(open.details.payment)
        assertNull(open.isPaid)
        assertEquals(Amount(11900) to day(12, 28), open.proposed?.run { amount to due })
        val saved = open.edited(Details(), today) { it.copy(payment = open.proposed) }
        assertFalse(saved.isPaid)
        assertEquals(null, open.edited(Details(), today) { it.copy(type = "Gas") }.payment)
        assertNull(open.plain().copy(details = saved).proposed)

        val old = readings().read(paper("Scan_0071.pdf", bill("01.02.2024", sent = "10.01.2024"))).only()
        val kept = old.edited(Details(), today) { it.copy(payment = old.proposed) }
        assertNull(old.plain().copy(details = kept).isPaid)
    }

    @Test
    fun `a payment code counts like an invoice when it names an amount`() = runBlocking {
        val code = Payment("Wiesengas", Iban.parse("DE89370400440532013000"), amount = Amount(11900), reference = "1")
        fun letter(line: String) = bill("28.12.2026").replace(Regex("Bitte .*"), line)
        suspend fun read(text: String, code: Payment) =
            readings().read(paper("Scan_${text.hashCode()}.pdf", text, code = code)).only()

        val printed = read(bill("28.12.2026"), code)
        assertEquals(code.copy(due = day(12, 28)), printed.details.payment)
        assertTrue(printed.isDoubtful)
        val counted = read(letter("Bitte überweisen Sie den Betrag innerhalb von 14 Tagen."), code)
        assertEquals(code, counted.details.payment)
        assertEquals(day(12, 24), counted.proposed?.due)
        assertNull(read(letter("Den Betrag buchen wir von Ihrem Konto ab."), code).details.payment)
        assertNull(read(bill("28.12.2026"), code.copy(amount = null)).details.payment)
    }

    @Test
    fun `names come from return addresses and receipts, not from headings`() = runBlocking {
        val letter = bill("28.12.2026").replace(Regex("^.*"), "Wiesengas GmbH").replace(Regex("Wiesengas GmbH$"), "")
        val receipt =
            """
            Marktweg
            Hafenkante 5
            43711 Wiesenbrück
            SUMME EUR   12,99
            MwSt 19 %   2,07
            Kasse 3
            """
                .trimIndent()
        val papers = arrayOf(paper("a.pdf", letter), paper("b.pdf", receipt, size = 11))
        assertEquals(listOf(null, "Marktweg"), readings().read(*papers).documents.map { it.details.correspondent })
    }

    @Test
    fun `an invoice that is collected is not to pay`() = runBlocking {
        val readings = readings()
        val collected = Invoice("Wiesengas GmbH", "1", day(12, 10), "Rechnung 1", payment = null)
        val paper = readings.read(paper("a.pdf", bill("28.12.2026"), invoice = collected)).only()
        assertNull(paper.details.payment)
        assertNull(paper.proposed)
        assertTrue(readings.notes.value.isAsked)
    }

    @Test
    fun `what a person wrote wins, also where a field is empty`() = runBlocking {
        val details = Details("Gas", correspondent = null, text = "Gas")
        val written = readings().read(paper("Scan_0070.pdf", bill("28.12.2026"), details)).only()
        assertEquals(details, written.details)
        assertFalse(written.isRead)

        val contact = Details(contact = Contact("Gaswerk", "040 123"), reminder = Reminder(today))
        val linked = readings().read(paper("Scan_0071.pdf", bill("28.12.2026"), contact)).only()
        assertEquals("Wiesengas", linked.details.correspondent)
        assertEquals(contact.contact to contact.reminder, linked.details.run { this.contact to reminder })
    }

    @Test
    fun `asks once which bills are paid and takes later ones as open`() = runBlocking {
        val readings = readings()
        val papers =
            arrayOf(
                invoice("a.pdf", day(12, 28), "26-1001"),
                invoice("b.pdf", day(11, 1), "26-1002"),
                invoice("c.pdf", day(9, 1), "26-1003"),
            )
        val first = readings.read(*papers)
        assertEquals(listOf("b.pdf", "a.pdf"), first.doubtful.map { it.id })
        assertEquals(emptyList(), first.unpaid)
        assertEquals(listOf(null, null, null), first.documents.map { it.isPaid })
        assertFalse(readings.notes.value.isAsked)

        readings.asked()
        val new = invoice("d.pdf", day(12, 9), "26-1004")
        val later = readings().read(*papers, new)
        assertEquals(emptyList(), later.doubtful)
        assertEquals(listOf("d.pdf", "a.pdf"), later.unpaid.map { it.id })
        assertEquals(listOf(null, null), later.documents.filter { it.id in setOf("b.pdf", "c.pdf") }.map { it.isPaid })
        val tomorrow = readings().notes.value.over(Contents(papers.toList() + new), today.plusDays(1))
        assertEquals(listOf("a.pdf"), tomorrow.unpaid.map { it.id })
    }

    @Test
    fun `has nothing to ask when no bill can be open`() = runBlocking {
        val readings = readings()
        readings.read(invoice("c.pdf", day(9, 1)), isComplete = false)
        assertFalse(readings.notes.value.isAsked)
        readings.read(invoice("c.pdf", day(9, 1)))
        assertTrue(readings.notes.value.isAsked)
    }

    @Test
    fun `counts a bill once, however often it lies there`() = runBlocking {
        val readings = readings()
        readings.asked()
        val twice = readings.read(invoice("a.pdf", day(12, 28)), invoice("b/a.pdf", day(12, 28), size = 11))
        assertEquals(1, twice.unpaid.size)

        val payment = assertNotNull(twice.unpaid.single().details.payment)
        val scanned = Details("Gas", payment = payment, text = "Gas").paid(today)
        val paid = readings.read(paper("c.pdf", bill("28.12.2026"), scanned), invoice("a.pdf", day(12, 28)))
        assertEquals(emptyList(), paid.unpaid)
    }

    @Test
    fun `storing a change keeps everything that was shown`() = runBlocking {
        val readings = readings()
        val open = readings.read(invoice("Scan_0070.pdf", day(12, 28))).only()
        val linked = open.edited(Details(), today) { it.copy(contact = Contact("Gaswerk", null)) }
        assertEquals(open.title to "Wiesengas", linked.title to linked.correspondent)
        assertEquals(open.details.payment, linked.payment)
        assertFalse(linked.isPaid || linked.isAssumed)

        val old = readings.read(invoice("Scan_0071.pdf", day(2, 1, year = 2024))).only()
        val edited = old.edited(Details(), today) { it.copy(correspondent = null, title = "") }
        assertEquals("Scan_0071", edited.title)
        assertNull(edited.correspondent)
        assertTrue(edited.isAssumed)
        val stored = old.plain().copy(details = edited)
        assertNull(stored.isPaid)
        assertEquals(emptyList(), Contents(listOf(stored)).due(today))
        assertNull(readings.notes.value.over(Contents(listOf(stored)), today).only().details.correspondent)

        val noBill = open.edited(Details(), today) { it.copy(payment = null) }
        assertNull(
            readings.notes.value.over(Contents(listOf(open.plain().copy(details = noBill))), today).only().isPaid
        )
        assertTrue(open.edited(noBill, today, Details::bare).isBare)
    }

    @Test
    fun `a second look knows the senders of the first`() = runBlocking {
        val bare =
            """
            Wiesengas
            Frau
            Erika Muster
            Teichstraße 2
            43712 Wiesenbrück
            Datum   02.12.2026
            Neue Preise
            Sehr geehrte Frau Muster,
            Gas wird billiger.
            """
                .trimIndent()
        val others = listOf("26-1", "26-2").map { paper("$it.pdf", bill("28.12.2026", number = it)) }
        val papers = arrayOf(paper("1.pdf", bare), *others.toTypedArray())
        val readings = readings()
        val first = readings.read(*papers, isComplete = false)
        assertEquals(listOf(null, "Wiesengas", "Wiesengas"), first.documents.map { it.details.correspondent })
        val second = readings.read(*papers)
        assertEquals(List(3) { "Wiesengas" }, second.documents.map { it.details.correspondent })
    }

    @Test
    fun `carries on after a stop and looks again after an update`() = runBlocking {
        val papers = List(5) { paper("$it.pdf", bill("28.12.2026", number = "26-100$it")) }
        val contents = Contents(papers)
        val past = TimeSource.Monotonic.markNow()
        assertFalse(readings().look(contents, today, isComplete = true, until = past))
        assertTrue(readings().isDue(contents))
        assertTrue(readings().look(contents, today, isComplete = true))
        assertFalse(readings().isDue(contents))
        assertTrue(readings(version = 2).isDue(contents))

        file.writeText("{\"papers\":")
        assertEquals(contents, readings().notes.value.over(contents, today))
        assertTrue(readings().isDue(contents))
    }

    @Test
    fun `follows a file that was moved and forgets one that changed`() = runBlocking {
        val readings = readings()
        val old = paper("Scan.pdf", bill("28.12.2026"))
        readings.read(old)
        val moved = old.copy(id = "Gas/Scan.pdf", project = listOf("Gas"))
        texts.follow(Contents(listOf(moved)))
        assertEquals("Wiesengas", readings.read(moved, isComplete = false).only().details.correspondent)

        val signed = moved.copy(size = 12)
        assertNull(readings.notes.value.over(Contents(listOf(signed)), today).only().details.correspondent)
        readings.follow(moved, signed)
        assertEquals(
            "Wiesengas",
            readings.notes.value.over(Contents(listOf(signed)), today).only().details.correspondent,
        )
    }

    @Test
    fun `points to letters that name a day soon`() = runBlocking {
        fun letter(day: String) = "Datum 01.12.2026\nBitte geben Sie den Abschnitt bis zum $day zurück."
        val readings = readings()
        val contents =
            readings.read(paper("a.pdf", letter("29.12.2026")), paper("b.pdf", letter("20.01.2027"), size = 11))
        assertEquals(listOf("a.pdf"), contents.deadlines(today).map { it.id })
        assertEquals(LocalDate.of(2026, 12, 24), contents.documents[0].deadline(today)?.reminder(today))
        assertEquals(emptyList(), contents.deadlines(LocalDate.of(2026, 12, 30)))
        val finished = contents.documents[0].run { edited(Details(), today) { it.copy(reminder = noReminder) } }
        val stored = contents.documents[0].plain().copy(details = finished)
        assertEquals(emptyList(), readings.notes.value.over(Contents(listOf(stored)), today).deadlines(today))
        assertNull(Document("c", "c.pdf").noReminder)
    }

    @Test
    fun `an old bill shows its amount and no day`() = runBlocking {
        val old = readings().read(invoice("a.pdf", day(2, 1, year = 2024))).only()
        assertNull(old.stated(today)?.due)
        assertEquals(Amount(11900), old.stated(today)?.amount)
        val listed = Contents(listOf(old)).search("", Filter(year = 2024))
        assertEquals(listOf(Amount(11900)), listed.sums)
        assertEquals(emptyList(), listed.paid)
    }
}
