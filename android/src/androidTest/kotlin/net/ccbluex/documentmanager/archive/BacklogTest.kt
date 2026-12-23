package net.ccbluex.documentmanager.archive

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.pdf.FILLER
import net.ccbluex.documentmanager.pdf.ScannedPage
import net.ccbluex.documentmanager.pdf.append
import net.ccbluex.documentmanager.pdf.engine
import net.ccbluex.documentmanager.pdf.jpeg
import net.ccbluex.documentmanager.pdf.protect
import net.ccbluex.documentmanager.pdf.sample
import net.ccbluex.documentmanager.pdf.scan
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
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
        File(app.filesDir, "libraries").listFiles().orEmpty().filter { name in it.name }.forEach { it.delete() }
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

    @Test
    fun leavesLibrariesAloneThatReadForThemselves() = runBlocking {
        shelf = Shelf(app, Library(name, "Test", webDav), object : Archive by FolderArchive(server) {}, app.outbox)
        put("Brief.pdf", sample(pages = 1))
        assertTrue(work())
        assertEquals(emptyList(), server.copied)
    }

    private fun kept(): List<String> = File(app.filesDir, "libraries").list().orEmpty().filter { it.startsWith(name) }

    @Test
    fun aRemovedLibraryTakesItsWordsAlong() = runBlocking {
        val library = Library(name, "Test", webDav)
        app.settings.updateData { it.copy(libraries = it.libraries + library) }
        val texts = assertNotNull(app.shelves().first { it.library.id == name }.texts)
        texts.keep(Document("Brief.pdf", "Brief.pdf"), "Wort")
        assertEquals(listOf("$name.texts"), kept())
        app.remove(library)
        texts.keep(Document("Neu.pdf", "Neu.pdf"), "Wort")
        texts.follow(Contents())
        delay(2_500)
        assertEquals(emptyList(), kept())

        listOf("texts", "texts.part").forEach { File(app.filesDir, "libraries/$name.$it").writeText("x") }
        app.tidy()
        delay(1_000)
        assertEquals(emptyList(), kept())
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
