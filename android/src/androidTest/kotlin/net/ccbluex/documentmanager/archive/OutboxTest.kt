package net.ccbluex.documentmanager.archive

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class OutboxTest {
    private class Server(private val files: Files) : Files by files {
        var isDown = false
        var duringWrite: suspend () -> Unit = {}

        override suspend fun list(path: String): List<Entry> = answer { files.list(path) }

        override suspend fun read(path: String): ByteArray = answer { files.read(path) }

        override suspend fun copy(path: String, to: File) = answer { files.copy(path, to) }

        override suspend fun write(path: String, bytes: ByteArray) = answer { files.write(path, bytes) }

        override suspend fun write(path: String, from: File) = answer {
            if (".trash" !in path) duringWrite().also { duringWrite = {} }
            files.write(path, from)
        }

        private suspend fun <T> answer(block: suspend () -> T): T =
            if (isDown) throw IOException("Nobody answers") else block()
    }

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val name = "test-${UUID.randomUUID()}"
    private val folder = File(app.cacheDir, name).apply { mkdirs() }
    private val server = Server(Directory(folder.toPath()))
    private val theirs = FolderArchive(Directory(folder.toPath()))
    private val library = Library(name, "Test", Location.WebDav("http://localhost", "", ""))
    private var shelf: Shelf? = null
    private val outbox = Outbox(app, name) { listOfNotNull(shelf) }
    private val bill = Details(title = "Strom", payment = Payment("Stadtwerke", null))

    private fun opened(): Shelf = shelf ?: Shelf(app, library, FolderArchive(server), outbox).also { shelf = it }

    @After
    fun tearDown() = runBlocking {
        delay(2_500)
        folder.deleteRecursively()
        File(app.filesDir, name).deleteRecursively()
        File(app.filesDir, "datastore/$name.json").delete()
        File(app.filesDir, "libraries/$name.json").delete()
        Unit
    }

    private suspend fun Shelf.rewrite(document: Document, size: Int, pdf: String) =
        rewrite(document, size.toLong()) { it.writeText(pdf) }

    private suspend fun Shelf.text(document: Document): String = read(document).decodeToString()

    private suspend fun waiting(): List<Pending> = outbox.items.first()

    private fun stored(document: Document): String = File(folder, document.path).readText()

    @Test
    fun changesWithoutAConnectionStayAndAreDeliveredLater() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        server.isDown = true
        shelf.rewrite(document, 1, "ab")
        assertFalse(outbox.deliver())
        assertEquals(true, waiting().single().change?.isTried)
        assertEquals("ab", shelf.text(document))
        shelf.rewrite(document, 2, "abc")
        assertEquals("abc", shelf.text(document))
        assertEquals("a", stored(document))

        server.isDown = false
        assertTrue(outbox.deliver())
        assertEquals("abc", stored(document))
        assertEquals(emptyList(), waiting())
        assertEquals(emptyList(), File(app.filesDir, name).list().orEmpty().toList())
        server.isDown = true
        assertEquals("abc", shelf.text(assertNotNull(shelf.document(document.id))))
    }

    @Test
    fun aChangeMadeDuringAnUploadFollows() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "ab")
        server.duringWrite = { shelf.rewrite(document, 2, "abc") }
        outbox.deliver()
        assertEquals("ab", stored(document))
        assertEquals("abc", shelf.text(document))
        assertTrue(outbox.deliver())
        assertEquals("abc", stored(document))
        assertEquals(1, theirs.load().documents.size)
    }

    @Test
    fun aChangeNeverGoesOnTopOfAnOlderCopy() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "ab")
        assertFailsWith<DocumentChangedException> { shelf.rewrite(document, 1, "ac") }
        assertEquals("ab", shelf.text(document))
        assertEquals(1, File(app.filesDir, name).list()?.size)
    }

    @Test
    fun bothVersionsStayWhenAnotherPhoneWasFaster() = runBlocking {
        val shelf = opened()
        val document = shelf.save(listOf("Wohnung"), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "a mine")
        theirs.update(theirs.load().documents.single(), "a theirs".toByteArray())
        assertTrue(outbox.deliver())

        val contents = theirs.load()
        assertEquals("a theirs", theirs.read(assertNotNull(contents.document(document.id))).decodeToString())
        val mine = contents.documents.single { it.id != document.id }
        assertEquals("a mine", theirs.read(mine).decodeToString())
        assertEquals(listOf("Wohnung"), mine.project)
        assertNull(mine.details.payment)
        assertEquals("a theirs", shelf.text(document))
        assertTrue(outbox.deliver())
        assertEquals(2, theirs.load().documents.size)
    }

    @Test
    fun aChangeOutlivesADeletedDocument() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "a mine")
        theirs.delete(document)
        assertTrue(outbox.deliver())
        val saved = theirs.load().documents.single()
        assertContentEquals("a mine".toByteArray(), theirs.read(saved))
        assertEquals(bill.payment, saved.details.payment)
        assertEquals(saved.id, shelf.document(document.id)?.id)

        val back = shelf.restore(shelf.trash().single())
        assertEquals(document.id, shelf.document(document.id)?.id)
        shelf.update(back) { it.copy(type = "Rechnung") }
        assertEquals(listOf(null, "Rechnung"), theirs.load().documents.map { it.details.type }.sortedBy { it != null })
    }

    @Test
    fun deletingTakesTheLastChangeAlong() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "ab")
        shelf.delete(document)
        assertEquals(emptyList(), waiting())
        shelf.undo()
        assertEquals("ab", theirs.read(theirs.load().documents.single()).decodeToString())
    }

    @Test
    fun aChangeWaitsWhileItsLibraryCannotBeOpened() = runBlocking {
        val opened = opened()
        val document = opened.save(emptyList(), bill, "a".toByteArray())
        app.settings.updateData { it.copy(libraries = it.libraries + library) }
        try {
            shelf = null
            opened.rewrite(document, 1, "ab")
            outbox.deliver()
            assertEquals(app.getString(R.string.library_lost), waiting().single().error)
            shelf = opened
            assertTrue(outbox.deliver())
            assertEquals("ab", stored(document))
        } finally {
            app.settings.updateData { it.copy(libraries = it.libraries - library) }
        }
    }

    @Test
    fun theTrashShowsTheEarlierVersionAndNotTheLatest() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        shelf.rewrite(document, 1, "ab")
        assertTrue(outbox.deliver())
        assertEquals("a", shelf.text(shelf.trash().single()))
        shelf.rewrite(document, 2, "abc")
        assertTrue(outbox.deliver())
        val gone = shelf.delete(document)
        assertEquals("abc", shelf.text(gone))
    }

    @Test
    fun showsWhatAnotherPhoneStored() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        assertEquals("a", shelf.text(document))
        theirs.update(document, "a theirs".toByteArray()) { it.copy(isPaid = true) }
        shelf.check(document.id)
        assertEquals("a theirs", shelf.text(document))
        assertEquals(true, shelf.document(document.id)?.details?.isPaid)
    }

    @Test
    fun aFileLargerThanTheMemoryIsStored() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        val size = Runtime.getRuntime().maxMemory() * 5 / 4
        shelf.rewrite(document, 1) { file -> RandomAccessFile(file, "rw").use { it.setLength(size) } }
        assertTrue(outbox.deliver())
        assertEquals(size, File(folder, document.path).length())
        assertEquals(emptyList(), waiting())
    }

    @Test
    fun aFileTooLargeForTheServerStaysWithAReason() = runBlocking {
        val archive =
            object : Archive by FolderArchive(server) {
                override suspend fun replace(document: Document, pdf: File) = update(document, pdf.whole()) { it }
            }
        val shelf = Shelf(app, library, archive, outbox).also { shelf = it }
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        val size = Runtime.getRuntime().maxMemory() / 2
        shelf.rewrite(document, 1) { file -> RandomAccessFile(file, "rw").use { it.setLength(size) } }
        assertTrue(outbox.deliver())
        assertEquals(app.getString(R.string.tools_error_memory), waiting().single().error)
    }

    @Test
    fun waitingChangesSurviveARestart() = runBlocking {
        val shelf = opened()
        val document = shelf.save(emptyList(), bill, "a".toByteArray())
        server.isDown = true
        shelf.rewrite(document, 1, "ab")
        val text = File(app.filesDir, "datastore/$name.json").readText()
        assertTrue(document.id in text)
        assertTrue(File(waiting().single().pdf).exists())
    }
}
