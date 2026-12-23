package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import java.time.Month
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.sorting.Example

/** @agent claude-opus-5-6 */
class FilterTest {
    private val household =
        Contents(
            assertNotNull(javaClass.getResourceAsStream("/household/library.jsonl")).bufferedReader().readLines().map {
                Example(Json.parseToJsonElement(it).jsonObject).document
            }
        )

    private fun bill(
        id: String,
        date: String,
        amount: Amount? = null,
        paidOn: String? = null,
        isPaid: Boolean = false,
    ) =
        Document(
            id = id,
            name = "$id.pdf",
            details =
                Details(
                    title = id,
                    created = LocalDate.parse(date),
                    correspondent = "Werkstatt",
                    payment = Payment("Werkstatt", null, amount = amount),
                    isPaid = isPaid || paidOn != null,
                    paidOn = paidOn?.let(LocalDate::parse),
                ),
        )

    private fun Results.ids() = documents.map { it.id }

    private fun <T> List<Choice<T>>.pairs() = map { it.value to it.count }

    @Test
    fun `counts and adds up what a year holds`() {
        val year = household.search("", Filter(year = 2026))
        assertEquals(32, year.documents.size)
        assertEquals(11, year.priced)
        assertEquals(listOf(Amount(214464)), year.sums)

        val bills = household.search("", Filter(year = 2026, type = "Rechnung"))
        assertEquals(Triple(14, 8, listOf(Amount(189163))), Triple(bills.documents.size, bills.priced, bills.sums))
    }

    @Test
    fun `keeps what names a year but counts in another one apart`() {
        val year = household.search("", Filter(year = 2025))
        assertEquals(18, year.documents.size)
        assertEquals(
            listOf(
                "Stromrechnung 2025-2026",
                "Einkommensteuerbescheid 2025",
                "Betriebskosten 2025",
                "Wassergebühren 2025",
                "Gasabrechnung 2025-2026",
                "Lohnsteuerbescheinigung 2025",
                "Kfz-Versicherung Beitrag 2025",
            ),
            year.named.map { it.title },
        )
        val decisions = household.search("", Filter(year = 2025, type = "Bescheid"))
        assertEquals(listOf("Einkommensteuerbescheid 2025", "Wassergebühren 2025"), decisions.named.map { it.title })
        assertEquals(emptyList(), household.search("lohnsteuer").named)

        val contents = Contents(listOf(bill("Vertrag 120251", "2026-01-02"), bill("Strom 2024/2025", "2026-01-03")))
        assertEquals(listOf("Strom 2024/2025"), contents.search("", Filter(year = 2025)).named.map { it.id })
    }

    @Test
    fun `finds everything from one sender, newest first`() {
        val garage = household.search("", Filter(sender = "Kfz-Meisterbetrieb Dombrowe"))
        assertEquals(
            listOf("Winterreifen und Ölwechsel", "Bremsen vorn erneuert", "Inspektion"),
            garage.documents.map { it.title },
        )
        assertEquals(listOf(Amount(152665)), garage.sums)
        assertNull(garage.months)
    }

    @Test
    fun `combines typed words with filters`() {
        assertEquals(3, household.search("dombrowe").documents.size)
        assertEquals(listOf(40371L), household.search("dombrowe", Filter(year = 2025)).sums.map { it.cents })
        assertEquals(1, household.search("403,71").documents.size)
        assertTrue(household.search("dombrowe", Filter(type = "Bescheid")).documents.isEmpty())
    }

    @Test
    fun `knows whether anything was asked`() {
        assertFalse(household.search(" ").isNarrowed)
        assertTrue(household.search("strom").isNarrowed)
        assertTrue(household.search("", Filter(isPaid = false)).isNarrowed)
    }

    @Test
    fun `a bill counts in the year it was paid`() {
        val late = bill("Hausrat", "2025-12-16", paidOn = "2026-01-05")
        val undated = bill("Strom", "2025-12-12", isPaid = true)
        val open = bill("Gas", "2025-12-30")
        val contents = Contents(listOf(late, undated, open))
        assertEquals(listOf("Hausrat"), contents.search("", Filter(year = 2026)).ids())
        assertEquals(listOf("Gas", "Strom"), contents.search("", Filter(year = 2025)).ids())
        assertEquals(listOf(2026 to 1, 2025 to 2), contents.search("").years.pairs())
        assertEquals(listOf("Gas", "Hausrat", "Strom"), contents.search("").ids())
    }

    @Test
    fun `groups a year by month, the latest first`() {
        val contents =
            Contents(
                listOf(
                    bill("Reifen", "2026-03-02"),
                    bill("Hausrat", "2025-12-16", paidOn = "2026-01-05"),
                    bill("Öl", "2026-03-28"),
                )
            )
        val months = assertNotNull(contents.search("", Filter(year = 2026)).months)
        assertEquals(
            listOf(Month.MARCH to listOf("Öl", "Reifen"), Month.JANUARY to listOf("Hausrat")),
            months.map { (month, documents) -> month to documents.map { it.id } },
        )
    }

    @Test
    fun `offers what occurs, the most frequent first`() {
        val all = household.search("")
        assertEquals(listOf(2026 to 32, 2025 to 18, 2024 to 11, 2023 to 8, 2022 to 5), all.years.pairs())
        assertEquals(listOf("Flinknetz" to 7, "Hausverwaltung Petersmann" to 6), all.senders.pairs().take(2))
        assertEquals(listOf("Rechnung" to 32, "Bescheid" to 11, "Brief" to 7), all.types.pairs().take(3))
        assertEquals(household.documents.size, all.types.sumOf { it.count })
    }

    @Test
    fun `keeps the other values of a filter in reach`() {
        val garage = household.search("", Filter(year = 2025, sender = "Kfz-Meisterbetrieb Dombrowe"))
        assertEquals(1, garage.documents.size)
        assertEquals(listOf(2026 to 1, 2025 to 1, 2024 to 1), garage.years.pairs())
        assertEquals(18, garage.senders.sumOf { it.count })
        assertEquals(listOf("Rechnung" to 1), garage.types.pairs())
    }

    @Test
    fun `a project holds what its subprojects hold`() {
        val projects = household.search("").projects.pairs().toMap()
        assertEquals(11, projects[listOf("Auto")])
        assertEquals(3, projects[listOf("Auto", "Werkstatt")])
        assertEquals(11, household.search("", Filter(project = listOf("Auto"))).documents.size)
        assertEquals(3, household.search("", Filter(project = listOf("Auto", "Werkstatt"))).documents.size)
    }

    @Test
    fun `keeps currencies apart`() {
        val contents =
            Contents(
                listOf(
                    bill("Post", "2026-01-02", Amount(1200, "CHF")),
                    bill("Reifen", "2026-03-02", Amount(10010)),
                    bill("Öl", "2026-03-28", Amount(5005)),
                    bill("Gutschrift", "2026-04-01", Amount(-1000)),
                    bill("Brief", "2026-04-02"),
                )
            )
        val results = contents.search("", Filter(year = 2026))
        assertEquals(listOf(Amount(14015), Amount(1200, "CHF")), results.sums)
        assertEquals(4, results.priced)
    }

    @Test
    fun `tells paid from unpaid and leaves out what costs nothing`() {
        val letter = Document("Brief", "Brief.pdf", details = Details("Brief"))
        val contents =
            Contents(listOf(bill("Öl", "2026-03-28", paidOn = "2026-04-01"), bill("Gas", "2026-04-02"), letter))
        assertEquals(listOf("Öl"), contents.search("", Filter(isPaid = true)).ids())
        assertEquals(listOf("Gas"), contents.search("", Filter(isPaid = false)).ids())
        assertEquals(setOf(true to 1, false to 1), contents.search("").paid.pairs().toSet())
    }

    @Test
    fun `adds what the server found and filters it too`() {
        val contents =
            Contents(listOf(bill("Öl", "2026-03-28"), bill("Gas", "2025-04-02"), bill("Strom", "2026-01-02")))
        assertEquals(listOf("Öl"), contents.search("öl").ids())
        assertEquals(listOf("Öl", "Strom"), contents.search("öl", found = setOf("Strom", "gone")).ids())
        assertEquals(listOf("Öl"), contents.search("öl", Filter(year = 2026), found = setOf("Gas")).ids())
    }
}
