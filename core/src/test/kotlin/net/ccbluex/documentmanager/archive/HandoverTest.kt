package net.ccbluex.documentmanager.archive

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.nio.file.Files as Paths
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Payment
import org.w3c.dom.Element

/** @agent claude-opus-5-6 */
class HandoverTest {
    private val folder = Paths.createTempDirectory("handover").toFile()
    private val zip = File(folder, "2026.zip")
    private val labels =
        Labels(
            overview = "Übersicht",
            documents = "Belege",
            date = "Datum",
            sender = "Von",
            title = "Titel",
            type = "Art",
            project = "Projekt",
            amount = "Betrag",
            currency = "Währung",
            paidOn = "Bezahlt am",
            file = "Datei",
            total = "Summe",
            paid = "Bezahlt",
            unpaid = "Offen",
        )

    private val tyres =
        Document(
            id = "tyres",
            name = "scan0001.pdf",
            project = listOf("Auto", "Werkstatt"),
            details =
                Details(
                    title = "Winterreifen & Ölwechsel",
                    created = LocalDate.of(2025, 12, 30),
                    correspondent = "Kfz-Meisterbetrieb Müller",
                    type = "Rechnung",
                    payment = Payment("Müller", null, amount = Amount(124010)),
                    isPaid = true,
                    paidOn = LocalDate.of(2026, 1, 5),
                ),
        )
    private val toll =
        bill("toll", "2026-02-01", "Vignette", Amount(4000, "CHF")).run { copy(details = details.copy(isPaid = true)) }
    private val brakes = bill("brakes", "2026-03-01", "Bremsen", Amount(5))
    private val letter = Document("letter", "Brief vom Amt.jpg", modified = 1_770_000_000_000)
    private val receipt =
        Document(
            "receipt",
            "bon.pdf",
            details = Details("Bon", LocalDate.of(2026, 4, 1), payment = Payment("", null, amount = Amount(1000))),
        )

    @AfterTest
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun bill(id: String, date: String, title: String, amount: Amount) =
        Document(
            id,
            "$id.pdf",
            details = Details(title, LocalDate.parse(date), payment = Payment("Werkstatt", null, amount = amount)),
        )

    private suspend fun pack(
        vararg documents: Document,
        onProgress: (Int) -> Unit = {},
        onMissing: suspend (List<Document>) -> Boolean = { false },
        fetch: suspend (Document) -> String = { it.id },
    ) =
        Handover(documents.toList(), labels)
            .write(
                to = zip,
                fetch = { document, file ->
                    file.writeText(fetch(document))
                    document.name.substringAfterLast('.')
                },
                onProgress = onProgress,
                onMissing = onMissing,
            )

    private fun entries(bytes: ByteArray = zip.readBytes()): Map<String, ByteArray> =
        ZipInputStream(ByteArrayInputStream(bytes)).use { input ->
            generateSequence { input.nextEntry }.associate { it.name to input.readBytes() }
        }

    private fun table(): List<Map<String, Element>> {
        val sheet = entries(entries().getValue("Übersicht.xlsx")).getValue("xl/worksheets/sheet1.xml")
        val parsed = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(sheet.inputStream())
        return parsed.documentElement.elements("row").map { row ->
            row.elements("c").associateBy { it.getAttribute("r").take(1) }
        }
    }

    private fun Element.elements(name: String): List<Element> =
        getElementsByTagName(name).let { found -> List(found.length) { found.item(it) as Element } }

    private fun Map<String, Element>.text(column: String): String? = get(column)?.textContent

    @Test
    fun `every row names a file in the zip`() = runTest {
        pack(brakes, tyres, letter, toll)
        val files = entries().keys.filter { it.startsWith("Belege/") }.map { it.removePrefix("Belege/") }
        assertEquals(
            setOf(
                "2025-12-30 Kfz-Meisterbetrieb Müller - Winterreifen & Ölwechsel.pdf",
                "2026-02-01 Vignette.pdf",
                "2026-03-01 Bremsen.pdf",
                "Brief vom Amt.jpg",
            ),
            files.toSet(),
        )
        assertEquals(files.sortedBy { it.lowercase() }, table().drop(1).mapNotNull { it.text("I") })
        assertEquals("tyres", entries().getValue("Belege/${files.first { "Müller" in it }}").decodeToString())
    }

    @Test
    fun `writes dates as dates and amounts as numbers`() = runTest {
        pack(tyres)
        val (heading, row) = table()
        assertEquals(
            listOf("Datum", "Von", "Titel", "Art", "Projekt", "Betrag", "Währung", "Bezahlt am", "Datei"),
            heading.values.map { it.textContent },
        )
        assertEquals("46021", row.text("A"))
        assertEquals("46027", row.text("H"))
        assertEquals("Kfz-Meisterbetrieb Müller", row.text("B"))
        assertEquals("Winterreifen & Ölwechsel", row.text("C"))
        assertEquals("Auto / Werkstatt", row.text("E"))
        assertEquals("1240.10", row.text("F"))
        assertEquals(listOf("1", "2", "1"), listOf("A", "F", "H").map { row.getValue(it).getAttribute("s") })
        assertTrue(listOf("A", "F", "H").none { row.getValue(it).hasAttribute("t") })
    }

    @Test
    fun `adds up each currency on its own`() = runTest {
        pack(tyres, toll, brakes, letter)
        val rows = table()
        assertTrue(rows[5].isEmpty())
        val (euros, francs) = rows.drop(6)
        assertEquals(listOf("Summe", "EUR"), listOf(euros.text("E"), euros.text("G")))
        assertEquals(
            listOf("SUMIF(G2:G5,G7,F2:F5)", "1240.15"),
            euros.getValue("F").run { listOf("f", "v").map { elements(it).single().textContent } },
        )
        assertEquals(BigDecimal("40.00"), francs.getValue("F").elements("v").single().textContent.toBigDecimal())
        assertEquals("CHF", francs.text("G"))
    }

    @Test
    fun `says what is paid and leaves the rest open`() = runTest {
        pack(tyres, toll, brakes, receipt, letter)
        val paid = table().drop(1).associate { it.text("C") to it["H"] }
        assertEquals("Bezahlt", paid["Vignette"]?.textContent)
        assertEquals("Offen", paid["Bremsen"]?.textContent)
        assertNull(paid["Bon"])
        assertNull(paid["Brief vom Amt"])
    }

    @Test
    fun `has no sum without an amount`() = runTest {
        pack(letter)
        assertEquals(2, table().size)
    }

    @Test
    fun `keeps equal names apart`() = runTest {
        pack(brakes, brakes.copy(id = "again"), brakes.copy(id = "once more"))
        assertEquals(
            listOf(
                "Belege/2026-03-01 Bremsen.pdf",
                "Belege/2026-03-01 Bremsen (2).pdf",
                "Belege/2026-03-01 Bremsen (3).pdf",
            ),
            entries().keys.filter { "Bremsen" in it },
        )
    }

    @Test
    fun `a file without an ending gets none`() = runTest {
        Handover(listOf(brakes), labels).write(zip, { _, file -> "".also { file.writeText("") } }, {}, { false })
        assertEquals("2026-03-01 Bremsen", table()[1].text("I"))
    }

    @Test
    fun `survives whatever a title holds`() = runTest {
        val title = "=1+1 <b> \"Ä\" \u0001 🧾 ]]>"
        pack(brakes.copy(details = brakes.details.copy(title = title, created = LocalDate.of(1896, 2, 29))))
        val row = table()[1]
        assertEquals("=1+1 <b> \"Ä\"   🧾 ]]>", row.text("C"))
        assertEquals("inlineStr", row.getValue("C").getAttribute("t"))
        assertEquals("1896-02-29", row.text("A"))
        assertEquals("1896-02-29 =1+1 b Ä 🧾 ]].pdf", row.text("I"))
    }

    @Test
    fun `leaves out what can't be fetched and says so`() = runTest {
        val asked = mutableListOf<List<String>>()
        val done = mutableListOf<Int>()
        val ask: suspend (List<Document>) -> Boolean = { missing ->
            asked += missing.map { it.id }
            asked.size < 2
        }
        pack(tyres, brakes, toll, onProgress = done::add, onMissing = ask) { document ->
            if (document == brakes) throw DocumentGoneException(document.name) else document.id
        }
        assertEquals(listOf(listOf("brakes"), listOf("brakes")), asked)
        assertEquals(listOf(1, 2), done)
        assertEquals(listOf("Winterreifen & Ölwechsel", "Vignette"), table().drop(1).mapNotNull { it.text("C") })
        assertEquals(listOf("2026.zip"), folder.list()?.toList())
    }

    @Test
    fun `doesn't wait for a silent server again and again`() = runTest {
        val documents = List(300) { bill("$it", "2026-01-01", "Beleg $it", Amount(100)) }
        val tried = mutableListOf<String>()
        val asked = mutableListOf<List<Document>>()
        Handover(documents, labels, patience = Duration.ZERO)
            .write(
                to = zip,
                fetch = { document, file ->
                    tried += document.id
                    if (document.id == "150" && asked.isEmpty()) throw IOException("Nobody answers")
                    file.writeText(document.id)
                    "pdf"
                },
                onProgress = {},
                onMissing = asked::add,
            )
        assertEquals(listOf((151..299) + 150), asked.map { missing -> missing.map { it.id.toInt() } })
        assertEquals(301, tried.size)
        assertEquals(300, entries().keys.count { it.startsWith("Belege/") })
        assertEquals("300.00", table().last().getValue("F").elements("v").single().textContent)
    }

    @Test
    fun `goes on after a quick refusal, some may be on the phone`() = runTest {
        val missing = mutableListOf<String>()
        val refused = setOf(brakes, letter)
        pack(
            brakes,
            toll,
            letter,
            tyres,
            onMissing = {
                missing += it.map { document -> document.id }
                false
            },
        ) {
            if (it in refused) throw ServiceException("WebDAV", null, "No network") else it.id
        }
        assertEquals(listOf("brakes", "letter"), missing)
        assertEquals(3, entries().size)
    }

    @Test
    fun `stopping leaves nothing half fetched behind`() = runTest {
        val started = CompletableDeferred<Unit>()
        val job = launch {
            pack(tyres, brakes) {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        started.await()
        job.cancelAndJoin()
        assertEquals(emptyList(), folder.list()?.filter { it.endsWith(".part") })
    }

    @Test
    fun `a file that can't be written is a failure, not a missing document`() = runTest {
        zip.mkdirs()
        assertFailsWith<IOException> { pack(tyres, onMissing = { error("Nothing is missing") }) }
    }
}
