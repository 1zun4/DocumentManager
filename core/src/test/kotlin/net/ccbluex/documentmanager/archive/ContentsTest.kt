package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.documentmanager.json
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-5 */
class ContentsTest {
    private fun bill(id: String, due: LocalDate?, paid: Boolean = false, amount: Long = 5495) =
        Document(
            id,
            "$id.pdf",
            listOf("Rechnungen"),
            Details(
                title = id,
                correspondent = "Stadtwerke",
                payment = Payment("Stadtwerke", null, amount = Amount(amount), due = due),
                isPaid = paid,
            ),
        )

    private val contents =
        Contents(
            listOf(
                bill("Strom", LocalDate.of(2027, 1, 15)),
                bill("Gas", LocalDate.of(2026, 12, 20), amount = 4210),
                bill("Wasser", null),
                bill("Alt", LocalDate.of(2026, 1, 1), paid = true),
                Document(
                    "Vertrag",
                    "Vertrag.pdf",
                    listOf("Wohnung"),
                    Details(
                        title = "Mietvertrag",
                        reminder = Reminder(LocalDate.of(2027, 3, 1), "Kündigen"),
                        text = "Kaution drei Monatsmieten",
                    ),
                ),
            ),
            folders = listOf(listOf("Leer")),
        )

    @Test
    fun `lists unpaid bills by due date`() {
        assertEquals(listOf("Gas", "Strom", "Wasser"), contents.unpaid.map { it.id })
    }

    @Test
    fun `keeps a bill with a due date until it is paid`() {
        val later = LocalDate.of(2029, 2, 28)
        assertEquals(listOf("Gas", "Strom"), contents.due(later).map { it.id })
        assertEquals(listOf("Gas", "Strom"), contents.longOverdue(later).map { it.id })
        assertEquals(listOf("Gas", "Strom", "Wasser"), contents.unpaid.map { it.id })
    }

    @Test
    fun `leaves out old invoices that never had a due date`() {
        val today = LocalDate.of(2026, 12, 22)
        val dated = { id: String, day: LocalDate -> bill(id, null).run { copy(details = details.copy(created = day)) } }
        val old = (1..300L).map { dated("Rechnung $it", LocalDate.of(2024, 1, 1).minusDays(it)) }
        val library = Contents(old + dated("Neu", LocalDate.of(2026, 12, 1)) + bill("Strom", LocalDate.of(2027, 1, 15)))
        assertEquals(listOf("Strom", "Neu"), library.due(today).map { it.id })
        assertEquals(302, library.unpaid.size)
    }

    @Test
    fun `shows eight bills with room for long overdue and current ones`() {
        val today = LocalDate.of(2026, 12, 22)
        val current = (1..9L).map { bill("In $it", today.plusDays(it)) }
        val old = (61..90L).map { bill("Vor $it", today.minusDays(it)) }
        val ids = { documents: List<Document> -> Contents(documents).urgent(today).map { it.id } }
        assertEquals(listOf("Vor 61", "In 1", "In 2", "In 3", "In 4", "In 5", "In 6", "In 7"), ids(current + old[0]))
        assertEquals(listOf("Vor 62", "Vor 61") + (1..6).map { "In $it" }, ids(current + old))
        assertEquals(8, ids(old).size)
        assertEquals(listOf("In 1", "In 2"), ids(current.take(2)))
    }

    @Test
    fun `names the currencies in use, the most common first`() {
        val foreign =
            bill("Post", null).run {
                copy(details = details.copy(payment = Payment("Post", null, amount = Amount(1200, "CHF"))))
            }
        assertEquals(listOf("EUR", "CHF"), Contents(listOf(foreign) + contents.documents).currencies)
    }

    @Test
    fun `remembers the day of a payment and reads older entries without one`() {
        val paid = Details(title = "Strom").paid(LocalDate.of(2028, 2, 29))
        val serializer = Details.serializer()
        assertEquals(paid, json.decodeFromString(serializer, json.encodeToString(serializer, paid)))
        val old = json.decodeFromString(serializer, """{"title": "Strom", "paid": true}""")
        assertEquals(Details(title = "Strom", isPaid = true), old)
        assertEquals(Details(title = "Strom"), paid.paid(null))
    }

    @Test
    fun `lists reminders`() {
        assertEquals(listOf("Vertrag"), contents.reminders.map { it.id })
    }

    @Test
    fun `finds documents by words, amounts and their text`() {
        assertEquals(listOf("Gas"), contents.search("42,10").documents.map { it.id })
        assertEquals(listOf("Vertrag"), contents.search("kaution miet").documents.map { it.id })
        assertEquals(4, contents.search("stadtwerke").documents.size)
    }

    @Test
    fun `a receipt with nothing but an amount is never to pay`() {
        val today = LocalDate.of(2026, 12, 22)
        val payments =
            mapOf(
                "Kassenbon" to Payment("", null, amount = Amount(3490)),
                "Mit Empfänger" to Payment("Baumarkt", null, amount = Amount(3490)),
                "Mit Zweck" to Payment("", null, amount = Amount(3490), reference = "RG 7"),
                "Mit Frist" to Payment("", null, amount = Amount(3490), due = today),
            )
        val documents = payments.map { (id, payment) ->
            Document(id, "$id.pdf", details = Details(id, today, payment = payment))
        }
        assertEquals(payments.keys - "Kassenbon", Contents(documents).unpaid.map { it.id }.toSet())
        assertEquals(3, Contents(documents).due(today).size)
        assertEquals(listOf(true, false, false, false), documents.map { it.isPaid })
        assertNull(Document("Brief", "Brief.pdf").isPaid)
    }

    @Test
    fun `finds a saved copy only when layout, words and figures match`() {
        val page = "Stadtwerke Beispiel Rechnung Dezember Abschlag Strom 01.12.2026 Betrag 54,95 fällig 15.12.2026"
        val saved =
            Contents(
                listOf(
                    Document("Dezember", "Dezember.pdf", details = Details(fingerprint = 0b1011, text = page)),
                    Document("Ohne", "Ohne.pdf", details = Details(text = page)),
                )
            )
        assertEquals("Dezember", saved.copyOf(0b1111, page)?.id)
        assertNull(saved.copyOf(0b1111.inv().toLong(), page))
        assertNull(saved.copyOf(0b1111, page.replace("54,95", "61,20").replace("12.2026", "01.2027")))
    }

    @Test
    fun `counts projects and keeps empty folders`() {
        assertEquals(
            listOf("Leer" to 0, "Rechnungen" to 4, "Wohnung" to 1),
            contents.projects.map { it.label to it.count },
        )
    }

    @Test
    fun `another place counts as the same library only with a document in common`() {
        fun place(vararg documents: Document) = Contents(documents.toList())
        fun paperless(id: String, added: Long) = Document(id, "scan.pdf", details = Details(added = added))
        val server = place(paperless("1", 1000), paperless("2", 2000))
        assertTrue(server.sharesDocuments(place(paperless("2", 2000), paperless("3", 3000))))
        assertFalse(server.sharesDocuments(place(paperless("1", 1001), paperless("2", 2001))))

        val filed = Document("a1", "Strom.pdf", listOf("Wohnung"), Details(title = "Strom", added = 1000), size = 7)
        assertTrue(place(filed).sharesDocuments(place(filed.copy(project = emptyList(), size = 9))))
        assertTrue(place(filed).sharesDocuments(place(filed.copy(id = "b2", details = Details()))))
        assertFalse(place(filed).sharesDocuments(place(filed.copy(id = "b2", size = 8))))
        assertFalse(place(filed).sharesDocuments(place()))
    }
}
