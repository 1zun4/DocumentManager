package net.ccbluex.documentmanager.selection

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Basis
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Directory
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Files
import net.ccbluex.documentmanager.archive.FolderArchive
import net.ccbluex.documentmanager.archive.Outbox
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.document.provided
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class ZipTest {
    private class Server(private val files: Files) : Files by files {
        var isDown = false

        override suspend fun copy(path: String, to: File) =
            if (isDown) throw IOException("Nobody answers") else files.copy(path, to)
    }

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val name = "test-${UUID.randomUUID()}"
    private val folder = File(app.cacheDir, name).apply { mkdirs() }
    private val server = Server(Directory(folder.toPath()))
    private val library = Library(name, "Test", Location.WebDav("http://localhost", "", ""))
    private val outbox = Outbox(app, name) { emptyList() }
    private val archive = FolderArchive(server)
    private val shelf = Shelf(app, library, archive, outbox)
    private val payment = Payment("Werkstatt", null, amount = Amount(124010))
    private val before = handedOut()
    private val bill = Details("Ölwechsel", LocalDate.of(2026, 1, 5), "Müller", payment = payment)

    @After
    fun tearDown() = runBlocking {
        delay(2_500)
        folder.deleteRecursively()
        (handedOut() - before).forEach { File(app.cacheDir, "shared/$it").deleteRecursively() }
        File(app.filesDir, name).deleteRecursively()
        File(app.filesDir, "datastore/$name.json").delete()
        File(app.filesDir, "libraries/$name.json").delete()
        Unit
    }

    private fun entries(zip: InputStream): Map<String, ByteArray> =
        ZipInputStream(zip).use { input ->
            generateSequence { input.nextEntry }.associate { it.name to input.readBytes() }
        }

    private fun entries(zip: File) = entries(zip.inputStream())

    private fun handedOut(): Set<String> =
        File(app.cacheDir, "shared").list().orEmpty().filter { it.length == 36 }.toSet()

    @Test
    fun packsTheFilesWithAnOverview() = runBlocking {
        val document = archive.save(emptyList(), bill, "%PDF-stored".toByteArray())
        val zip = shelf.zip(app, "2026: Müller/Auto", listOf(document))
        assertEquals("2026_ Müller_Auto.zip", zip.name)
        assertEquals("application/zip", app.contentResolver.getType(provided(app, zip)))
        val entries = entries(zip)
        assertEquals(listOf("Documents/2026-01-05 Müller - Ölwechsel.pdf", "Overview.xlsx"), entries.keys.toList())
        assertEquals("%PDF-stored", entries.values.first().decodeToString())
        val sheet = entries(entries.values.last().inputStream()).getValue("xl/worksheets/sheet1.xml").decodeToString()
        assertContains(sheet, "<v>1240.10</v>")
        assertContains(sheet, "Unpaid")
    }

    @Test
    fun packsAChangeThatStillWaits() = runBlocking {
        val document = archive.save(emptyList(), bill, "%PDF-a".toByteArray())
        shelf.rewrite(document, Basis(6) {}) { it.writeText("%PDF-signed") }
        assertEquals("%PDF-signed", entries(shelf.zip(app, "Zip", listOf(document))).values.first().decodeToString())
    }

    @Test
    fun namesAFileByWhatItIs() = runBlocking {
        File(folder, "Bon.jpg").writeText("%PDF-not a picture")
        File(folder, "Foto.jpg").writeText("a picture")
        val names = entries(shelf.zip(app, "Zip", archive.load().documents)).keys
        assertEquals(setOf("Documents/Bon.pdf", "Documents/Foto.jpg", "Overview.xlsx"), names)
    }

    @Test
    fun leavesNothingBehindWhenStopped() = runBlocking {
        val document = archive.save(emptyList(), bill, "%PDF-a".toByteArray())
        server.isDown = true
        assertFailsWith<CancellationException> {
            shelf.zip(app, "Zip", listOf(document)) { throw CancellationException("Stopped") }
        }
        assertEquals(before, handedOut())
    }

    @Test
    fun saysWhatIsMissing() = runBlocking {
        val first = archive.save(emptyList(), bill, "%PDF-a".toByteArray())
        val second = archive.save(emptyList(), bill.copy(title = "Reifen"), "%PDF-b".toByteArray())
        val missing = mutableListOf<Document>()
        server.isDown = true
        val zip =
            shelf.zip(app, "Zip", listOf(first, second)) {
                missing += it
                server.isDown = false
                true
            }
        assertEquals(setOf("Ölwechsel", "Reifen"), missing.map { it.title }.toSet())
        assertEquals(3, entries(zip).size)
    }
}
