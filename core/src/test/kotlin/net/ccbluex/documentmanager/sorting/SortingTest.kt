package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.ccbluex.documentmanager.FakeServer
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.PaymentCode
import net.ccbluex.documentmanager.scan.Page
import okhttp3.OkHttpClient

/** @agent claude-opus-5-5 */
class SortingTest {
    private val client = OkHttpClient()
    private val telekom = listOf("Business", "Telekom")
    private val catalog =
        Catalog(
            projects = listOf(listOf("Business"), telekom, telekom + "Mobilfunk"),
            types = listOf("Rechnung", "Bescheid"),
            correspondents = listOf("Telekom", "Finanzamt"),
        )
    private val giroCode =
        listOf(
                "BCD",
                "002",
                "1",
                "SCT",
                "",
                "Telekom Deutschland GmbH",
                "DE89370400440532013000",
                "EUR54.95",
                "",
                "",
                "RG 9988",
            )
            .joinToString("\n")
    private val pages =
        listOf(
            Page("Telekom\nSumme 54,95 EUR\nSeite 2 von 2", PaymentCode.parse(giroCode)),
            Page("Telekom Deutschland GmbH\nRechnung Dezember 2026\nSeite 1 von 2"),
            Page("Finanzamt Bonn\nBescheid für 2025"),
        )

    /** @agent claude-opus-5-5 */
    private class FakeModel(private val answer: (String) -> String) : LanguageModel {
        override val service = "Fake"
        val inputs = mutableListOf<String>()

        override suspend fun complete(instructions: String, input: String, schema: JsonObject): JsonObject {
            inputs += input
            return Json.parseToJsonElement(answer(input)).jsonObject
        }
    }

    private val describing = FakeModel {
        """{"documents": [
            {"number": 1, "date": "2026-12-03", "sender": "Telekom Deutschland GmbH", "title": "Rechnung Dezember 2026",
             "payment": {"recipient": "Telekom", "iban": "DE00 0000", "bic": null, "amount": "54,95", "currency": "EUR",
                         "reference": null, "due": "2027-01-15"}},
            {"number": 2, "date": "2026-11-10", "sender": "Finanzamt Bonn", "title": "Bescheid 2025",
             "payment": null}]}"""
    }

    private fun FakeServer.decisions() =
        route("/v1beta/decisions") { request ->
            val body = Json.parseToJsonElement(request.text).jsonObject
            val input = (body["input"] as? JsonPrimitive)?.content ?: body["input"].toString()
            when {
                "page_3" in body["questions"]?.jsonObject.orEmpty() ->
                    """{"answers": {"page_3": {"type": "noul", "noul": 0.04}}}"""
                "Telekom" in input ->
                    """{"answers": {
                "project": {"type": "choice", "choice": "Business / Telekom",
                    "probabilities": {"Business / Telekom": 0.45, "Business / Telekom / Mobilfunk": 0.4,
                        "Business": 0.1}},
                "type": {"type": "choice", "choice": "Rechnung", "probabilities": {"Rechnung": 0.88}},
                "correspondent": {"type": "choice", "choice": "Telekom", "probabilities": {"Telekom": 0.97}}}}"""
                else ->
                    """{"answers": {
                "project": {"type": "choice", "choice": "Business / Telekom",
                    "probabilities": {"Business / Telekom": 0.31}},
                "type": {"type": "choice", "choice": "Bescheid", "probabilities": {"Bescheid": 0.9}},
                "correspondent": {"type": "choice", "choice": "None of these",
                    "probabilities": {"None of these": 0.7}}}}"""
            }
        }

    @Test
    fun `groups pages, puts them in printed order and fills in each document`() = runBlocking {
        FakeServer().use { server ->
            server.decisions()
            val sorting = Sorting(Decisions("gemini-key", client, server.url), describing)
            val proposal = sorting.sort(pages, catalog, LocalDate.of(2026, 12, 21))

            assertEquals(emptyList(), proposal.failures)
            val (bill, notice) = proposal.drafts
            assertEquals(listOf(1, 0), bill.pages)
            assertEquals(telekom, bill.project)
            assertEquals("Rechnung", bill.type)
            assertEquals("Telekom", bill.correspondent)
            assertEquals("Rechnung Dezember 2026", bill.title)
            assertEquals(LocalDate.of(2026, 12, 3), bill.created)
            assertEquals("DE89370400440532013000", bill.payment?.iban?.value)
            assertEquals(Amount(5495), bill.payment?.amount)
            assertEquals(LocalDate.of(2027, 1, 15), bill.payment?.due)

            assertEquals(listOf(2), notice.pages)
            assertNull(notice.project)
            assertEquals("Bescheid", notice.type)
            assertEquals("Finanzamt", notice.correspondent)
            assertNull(notice.payment)
            assertTrue(server.requests.all { it.headers["x-goog-api-key"] == "gemini-key" })
        }
    }

    @Test
    fun `leaves a document the model skipped empty`() = runBlocking {
        FakeServer().use { server ->
            server.decisions()
            val model = FakeModel {
                """{"documents": [{"number": 2, "date": null, "sender": "Finanzamt", "title": "Bescheid",
                    "payment": {"recipient": "Finanzamt", "iban": "DE89370400440532013000", "bic": null, "amount": "54.95",
                        "currency": "EUR", "reference": null, "due": null}}]}"""
            }
            val shared = listOf(pages[1], pages[2])
            val (bill, notice) =
                Sorting(Decisions("key", client, server.url), model)
                    .sort(shared.map { it.from(it.text, isWhole = true) }, catalog, LocalDate.of(2026, 12, 21))
                    .drafts
            assertEquals("", bill.title)
            assertNull(bill.payment)
            assertEquals("Bescheid", notice.title)
            assertEquals(Amount(5495), notice.payment?.amount)
        }
    }

    @Test
    fun `falls back to the language model when decisions fail`() = runBlocking {
        FakeServer().use { server ->
            server.route("/v1beta/decisions", status = 403) { """{"error": {"message": "API key not valid"}}""" }
            val model = FakeModel {
                """{"documents": [
                    {"pages": [2, 1], "project": "Business / Telekom", "type": "Rechnung", "date": null,
                     "sender": "Telekom", "title": "Rechnung", "payment": null},
                    {"pages": [3], "project": null, "type": null, "date": null, "sender": "Amt", "title": "Brief",
                     "payment": null}]}"""
            }
            val proposal =
                Sorting(Decisions("bad", client, server.url), model).sort(pages, catalog, LocalDate.of(2026, 12, 21))

            assertEquals(403, proposal.failures.single().status)
            assertEquals(listOf(listOf(1, 0), listOf(2)), proposal.drafts.map { it.pages })
            assertEquals(telekom, proposal.drafts[0].project)
            assertEquals("Amt", proposal.drafts[1].correspondent)
            assertTrue(
                "Projects: Business; Business / Telekom; Business / Telekom / Mobilfunk" in model.inputs.single()
            )
        }
    }

    @Test
    fun `keeps every page in one document when the model loses pages`() = runBlocking {
        val model = FakeModel {
            """{"documents": [{"pages": [1], "project": null, "type": null, "date": null, "sender": "Telekom",
                "title": "Rechnung", "payment": null}]}"""
        }
        val proposal = Sorting(null, model).sort(pages, catalog, LocalDate.of(2026, 12, 21))
        assertEquals(listOf(listOf(0, 1, 2)), proposal.drafts.map { it.pages })
        assertEquals("Rechnung", proposal.drafts.single().title)
    }

    @Test
    fun `takes the amount from the letter when the payment code has none`() = runBlocking {
        val model = FakeModel {
            """{"documents": [{"pages": [1], "project": null, "type": null, "date": null, "sender": "Telekom",
                "title": "Rechnung", "payment": {"recipient": "Telekom", "iban": "DE89370400440532013000", "bic": null,
                "amount": "54,95", "currency": "EUR", "reference": "Kunde 1", "due": "2027-01-15"}}]}"""
        }
        val letter = Page("Telekom\nSumme 54,95 EUR", PaymentCode.parse(giroCode.replace("EUR54.95", "")))
        val proposal = Sorting(null, model).sort(listOf(letter), catalog, LocalDate.of(2026, 12, 21))
        val payment = proposal.drafts.single().payment
        assertEquals(Amount(5495), payment?.amount)
        assertEquals("RG 9988", payment?.reference)
        assertEquals(LocalDate.of(2027, 1, 15), payment?.due)
    }

    @Test
    fun `returns one document when nothing is configured`() = runBlocking {
        val proposal = Sorting(null, null).sort(pages, catalog, LocalDate.of(2026, 12, 21))
        assertEquals(listOf(0, 1, 2), proposal.drafts.single().pages)
        assertEquals("DE89370400440532013000", proposal.drafts.single().payment?.iban?.value)
    }

    @Test
    fun `makes one document per file when nothing is configured`() = runBlocking {
        val files = listOf(Page("a", file = "1.pdf"), Page("b", file = "2.pdf"), Page("c", file = "2.pdf"))
        val photos = listOf(Page("d"), Page("e"))
        val proposal = Sorting(null, null).sort(files + photos, catalog, LocalDate.of(2026, 12, 21))
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4)), proposal.drafts.map { it.pages })
    }

    @Test
    fun `never asks where a shared pdf ends`() = runBlocking {
        FakeServer().use { server ->
            server.decisions()
            val shared =
                listOf(pages[2], pages[0], pages[1]).mapIndexed { index, page ->
                    page.from(file = if (index == 0) "notice.pdf" else "bill.pdf", isWhole = true)
                }
            val proposal =
                Sorting(Decisions("key", client, server.url), null).sort(shared, catalog, LocalDate.of(2026, 12, 21))
            assertEquals(listOf(listOf(0), listOf(1, 2)), proposal.drafts.map { it.pages })
            assertTrue(server.requests.none { "page_2" in it.text || "same_1_2" in it.text })
        }
    }

    @Test
    fun `takes shared pdfs apart when the model joins them`() = runBlocking {
        val model = FakeModel {
            """{"documents": [{"pages": [1, 3, 2], "project": null, "type": "Rechnung", "date": null,
                "sender": "Telekom", "title": "Rechnung", "payment": null}]}"""
        }
        val shared = listOf(pages[0], pages[1], pages[2])
        val files = listOf("bill.pdf", "bill.pdf", "notice.pdf")
        val whole = shared.zip(files) { page, file -> page.from(file, isWhole = true) }
        val proposal = Sorting(null, model).sort(whole, catalog, LocalDate.of(2026, 12, 21))
        assertEquals(listOf(listOf(0, 1), listOf(2)), proposal.drafts.map { it.pages })
        assertEquals(listOf("Rechnung", ""), proposal.drafts.map { it.title })
        assertTrue("Page 3 of file 2:" in model.inputs.single())
    }
}

/** @agent claude-opus-5-5 */
class RepeatsTest {
    private val invoice =
        """
        Beispiel Mobilfunk GmbH Rechnung Erfassungszeitraum vom 15.08.2026 bis 14.09.2026
        Rechnungs-Nummer 123456789012 Kunden-Nummer 400012345 Rahmenvertrag 100200 Datum 18.09.2026 Seite 1 von 2
        Basispreis Paketpreis monatlich Tarif Business L ohne Smartphone anteilig Tage Datenvolumen
        Zweitkarte Beispiel Mobilfunk WLAN-Telefonie Zu Ihren Gunsten Aktion Rabatt Nettorechnungsbetrag Summe
        """
            .trimIndent()

    @Test
    fun `keeps the clearest of several photos of the same page`() = runBlocking {
        val blurry = invoice.replace("Erfassungszeitraum", "Erfassungsze1traum").replace("Zweitkarte", "Zweitkarle")
        val cut = invoice.lines().take(3).joinToString("\n")
        val pages = listOf(Page(blurry), Page(invoice + "\nDatenverbindungen gerundet in KB 512.004.300"), Page(cut))
        val proposal = Sorting(null, null).sort(pages, Catalog(), LocalDate.of(2026, 12, 21))

        assertEquals(mapOf(0 to 1, 2 to 1), proposal.repeats)
        assertEquals(listOf(listOf(1)), proposal.drafts.map { it.pages })
    }

    @Test
    fun `keeps a page the user already reviewed over a sharper repeat`() = runBlocking {
        val pages = listOf(Page(invoice), Page(invoice + "\nDatenverbindungen gerundet in KB 512.004.300"))
        val proposal = Sorting(null, null).sort(pages, Catalog(), LocalDate.of(2026, 12, 21), reviewed = 1)

        assertEquals(mapOf(1 to 0), proposal.repeats)
        assertEquals(listOf(listOf(0)), proposal.drafts.map { it.pages })
    }

    @Test
    fun `asks gemini whether two noisy photos show the same page`() = runBlocking {
        FakeServer().use { server ->
            server.route("/v1beta/decisions") { request ->
                if ("same_1_2" in request.text) {
                    """{"answers": {"same_1_2": {"type": "noul", "noul": 0.93}}}"""
                } else {
                    """{"answers": {}}"""
                }
            }
            val noisy = invoice.replace("123456789012", "128956789012").replace("18.09.2026", "18.09.2036")
            val proposal =
                Sorting(Decisions("key", OkHttpClient(), server.url), null)
                    .sort(listOf(Page(invoice), Page(noisy)), Catalog(), LocalDate.of(2026, 12, 21))

            assertEquals(mapOf(1 to 0), proposal.repeats)
            assertTrue(server.requests.any { "same_1_2" in it.text })
        }
    }

    @Test
    fun `keeps every page of a shared pdf`() = runBlocking {
        val twice = List(2) { Page(invoice).from("contract.pdf", isWhole = true) }
        val proposal = Sorting(null, null).sort(twice, Catalog(), LocalDate.of(2026, 12, 21))
        assertEquals(emptyMap(), proposal.repeats)
        assertEquals(listOf(listOf(0, 1)), proposal.drafts.map { it.pages })
    }

    @Test
    fun `keeps two monthly bills from the same sender apart`() = runBlocking {
        val october =
            invoice
                .replace("123456789012", "123457781234")
                .replace("18.09.2026", "18.10.2026")
                .replace("15.08.2026", "15.09.2026")
                .replace("14.09.2026", "14.10.2026")
        val proposal =
            Sorting(null, null).sort(listOf(Page(invoice), Page(october)), Catalog(), LocalDate.of(2026, 12, 21))

        assertEquals(emptyMap(), proposal.repeats)
        assertEquals(listOf(listOf(0, 1)), proposal.drafts.map { it.pages })
    }
}
