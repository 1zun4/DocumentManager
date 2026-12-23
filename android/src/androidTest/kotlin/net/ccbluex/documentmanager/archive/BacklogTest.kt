package net.ccbluex.documentmanager.archive

import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.pdf.FILLER
import net.ccbluex.documentmanager.pdf.ScannedPage
import net.ccbluex.documentmanager.pdf.append
import net.ccbluex.documentmanager.pdf.code
import net.ccbluex.documentmanager.pdf.engine
import net.ccbluex.documentmanager.pdf.invoice
import net.ccbluex.documentmanager.pdf.jpeg
import net.ccbluex.documentmanager.pdf.protect
import net.ccbluex.documentmanager.pdf.sample
import net.ccbluex.documentmanager.pdf.scan
import net.ccbluex.documentmanager.pdf.searchable
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import net.ccbluex.documentmanager.sorting.Transcript
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class BacklogTest {
    private class Server(private val folder: File) : Files by Directory(folder.toPath()) {
        val copied = mutableListOf<String>()
        val failures = mutableMapOf<String, IOException>()
        var answers = Int.MAX_VALUE

        override suspend fun list(path: String): List<Entry> {
            if (answers <= 0) throw IOException("Nobody answers")
            return Directory(folder.toPath()).list(path)
        }

        override suspend fun copy(path: String, to: File) {
            copied += path
            if (answers-- <= 0) throw IOException("Nobody answers")
            failures[path]?.let { throw it }
            File(folder, path).copyTo(to, overwrite = true)
        }
    }

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val name = "test-${UUID.randomUUID()}"
    private val folder = File(app.cacheDir, name).apply { mkdirs() }
    private val server = Server(folder)
    private val webDav = Location.WebDav("http://localhost", "", "")
    private val phone = Location.Phone("content://com.android.externalstorage.documents/tree/primary%3ATest")
    private var shelf = opened(webDav)
    private var time = 1_700_000_000_000

    private fun opened(location: Location) =
        Shelf(app, Library(name, "Test", location), FolderArchive(server), app.outbox)

    @After
    fun tearDown() = runBlocking {
        delay(2_500)
        folder.deleteRecursively()
        File(app.filesDir, "libraries")
            .listFiles()
            .orEmpty()
            .filter { name in it.name }
            .forEach { it.deleteRecursively() }
    }

    private fun put(path: String, bytes: ByteArray) {
        time += 60_000
        File(folder, path).apply {
            parentFile?.mkdirs()
            writeBytes(bytes)
            setLastModified(time)
        }
    }

    private suspend fun scanned(vararg lines: String): ByteArray =
        engine.append(null, listOf(ScannedPage(scan(lines.toList()).jpeg())))

    private suspend fun work(): Boolean = Backlog(app) { listOf(shelf) }.work(name)

    private suspend fun unread(): List<String> =
        shelf.texts?.unread(shelf.contents.value ?: Contents()).orEmpty().map { it.document.path }

    private suspend fun found(query: String): List<String> =
        shelf.contents.value?.search(query, texts = shelf.texts?.search(query).orEmpty())?.documents.orEmpty().map {
            it.path
        }

    private fun state(): Map<String, Pair<Long, Long>> =
        folder.walk().filter { it.isFile }.associate { it.path to (it.length() to it.lastModified()) }

    @Test
    fun readsEveryKindOfFileAndLeavesTheFolderAlone() = runBlocking {
        put("Brief.pdf", sample(pages = 1))
        put("Auto/Scan.pdf", scanned("Toyota Garantie", "bis 2031"))
        put("Foto.jpg", scan(listOf("Quittung Baumarkt")).jpeg())
        put("Gesperrt.pdf", engine.protect(sample(), "geheim"))
        put("Kaputt.pdf", "%PDF-1.4 kaputt".toByteArray())
        put("Leer.pdf", ByteArray(0))
        put("Notiz.txt", "Toyota".toByteArray())
        val before = state()

        assertTrue(work())
        assertEquals(emptyList(), unread())
        assertEquals(listOf("Auto/Scan.pdf"), found("garantie toyota auto"))
        assertEquals(listOf("Foto.jpg"), found("baumarkt"))
        assertEquals(listOf("Brief.pdf"), found("invoice waits"))
        assertEquals(6, server.copied.size)
        assertEquals(before, state())

        assertTrue(work())
        assertEquals(6, server.copied.size)
    }

    private fun day(offset: Long): String =
        LocalDate.now().plusDays(offset).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))

    private fun bill(number: Int): Array<String> =
        arrayOf(
            "Musterwerk GmbH, Am Deich 4, 43711 Musterau",
            "Frau",
            "Erika Muster",
            "Teichweg 2",
            "43712 Musterau",
            "Datum: ${day(-4)}",
            "Rechnung 26-08$number",
            "Sehr geehrte Frau Muster,",
            "Rechnungsbetrag 1$number,00 EUR",
            "Bitte zahlen Sie bis zum ${day(9)}",
            "IBAN DE89 3704 0044 0532 0130 00",
        )

    private suspend fun shown(id: String, isRight: (Document) -> Boolean = { it.isRead }): Document =
        withTimeout(10_000) {
            shelf.contents.mapNotNull { it?.document(id)?.takeIf(isRight) }.first()
        }

    @Test
    fun readsWhatALetterNobodyDescribedSays() = runBlocking {
        put("Haus/Scan_0070.pdf", scanned(*bill(19)))
        put("Haus/Rechnung für die Laube.jpg", scan(bill(20).toList()).jpeg())
        val before = state()
        assertTrue(work())

        val scan = shown("Haus/Scan_0070.pdf")
        assertEquals("Musterwerk", scan.details.correspondent)
        assertEquals("Rechnung", scan.details.type)
        assertEquals(LocalDate.now().minusDays(4), scan.date)
        assertEquals(Amount(11900) to LocalDate.now().plusDays(9), scan.proposed?.run { amount to due })
        assertNull(scan.details.payment)
        val photo = shown("Haus/Rechnung für die Laube.jpg")
        assertEquals("Rechnung für die Laube", photo.title)
        assertEquals(Amount(12000), photo.proposed?.amount)
        assertEquals(emptyList(), shelf.contents.value?.run { unpaid + doubtful })
        assertEquals(before, state())
    }

    @Test
    fun takesThePaymentCodeOfATypedPdf() = runBlocking {
        val payment =
            Payment(
                "Musterwerk GmbH",
                Iban.parse("DE89370400440532013000"),
                amount = Amount(4210),
                reference = "RG 1",
            )
        val page = scan(listOf("Musterwerk GmbH", "Rechnung vom ${day(-4)}", "IBAN DE89 3704 0044 0532 0130 00"))
        Canvas(page).drawBitmap(payment.code(480), 600f, 1000f, null)
        put("Scan.pdf", assertNotNull(engine.searchable(engine.append(null, listOf(ScannedPage(page.jpeg()))))))
        assertTrue(work())
        val found = shown("Scan.pdf")
        assertEquals(Amount(4210) to "RG 1", found.details.payment?.run { amount to reference })
        assertTrue(found.isDoubtful)
    }

    @Test
    fun takesTheInvoiceInsideAPdf() = runBlocking {
        val due = LocalDate.now().plusDays(3)
        put("Scan.pdf", invoice(due))
        assertTrue(work())
        val found = shown("Scan.pdf")
        assertEquals("Musterwerk" to due.minusDays(14), found.details.run { correspondent to created })
        assertEquals(Amount(4210) to due, found.details.payment?.run { amount to this.due })
        assertTrue(found.isDoubtful)
    }

    @Test
    fun goesOnWithTheLettersWhenItWasKilled() = runBlocking {
        val papers = List(4) { "Scan_000$it.pdf" }
        papers.forEachIndexed { index, name -> put(name, scanned(*bill(20 + index))) }
        val texts = assertNotNull(shelf.texts)
        val work = launch(Dispatchers.Default) { work() }
        withTimeout(60_000) { while (texts.letters(shelf.filed.value ?: Contents()).size < 2) delay(10) }
        work.cancelAndJoin()
        assertTrue(server.copied.size < 4)

        shelf = opened(webDav)
        assertTrue(work())
        papers.forEach { assertEquals("Musterwerk", shown(it).details.correspondent) }
        assertTrue(server.copied.size <= 5)
    }

    @Test
    fun aChangeStoresWhatTheLetterSaid() = runBlocking {
        put("Scan_0070.pdf", invoice(LocalDate.now().plusDays(3)))
        assertTrue(work())
        val letter = shown("Scan_0070.pdf")
        shelf.update(letter) { it.copy(payment = null, isPaid = false, isAssumed = false) }

        val stored = FolderArchive(server).load().documents.single().details
        assertEquals("Musterwerk" to letter.title, stored.correspondent to stored.title)
        assertNull(stored.payment)
        shelf = opened(webDav)
        assertTrue(work())
        assertNull(shown("Scan_0070.pdf") { !it.isRead }.details.payment)
        assertEquals(emptyList(), shelf.contents.value?.doubtful)
    }

    @Test
    fun leavesLibrariesAloneThatReadForThemselves() = runBlocking {
        shelf = Shelf(app, Library(name, "Test", webDav), object : Archive by FolderArchive(server) {}, app.outbox)
        put("Brief.pdf", sample(pages = 1))
        assertTrue(work())
        assertEquals(emptyList(), server.copied)
    }

    private fun kept(): Set<String> =
        File(app.filesDir, "libraries").list().orEmpty().filter { it.startsWith(name) }.toSet()

    @Test
    fun aRemovedLibraryTakesItsWordsAlong() = runBlocking {
        val library = Library(name, "Test", webDav)
        app.settings.updateData { it.copy(libraries = it.libraries + library) }
        val own = app.shelves().first { it.library.id == name }
        val texts = assertNotNull(own.texts)
        val letter = Document("Brief.pdf", "Brief.pdf")
        texts.keep(letter, "Wort", letter = Transcript("Wort"))
        own.readings?.look(Contents(listOf(letter)), LocalDate.now(), isComplete = true)
        assertEquals(setOf("$name.texts", "$name.letters", "$name.readings.json"), kept())
        app.remove(library)
        texts.keep(Document("Neu.pdf", "Neu.pdf"), "Wort")
        texts.follow(Contents())
        delay(2_500)
        assertEquals(emptySet(), kept())

        File(app.filesDir, "libraries/$name.letters").mkdirs()
        listOf("texts", "texts.part", "readings.json", "letters/1").forEach {
            File(app.filesDir, "libraries/$name.$it").writeText("x")
        }
        app.tidy()
        delay(1_000)
        assertEquals(emptySet(), kept())
    }

    @Test
    fun readsPdfsWithTextFirstWhenTheyAreOnThePhone() = runBlocking {
        shelf = opened(phone)
        put("Alt.pdf", sample(pages = 1))
        put("Scan.pdf", engine.append(sample(pages = 1), listOf(ScannedPage(scan(listOf("Zweite Seite")).jpeg()))))
        put("Foto.jpg", scan(listOf("Quittung")).jpeg())
        put("Neu.pdf", sample(pages = 1))
        assertTrue(work())
        assertEquals(listOf("Neu.pdf", "Scan.pdf", "Alt.pdf", "Foto.jpg", "Scan.pdf"), server.copied)
        assertEquals(listOf("Scan.pdf"), found("zweite invoice"))
    }

    @Test
    fun carriesOnWhereTheConnectionBroke() = runBlocking {
        repeat(3) { put("$it.pdf", sample(pages = 1)) }
        server.answers = 1
        assertFalse(work())
        assertEquals(listOf("1.pdf", "0.pdf"), unread())
        repeat(5) { assertFalse(work()) }

        server.answers = Int.MAX_VALUE
        shelf = opened(webDav)
        assertTrue(work())
        assertEquals(listOf("2.pdf", "1.pdf", "1.pdf", "0.pdf"), server.copied)
        assertEquals(3, found("invoice waits").size)
    }

    @Test
    fun aFileTheServerKeepsBackDoesNotStopTheOthers() = runBlocking {
        put("Brief.pdf", sample(pages = 1))
        put("Verboten.pdf", sample(pages = 1))
        server.failures["Verboten.pdf"] = ServiceException("WebDAV", 403, "Forbidden")
        assertTrue(work())
        assertEquals(listOf("Verboten.pdf", "Brief.pdf", "Verboten.pdf", "Verboten.pdf"), server.copied)
        assertEquals(listOf("Brief.pdf"), found("invoice waits"))
    }

    @Test
    fun aServerInTroubleGetsTimeToRecover() = runBlocking {
        repeat(3) { put("$it.pdf", sample(pages = 1)) }
        repeat(3) { server.failures["$it.pdf"] = ServiceException("WebDAV", 500, "Busy") }
        repeat(3) { assertFalse(work()) }
        assertEquals(listOf("2.pdf", "1.pdf", "0.pdf"), server.copied)
        server.failures.clear()
        assertTrue(work())
        assertEquals(3, found("invoice waits").size)
    }

    @Test
    fun readsAPdfLargerThanTheMemory() = runBlocking {
        val size = Runtime.getRuntime().maxMemory() * 5 / 4
        huge(File(folder, "Riesig.pdf"), size)
        assertTrue(work())
        assertEquals(listOf("Riesig.pdf"), found("invoice waits"))
    }

    private fun huge(file: File, size: Long) =
        RandomAccessFile(file, "rw").use { out ->
            val offsets = mutableListOf<Long>()
            fun write(text: String) = out.write(text.toByteArray())
            fun add(dictionary: String, stream: () -> Unit) {
                offsets += out.filePointer
                write("${offsets.size} 0 obj\n<< $dictionary >>\n")
                stream()
                write("endobj\n")
            }
            val text = "BT /F1 12 Tf 72 700 Td ($FILLER) Tj ET"
            val font = "/Font << /F1 << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> >>"
            val page = "/MediaBox [0 0 595 842] /Resources << $font /XObject << /Im 5 0 R >> >> /Contents 4 0 R"
            write("%PDF-1.4\n")
            add("/Type /Catalog /Pages 2 0 R") {}
            add("/Type /Pages /Kids [3 0 R] /Count 1") {}
            add("/Type /Page /Parent 2 0 R $page") {}
            add("/Length ${text.length}") { write("stream\n$text\nendstream\n") }
            add("/Type /XObject /Subtype /Image /Width 1 /Height 1 /Length $size") {
                write("stream\n")
                out.seek(out.filePointer + size)
                write("\nendstream\n")
            }
            val start = out.filePointer
            write("xref\n0 6\n0000000000 65535 f \n")
            offsets.forEach { write("%010d 00000 n \n".format(it)) }
            write("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n$start\n%%EOF\n")
        }
}
