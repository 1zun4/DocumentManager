package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.scan.Page
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assumptions.assumeTrue

/** @agent claude-opus-5-5 */
class SortingLiveTest {
    private val key = System.getenv("GEMINI_TEST_KEY")
    private val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    private val catalog =
        Catalog(
            projects =
                listOf(
                    listOf("Business"),
                    listOf("Personal"),
                    listOf("Business", "Telekom"),
                    listOf("Business", "Steuer 2026"),
                    listOf("Personal", "Versicherung"),
                    listOf("Personal", "Wohnung"),
                ),
            types = listOf("Rechnung", "Bescheid", "Vertrag"),
            correspondents = listOf("Telekom", "Finanzamt", "Allianz"),
        )
    private val pages =
        listOf(
            Page(
                """
                Telekom Deutschland GmbH
                Rechnung Dezember 2026 - Einzelverbindungen
                Kundennummer 4711 0815
                MagentaMobil M 39,95 EUR
                Gesamtbetrag 54,95 EUR
                Seite 2 von 2
                """
                    .trimIndent()
            ),
            Page(
                """
                Telekom Deutschland GmbH
                Ihre Rechnung für Dezember 2026
                Rechnungsdatum: 03.12.2026
                Bitte überweisen Sie den Betrag von 54,95 EUR bis zum 15.01.2027 auf das Konto
                IBAN DE89 3704 0044 0532 0130 00, BIC COBADEFFXXX.
                Verwendungszweck: Kd-Nr 4711 0815 RG 2026120399
                """
                    .trimIndent()
            ),
            Page(
                """
                Finanzamt Berlin Mitte
                Bescheid für 2025 über Einkommensteuer
                Datum: 10.11.2026
                Der Überschuss von 260,00 EUR wird Ihnen erstattet.
                """
                    .trimIndent()
            ),
        )

    @Test
    fun `sorts real pages with gemini decision and flash lite`() =
        runBlocking<Unit> {
            assumeTrue(key != null, "GEMINI_TEST_KEY is not set")
            val sorting = Sorting(Decisions(checkNotNull(key), client), OpenAiCompatible.gemini(key, client))
            val proposal = sorting.sort(pages, catalog, LocalDate.of(2026, 12, 21))

            assertEquals(emptyList(), proposal.failures)
            assertEquals(listOf(listOf(1, 0), listOf(2)), proposal.drafts.map { it.pages })
            val (bill, notice) = proposal.drafts
            assertEquals(listOf("Business", "Telekom"), bill.project)
            assertEquals("Rechnung", bill.type)
            assertEquals("Telekom", bill.correspondent)
            assertEquals(LocalDate.of(2026, 12, 3), bill.created)
            assertEquals("DE89370400440532013000", bill.payment?.iban?.value)
            assertEquals(5495L, bill.payment?.amount?.cents)
            assertEquals(LocalDate.of(2027, 1, 15), bill.payment?.due)
            assertTrue(bill.title.contains("Rechnung"), bill.title)
            assertEquals(listOf("Business", "Steuer 2026"), notice.project)
            assertEquals("Bescheid", notice.type)
            assertEquals("Finanzamt", notice.correspondent)
            assertEquals(null, notice.payment)
        }
}
