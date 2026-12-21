package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
    fun `lists reminders`() {
        assertEquals(listOf("Vertrag"), contents.reminders.map { it.id })
    }

    @Test
    fun `finds documents by words, amounts and their text`() {
        assertEquals(listOf("Gas"), contents.search("42,10").map { it.id })
        assertEquals(listOf("Vertrag"), contents.search("kaution miet").map { it.id })
        assertEquals(4, contents.search("stadtwerke").size)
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
}
