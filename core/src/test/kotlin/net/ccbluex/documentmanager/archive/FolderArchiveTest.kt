package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-5 */
class FolderArchiveTest {
    private val bill =
        Details(
            title = "Rechnung Dezember 2026",
            created = LocalDate.of(2026, 12, 3),
            correspondent = "Telekom",
            type = "Rechnung",
            payment = Payment("Telekom Deutschland GmbH", Iban.parse("DE89370400440532013000"), amount = Amount(5495)),
        )
    private val files = MemoryFiles()
    private val archive = FolderArchive(files) { 1_797_800_000_000 }

    @Test
    fun `files a document under its date, sender and title`() = runBlocking {
        val saved = archive.save(listOf("Business", "Telekom"), bill, byteArrayOf(1, 2, 3))
        assertEquals("Business/Telekom/2026-12-03 Telekom - Rechnung Dezember 2026.pdf", saved.id)
        val again = archive.save(listOf("Business", "Telekom"), bill, byteArrayOf(4))
        assertEquals("2026-12-03 Telekom - Rechnung Dezember 2026 (2).pdf", again.name)

        val contents = archive.load()
        assertEquals(2, contents.documents.size)
        assertEquals(bill.copy(added = 1_797_800_000_000), contents.document(saved.id)?.details)
        assertEquals(listOf("Business" to 2, "Business / Telekom" to 2), contents.projects.map { it.label to it.count })
        assertContentEquals(byteArrayOf(1, 2, 3), archive.read(saved))
    }

    @Test
    fun `renames its own files when details change and leaves other names alone`() = runBlocking {
        val saved = archive.save(listOf("Telekom"), bill, byteArrayOf(1))
        val renamed = archive.update(saved, byteArrayOf(9)) { it.copy(title = "Mahnung") }
        assertEquals("Telekom/2026-12-03 Telekom - Mahnung.pdf", renamed.id)
        assertContentEquals(byteArrayOf(9), files.files[renamed.id])
        assertEquals("Mahnung", archive.load().document(renamed.id)?.details?.title)

        files.createFolder("Wohnung")
        files.write("Wohnung/Mietvertrag.pdf", byteArrayOf(1))
        val own = archive.load().document("Wohnung/Mietvertrag.pdf") ?: error("missing")
        val kept = archive.update(own) { it.copy(title = "Mietvertrag 2026", correspondent = "Vermieter") }
        assertEquals("Wohnung/Mietvertrag.pdf", kept.id)
        assertEquals("Mietvertrag 2026", archive.load().document(kept.id)?.title)
    }

    @Test
    fun `moves a document with its details`() = runBlocking {
        val saved = archive.save(emptyList(), bill, byteArrayOf(1))
        val moved = archive.move(saved, listOf("Telekom", "2026"))
        assertEquals("Telekom/2026/${saved.name}", moved.id)
        val contents = archive.load()
        assertNull(contents.document(saved.id))
        assertEquals("Telekom", contents.document(moved.id)?.details?.correspondent)
    }

    @Test
    fun `deleted documents can be restored`() = runBlocking {
        val saved = archive.save(listOf("Telekom"), bill, byteArrayOf(1))
        val trashed = archive.delete(saved)
        assertTrue(trashed.id.startsWith(".trash/"))
        assertTrue(archive.load().documents.isEmpty())

        assertEquals(listOf(trashed.id to trashed.deleted), archive.trash().map { it.id to it.deleted })

        val restored = archive.restore(trashed)
        assertEquals(saved.id, restored.id)
        assertEquals(bill.title, archive.load().document(saved.id)?.details?.title)
    }

    @Test
    fun `keeps headings per project`() = runBlocking {
        archive.save(listOf("Wohnung"), Details("Mietvertrag"), byteArrayOf(1))
        archive.group(listOf("Wohnung"), "Personal")
        assertEquals("Personal", archive.load().project(listOf("Wohnung"))?.heading)
        archive.group(listOf("Wohnung"), null)
        assertNull(archive.load().project(listOf("Wohnung"))?.heading)
    }

    @Test
    fun `sets a broken index aside instead of overwriting it`() = runBlocking {
        files.write(Index.NAME, "{ not json".encodeToByteArray())
        assertTrue(archive.load().documents.isEmpty())
        assertTrue(files.files.keys.any { it.startsWith(".document-manager.broken-") })
    }

    @Test
    fun `keeps every detail through the index file`() {
        val details =
            bill.copy(
                contact = Contact("Telekom", "+49 800 3301000"),
                reminder = Reminder(LocalDate.of(2027, 1, 10), "Kündigen"),
                fingerprint = -42,
                text = "Seite 1 von 2",
                isPaid = true,
            )
        val index = Index(mapOf("a.pdf" to details), mapOf("Telekom" to "Business"))
        assertEquals(index, Index.parse(index.text))
    }

    @Test
    fun `reads an index with a broken iban and date`() {
        val index =
            Index.parse(
                """{"documents": {"a.pdf": {"title": "Brief", "created": "gestern", "future": 1,
                   "payment": {"recipient": "Amt", "iban": "DE00", "due": "2027-01-15"}}}}"""
            )
        val details = index.documents.getValue("a.pdf")
        assertNull(details.created)
        assertNull(details.payment?.iban)
        assertEquals(LocalDate.of(2027, 1, 15), details.payment?.due)
    }

    @Test
    fun `takes a title from a file name that says something`() {
        assertEquals("Rechnung HK-2026-1873", Details.title("Rechnung_HK-2026-1873.pdf"))
        assertEquals("Gehaltsabrechnung Dezember", Details.title("Gehaltsabrechnung  Dezember.pdf"))
        val meaningless =
            listOf(
                "Scan_20261222_0014.pdf",
                "document (3).pdf",
                "IMG-20261201.pdf",
                "0f8a6d9c-1e2b-4c3d.pdf",
                "Unbenannt.pdf",
                "17.pdf",
                "1".repeat(200) + ".pdf",
            )
        assertEquals(meaningless.map { "" }, meaningless.map(Details::title))
    }
}
