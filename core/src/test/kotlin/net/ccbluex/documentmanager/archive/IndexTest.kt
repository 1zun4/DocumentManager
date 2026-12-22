package net.ccbluex.documentmanager.archive

import java.io.IOException
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** @agent claude-opus-5-6 */
class IndexTest {
    private val files = MemoryFiles()
    private val archive = FolderArchive(files) { 1_797_800_000_000 }

    private fun fill(index: String = INDEX): Unit = runBlocking {
        files.createFolder("Wohnung")
        files.createFolder(".trash")
        files.write("Wohnung/Mietvertrag.pdf", byteArrayOf(1))
        files.write("Brief.pdf", byteArrayOf(1, 2))
        files.write("Ohne.pdf", byteArrayOf(1, 2, 3))
        files.write(".trash/1797700000000 Alt.pdf", byteArrayOf(4))
        files.write(".trash/1797700000000 Neu.pdf", byteArrayOf(5))
        files.write(Index.NAME, index.encodeToByteArray())
    }

    private fun check(contents: Contents) {
        assertEquals(LocalDate.of(2027, 3, 1), contents.document("Wohnung/Mietvertrag.pdf")?.details?.reminder?.date)
        assertEquals(true, contents.document("Brief.pdf")?.details?.isPaid)
        assertEquals(Details(), contents.document("Ohne.pdf")?.details)
        assertEquals("Privat", contents.project(listOf("Wohnung"))?.heading)
    }

    @Test
    fun `takes over a library of the first release`() = runBlocking {
        fill()
        check(archive.load())
        assertEquals(INDEX, files.files[".document-manager/index-0.1.0.json"]?.decodeToString())
        assertTrue(Index.NAME !in files.files)
        check(archive.load())

        val trash = archive.trash().associateBy { it.name }
        assertEquals("Altes" to listOf("Wohnung"), trash["Alt.pdf"]?.let { it.title to it.project })
        assertEquals("Neues" to 1_797_700_000_001, trash["Neu.pdf"]?.let { it.title to it.deleted })
        archive.restore(trash.getValue("Alt.pdf"))
        assertEquals("Altes", archive.load().document("Wohnung/Alt.pdf")?.title)
    }

    @Test
    fun `opens a library of the first release that can't be written to`() = runBlocking {
        fill()
        val locked =
            object : Files by files {
                override suspend fun write(path: String, bytes: ByteArray) = throw IOException("Read only")

                override suspend fun createFolder(path: String) = throw IOException("Read only")

                override suspend fun move(from: String, to: String) = throw IOException("Read only")
            }
        val known = FolderArchive(locked).load()
        check(known)
        check(FolderArchive(locked).load(known))
        assertTrue(Index.NAME in files.files)
    }

    @Test
    fun `finds the details when the first release was stopped while writing them`() = runBlocking {
        fill()
        files.move(Index.NAME, ".${Index.NAME}.part")
        check(archive.load())
        check(archive.load())
    }

    @Test
    fun `shows the last known details while the old index is damaged`() = runBlocking {
        fill("{ not json")
        val known =
            Contents(
                listOf(Document("Brief.pdf", "Brief.pdf", details = Details("Brief", type = "Bescheid"))),
                headings = mapOf("Wohnung" to "Privat"),
            )
        val contents = archive.load(known)
        assertEquals("Bescheid", contents.document("Brief.pdf")?.details?.type)
        assertEquals("{ not json", files.files[Index.NAME]?.decodeToString())
        archive.update(contents.documents.single { it.name == "Brief.pdf" }) { it.copy(isPaid = true) }
        assertEquals("Bescheid", archive.load().document("Brief.pdf")?.details?.type)
    }

    @Test
    fun `changes a document of the first release before the library was loaded`() = runBlocking {
        fill()
        val cached = Document("Brief.pdf", "Brief.pdf", details = Details("Brief", type = "Bescheid"), size = 2)
        val updated = archive.update(cached) { it.copy(isPaid = true) }
        val stored = archive.load().document("Brief.pdf")
        assertEquals(
            Triple(updated.id, "Bescheid", true),
            stored?.let { Triple(it.id, it.details.type, it.details.isPaid) },
        )
    }

    @Test
    fun `adds what a phone on the first release files later`() = runBlocking {
        fill()
        val known = archive.load()
        files.write("Später.pdf", byteArrayOf(7, 7, 7, 7))
        files.write(
            Index.NAME,
            """{"documents": {"Später.pdf": {"title": "Später", "paid": true}}}""".encodeToByteArray(),
        )
        val contents = archive.load(known)
        check(contents)
        assertEquals("Später", contents.document("Später.pdf")?.details?.title)
        assertTrue(".document-manager/index-0.1.0 (2).json" in files.files)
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
}

internal const val INDEX: String =
    """{
    "documents": {
        "Wohnung/Mietvertrag.pdf": {"title": "Mietvertrag", "reminder": {"date": "2027-03-01"}},
        "Brief.pdf": {"title": "Brief", "payment": {"recipient": "Amt"}, "paid": true},
        "Weg.pdf": {"title": "Weg"}
    },
    "headings": {"Wohnung": "Privat"},
    "trash": {
        ".trash/1797700000000 Alt.pdf": {"path": "Wohnung/Alt.pdf", "details": {"title": "Altes"}, "deleted": 1797700000000},
        ".trash/1797700000000 Neu.pdf": {"path": "Neu.pdf", "details": {"title": "Neues"}, "deleted": 1797700000001}
    }
}"""
