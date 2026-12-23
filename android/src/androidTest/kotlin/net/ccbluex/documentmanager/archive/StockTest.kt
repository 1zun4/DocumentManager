package net.ccbluex.documentmanager.archive

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.WorkManager
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.pdf.sample
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class StockTest {
    private class Server(private val files: Files) : Files by files {
        val copied = mutableListOf<String>()
        val refused = mutableSetOf<String>()
        var isDown = false

        override suspend fun list(path: String): List<Entry> = answer { files.list(path) }

        override suspend fun copy(path: String, to: File) = answer {
            copied += path
            if (path in refused) throw IOException("No access to $path")
            files.copy(path, to)
        }

        private suspend fun <T> answer(block: suspend () -> T): T =
            if (isDown) throw ServiceException("Test", null, "Nobody answers") else block()
    }

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val name = "test-${UUID.randomUUID()}"
    private val folder = File(app.cacheDir, name).apply { mkdirs() }
    private val disk = File(app.cacheDir, "$name-disk")
    private val server = Server(Directory(folder.toPath()))
    private val library = Library(name, "Test", Location.WebDav("http://localhost", "", ""))
    private var shelf = opened()
    private val stock = Stock(app) { listOf(shelf) }
    private var time = 1_700_000_000_000

    private fun opened() = Shelf(app, library, FolderArchive(server))

    @After
    fun tearDown() = runBlocking {
        delay(2_500)
        folder.deleteRecursively()
        disk.deleteRecursively()
        File(app.filesDir, "libraries").listFiles().orEmpty().filter { name in it.name }.forEach { it.delete() }
        listOf("recent", "kept").forEach { File(app.filesDir, "$it/$name").deleteRecursively() }
        WorkManager.getInstance(app).cancelUniqueWork("stock/$name")
        Unit
    }

    private suspend fun put(vararg paths: String, bytes: ByteArray = "one".toByteArray()) {
        paths.forEach { path ->
            time += 86_400_000
            File(folder, path).apply {
                parentFile?.mkdirs()
                writeBytes(bytes)
                setLastModified(time)
            }
        }
        shelf.refresh()
    }

    private suspend fun open(path: String): Pair<String, Boolean> {
        val to = File(app.cacheDir, "$name.opened")
        try {
            val isLatest = shelf.open(shelf.contents.value?.documents.orEmpty().first { it.path == path }, to)
            return to.readText() to isLatest
        } finally {
            to.delete()
        }
    }

    private suspend fun wanted(): List<String> = shelf.wanted().map { it.path }

    @Test
    fun everythingIsHereWithoutAskingAndOpensWithoutAConnection() = runBlocking {
        put("Geburtsurkunde.pdf", "Reise/Ticket.pdf", "Reise/2026/Hotel.pdf")
        assertEquals(2, shelf.elsewhere.first { it.documents.size == 3 }.projects.size)
        assertTrue(stock.work(name))
        assertEquals(listOf("Reise/2026/Hotel.pdf", "Reise/Ticket.pdf", "Geburtsurkunde.pdf"), server.copied)
        withTimeout(5_000) { shelf.elsewhere.first { it == Elsewhere() } }
        delay(2_500)

        shelf = opened()
        assertTrue(stock.work(name))
        assertEquals(3, server.copied.size)
        server.isDown = true
        shelf.refresh()
        val paths = listOf("Geburtsurkunde.pdf", "Reise/Ticket.pdf", "Reise/2026/Hotel.pdf")
        assertEquals(List(3) { "one" to true }, paths.map { open(it) })
    }

    @Test
    fun theOldVersionStaysUntilTheNewOneIsHere() = runBlocking {
        put("Pass.pdf", "Strom.pdf")
        assertTrue(stock.work(name))
        put("Pass.pdf", bytes = "two pages".toByteArray())
        assertEquals(listOf("Pass.pdf"), wanted())
        server.isDown = true
        assertFalse(stock.work(name))
        assertEquals("one" to false, open("Pass.pdf"))
        server.isDown = false
        server.refused += "Pass.pdf"
        put("Gas.pdf")
        assertFalse(stock.work(name))
        assertEquals(listOf("Pass.pdf"), wanted())
        server.refused.clear()
        assertTrue(stock.work(name))
        server.isDown = true
        assertEquals("two pages" to true, open("Pass.pdf"))
    }

    @Test
    fun aMissingDiskTakesNothingAlongButADeletedDocumentGoes() = runBlocking {
        put("Pass.pdf", "Reise/Ticket.pdf")
        assertTrue(stock.work(name))
        assertTrue(folder.renameTo(disk))
        folder.mkdirs()
        shelf.refresh()
        assertIs<DocumentsMissingException>(shelf.problem.value)
        assertEquals("one" to true, open("Pass.pdf"))
        assertEquals(6L, shelf.size.first())

        folder.deleteRecursively()
        assertTrue(disk.renameTo(folder))
        File(folder, "Pass.pdf").delete()
        shelf.refresh()
        assertEquals(3L, shelf.size.first())
    }

    @Test
    fun onlyWhatWasOpenedStaysOnceTheSwitchIsOff() = runBlocking {
        put("Pass.pdf", "Strom.pdf", "Gas.pdf")
        assertTrue(stock.work(name))
        open("Pass.pdf")
        shelf.connect(library.copy(isKept = false), shelf.archive)
        withTimeout(5_000) { shelf.size.first { it == 3L } }
        assertEquals(emptyList(), wanted())
        assertEquals(Elsewhere(), shelf.elsewhere.value)
        assertTrue(stock.work(name))
        assertEquals(3, server.copied.size)
        server.isDown = true
        shelf.refresh()
        assertEquals(2, shelf.elsewhere.first { it.documents.isNotEmpty() }.documents.size)
        assertEquals("one" to true, open("Pass.pdf"))
        assertFailsWith<IOException> { open("Strom.pdf") }

        server.isDown = false
        shelf.connect(library, shelf.archive)
        shelf.refresh()
        assertEquals(listOf("Gas.pdf", "Strom.pdf"), wanted())
    }

    @Test
    fun aFileIsLoadedOnceForItsWordsAndForThePhone() = runBlocking {
        put("Brief.pdf", bytes = sample(pages = 1))
        assertTrue(Backlog(app) { listOf(shelf) }.work(name))
        assertEquals(listOf("Brief.pdf"), server.copied)
        assertTrue(stock.work(name))
        put("Rechnung.pdf", bytes = sample(pages = 2))
        assertTrue(stock.work(name))
        assertTrue(Backlog(app) { listOf(shelf) }.work(name))
        assertEquals(listOf("Brief.pdf", "Rechnung.pdf"), server.copied)
        val contents = shelf.contents.value ?: Contents()
        assertEquals(emptyList(), shelf.texts?.unread(contents)?.map { it.document.path })
    }

    private suspend fun scheduled(): NetworkType =
        WorkManager.getInstance(app)
            .getWorkInfosForUniqueWorkFlow("stock/$name")
            .first { it.isNotEmpty() }
            .single()
            .constraints
            .requiredNetworkType

    @Test
    fun aRunStartedByHandGoesOnInTheNextSlice() = runBlocking {
        put("Pass.pdf")
        assertTrue(Stock(app, slice = Duration.ZERO) { listOf(shelf) }.work(name, isNow = true))
        assertEquals(emptyList(), server.copied)
        assertEquals(NetworkType.NOT_REQUIRED, scheduled())
        assertTrue(stock.work(name, isNow = true))
        assertEquals(listOf("Pass.pdf"), server.copied)
    }

    @Test
    fun aRunStartedByHandWaitsLikeAnyOtherAfterAFailure() = runBlocking {
        put("Pass.pdf")
        server.isDown = true
        assertTrue(stock.work(name, isNow = true))
        assertEquals(NetworkType.UNMETERED, scheduled())
    }

    @Test
    fun aLibraryThatIsBackIsFoundWithoutAnyoneLooking() = runBlocking {
        put("Pass.pdf")
        server.isDown = true
        shelf.refresh()
        assertFalse(stock.work(name))
        server.isDown = false
        assertTrue(stock.work(name))
        assertEquals(listOf("Pass.pdf"), server.copied)
    }

    @Test
    fun aRemovedLibraryLoadsNothingMore() = runBlocking {
        put("Pass.pdf", "Strom.pdf")
        shelf.close()
        assertFalse(stock.work(name))
        assertEquals(emptyList(), server.copied)
        assertEquals(0L, app.copies.size(name))
    }
}
