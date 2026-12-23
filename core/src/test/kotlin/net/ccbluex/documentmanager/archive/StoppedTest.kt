package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
class StoppedTest {
    private val bill =
        Details(
            title = "Strom",
            created = LocalDate.of(2026, 12, 3),
            payment = Payment("Stadtwerke", null, amount = Amount(5495)),
            reminder = Reminder(LocalDate.of(2027, 1, 10)),
        )
    private val pdf = byteArrayOf(1, 2, 3)

    private class Library(val files: MemoryFiles, val document: Document, val deleted: Document)

    private suspend fun library(): Library {
        val files = MemoryFiles()
        val archive = FolderArchive(files)
        files.write("Vorlage.pdf", ByteArray(3))
        files.write("Zettel.pdf", ByteArray(3))
        archive.save(listOf("Wohnung"), bill.copy(title = "Gas"), ByteArray(3))
        val deleted = archive.save(listOf("Wohnung"), bill.copy(title = "Wasser"), byteArrayOf(4, 5, 6))
        archive.delete(deleted)
        return Library(files, archive.save(emptyList(), bill, pdf), deleted)
    }

    private fun atEveryWrite(
        change: suspend FolderArchive.(Library) -> Unit,
        check: suspend FolderArchive.(Library, Contents) -> Unit,
    ) = runBlocking {
        listOf(true, false).forEach { isDone ->
            var stop = 0
            do {
                val library = library()
                val stopping = Stopping(library.files, stop++, isDone)
                val finished =
                    try {
                        FolderArchive(stopping).change(library)
                        true
                    } catch (_: IOException) {
                        false
                    }
                repeat(2) {
                    val archive = FolderArchive(library.files)
                    val contents = archive.load()
                    val gas = contents.documents.single { it.title == "Gas" }
                    assertEquals(bill.payment to listOf("Wohnung"), gas.details.payment to gas.project, "stop $stop")
                    assertEquals(Details(), contents.document("Vorlage.pdf")?.details, "stop $stop")
                    archive.check(library, contents)
                }
            } while (!finished)
            assertTrue(stop > 2)
        }
    }

    private suspend fun FolderArchive.assertKept(contents: Contents, id: String, content: ByteArray) {
        val document = assertNotNull((contents.documents + trash()).singleOrNull { it.id == id }, "$id is gone")
        assertEquals(bill.payment to bill.reminder, document.details.payment to document.details.reminder)
        val stored = if (document.deleted == null) document else restore(document)
        assertContentEquals(content, read(stored))
    }

    @Test
    fun `saving files the document once with its details`() {
        val key = UUID.randomUUID().toString()
        atEveryWrite({ save(listOf("Neu"), bill.copy(title = "Neu"), byteArrayOf(9), key) }) { _, contents ->
            assertTrue(contents.documents.filter { "Neu" in it.name }.all { it.isUnpaid })
            save(listOf("Neu"), bill.copy(title = "Neu"), byteArrayOf(9), key)
            assertEquals(listOf(key), load().documents.filter { "Neu" in it.name }.map { it.id })
            assertKept(load(), key, byteArrayOf(9))
        }
    }

    @Test
    fun `renaming keeps the document and its details`() =
        atEveryWrite({ update(it.document) { old -> old.copy(title = "Strom Dezember") } }) { library, contents ->
            assertKept(contents, library.document.id, pdf)
        }

    @Test
    fun `replacing keeps the old and the new pdf reachable`() =
        atEveryWrite({ update(it.document, byteArrayOf(7)) { old -> old.copy(title = "Neu") } }) { library, contents ->
            val document = assertNotNull(contents.document(library.document.id))
            assertEquals(bill.payment, document.details.payment)
            val content = read(document)
            if (content.size == 1) {
                val earlier = trash().single { it.id.startsWith(library.document.id) }
                assertEquals(bill.payment, earlier.details.payment)
                assertContentEquals(
                    pdf,
                    library.files.files.entries.single { earlier.id in it.key && ".trash" in it.key }.value,
                )
            } else {
                assertContentEquals(pdf, content)
            }
        }

    @Test
    fun `putting an earlier version back loses neither of the two`() {
        val signed = byteArrayOf(7, 7)
        val earlier = File.createTempFile("earlier", ".pdf").apply { writeBytes(pdf) }
        atEveryWrite({ library ->
            val changed = FolderArchive(library.files).update(library.document, signed)
            revert(changed, earlier, "key")
        }) { library, contents ->
            val document = assertNotNull(contents.document(library.document.id))
            assertEquals(bill.payment to bill.reminder, document.details.payment to document.details.reminder)
            val versions = (earlier(document) + document).map { read(it).toList() }
            assertTrue(versions.containsAll(listOf(pdf.toList(), signed.toList())), "$versions")
        }
        earlier.delete()
    }

    @Test
    fun `moving keeps the document and its details`() =
        atEveryWrite({ move(it.document, listOf("Wohnung", "Strom")) }) { library, contents ->
            assertKept(contents, library.document.id, pdf)
        }

    @Test
    fun `describing and moving a file from outside keeps it`() =
        atEveryWrite({
            val file = load().document("Zettel.pdf") ?: error("missing")
            update(file) { it.copy(type = "Notiz") }
            move(file, listOf("Notizen"))
        }) { _, contents ->
            val file = contents.documents.single { it.name == "Zettel.pdf" }
            assertTrue(file.details.type == "Notiz" || file.project.isEmpty())
        }

    @Test
    fun `deleting keeps the document and its details`() =
        atEveryWrite({ delete(it.document) }) { library, contents ->
            assertKept(contents, library.document.id, pdf)
        }

    @Test
    fun `restoring keeps the document and its details`() =
        atEveryWrite({ restore(it.deleted) }) { library, contents ->
            assertKept(contents, library.deleted.id, byteArrayOf(4, 5, 6))
        }

    @Test
    fun `taking over a library of the first release carries on`() = runBlocking {
        listOf(true, false).forEach { isDone ->
            var stop = 0
            do {
                val files = MemoryFiles()
                files.createFolder("Wohnung")
                files.createFolder(".trash")
                files.write("Wohnung/Mietvertrag.pdf", pdf)
                files.write("Brief.pdf", pdf)
                files.write(".trash/1797700000000 Alt.pdf", pdf)
                files.write(".trash/1797700000000 Neu.pdf", pdf)
                files.write(Index.NAME, INDEX.encodeToByteArray())
                val stopping = Stopping(files, stop++, isDone)
                val archive = FolderArchive(stopping) { 1_797_800_000_000 }
                listOf(archive.load(), FolderArchive(files) { 1_797_800_000_000 }.load()).forEach { contents ->
                    val titles = contents.documents.associate { it.path to it.title }
                    assertEquals(mapOf("Wohnung/Mietvertrag.pdf" to "Mietvertrag", "Brief.pdf" to "Brief"), titles)
                    assertEquals(true, contents.document("Brief.pdf")?.details?.isPaid)
                    assertEquals(mapOf("Wohnung" to "Privat"), contents.headings)
                }
                val trash = FolderArchive(files) { 1_797_800_000_000 }.trash()
                assertEquals(setOf("Altes", "Neues"), trash.map { it.title }.toSet(), "stop $stop")
                assertTrue(Index.NAME !in files.files)
            } while (stopping.isStopped)
        }
    }
}

/** @agent claude-opus-5-6 */
private class Stopping(private val files: Files, private val after: Int, private val isDone: Boolean) : Files by files {
    private var writes = 0
    var isStopped = false
        private set

    private suspend fun change(block: suspend () -> Unit) {
        check()
        if (writes++ < after) return block()
        isStopped = true
        if (isDone) block()
        check()
    }

    private fun check() {
        if (isStopped) throw IOException("Stopped")
    }

    override suspend fun list(path: String): List<Entry> {
        check()
        return files.list(path)
    }

    override suspend fun read(path: String): ByteArray {
        check()
        return files.read(path)
    }

    override suspend fun copy(path: String, to: File) {
        check()
        files.copy(path, to)
    }

    override suspend fun write(path: String, bytes: ByteArray) = change { files.write(path, bytes) }

    override suspend fun write(path: String, from: File) = change { files.write(path, from) }

    override suspend fun createFolder(path: String) = change { files.createFolder(path) }

    override suspend fun move(from: String, to: String) = change { files.move(from, to) }

    override suspend fun delete(path: String) = change { files.delete(path) }
}
