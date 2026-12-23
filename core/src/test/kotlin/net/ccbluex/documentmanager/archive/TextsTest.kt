package net.ccbluex.documentmanager.archive

import java.io.File
import java.nio.file.Path
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.ccbluex.documentmanager.sorting.Transcript
import org.junit.jupiter.api.io.TempDir

/** @agent claude-opus-5-6 */
class TextsTest {
    @TempDir lateinit var folder: Path

    private val file: File
        get() = folder.resolve("library.texts").toFile()

    private fun document(path: String, modified: Long = 1_000, size: Long = 10, text: String? = null): Document {
        val names = path.split('/')
        return Document(path, names.last(), names.dropLast(1), Details(text = text), size, modified)
    }

    private fun library(vararg documents: Document) = Contents(documents.toList())

    private suspend fun Texts.waiting(contents: Contents) = unread(contents).map { it.document.id }

    private suspend fun Texts.found(query: String, contents: Contents) =
        contents.search(query, texts = search(query)).run {
            if (isNarrowed) documents.map { it.id }.toSet() else emptySet()
        }

    @Test
    fun `finds documents by words that are only in their file`() = runBlocking {
        val contents = library(document("Auto/Vertrag.pdf"), document("Strom.pdf"))
        val texts = Texts(file)
        texts.keep(contents.documents[0], "TOYOTA\tGarantie\r\nüber 1.234,50 € bis 2031")
        assertEquals(setOf("Auto/Vertrag.pdf"), texts.found("toyota", contents))
        assertEquals(setOf("Auto/Vertrag.pdf"), texts.found("auto ÜBER 1.234,5 garant", contents))
        assertEquals(emptySet(), texts.found("toyota strom", contents))
        assertEquals(emptySet(), texts.found("  ", contents))
    }

    @Test
    fun `counts the words of the file and of the title together`() = runBlocking {
        val service = document("Auto/Werkstatt.pdf").copy(details = Details(title = "Inspektion 2019"))
        val contents = library(service, document("Auto/Garantie.pdf"))
        val texts = Texts(file)
        contents.documents.forEach { texts.keep(it, "Seite 3: Toyota Corolla") }
        assertEquals(setOf(service.id), texts.found("toyota 2019", contents))
        assertEquals(2, texts.found("toyota auto", contents).size)
        assertEquals(emptySet(), texts.found("toyota 2020", contents))
    }

    @Test
    fun `finds what a search in the whole text finds`() = runBlocking {
        val stream = assertNotNull(javaClass.getResourceAsStream("/household/library.jsonl"))
        val written =
            stream.bufferedReader().readLines().map { line ->
                Json.parseToJsonElement(line).jsonObject["text"]?.jsonPrimitive?.content.orEmpty()
            }
        val documents = written.indices.map { document("$it.pdf") }
        val texts = Texts(file)
        documents.forEachIndexed { index, document -> texts.keep(document, written[index]) }

        val random = Random(1)
        val words = written.flatMap { it.split(Regex("""\s+""")) }.filter { it.length > 2 }
        repeat(100) {
            val query = List(2) { words.random(random).run { drop(random.nextInt(length - 1)) } }
            val wanted = query.map { it.lowercase().replace(',', '.') }
            val expected =
                documents.indices.filter { index ->
                    val text = written[index].lowercase().replace(',', '.')
                    wanted.all { it in text || it in documents[index].words }
                }
            val found = texts.found(query.joinToString(" "), Contents(documents))
            assertEquals(expected.map { "$it.pdf" }.toSet(), found, "$query")
        }
    }

    @Test
    fun `keeps numbers together as they are printed`() = runBlocking {
        val contents = library(document("Brief.pdf"))
        val texts = Texts(file)
        texts.keep(
            contents.documents.single(),
            "3704 Seite 1\nIBAN DE89 3704  0044 0532\nKunden-Nr. 12\u00A03456/7 vom 3.5.2026",
        )
        val items = file.readText().trim().split('\t')
        assertTrue(items.containsAll(listOf("de89 3704 0044 0532", "kunden-nr.", "12 3456/7", "3.5.2026")), "$items")
        assertEquals(setOf("Brief.pdf"), texts.found("0044 DE89 3456", contents))
    }

    @Test
    fun `finds words the page breaks apart and umlauts made of two characters`() = runBlocking {
        val contents = library(document("Police.pdf", text = null))
        val texts = Texts(file)
        val lines =
            listOf("Ihre Haftpflichtver- ", "  sicherung gilt fu\u0308r Sie\r", "E-\r", "Mail Nr. 4711-", "0815")
        texts.keep(contents.documents.single(), lines.joinToString("\n"))
        listOf("haftpflichtversicherung", "haftpflichtver-", "sicherung", "für", "4711- 0815", "mail").forEach {
            assertEquals(setOf("Police.pdf"), texts.found(it, contents), it)
        }
        assertEquals(emptySet(), texts.found("47110815", contents))
    }

    @Test
    fun `copes with a page full of figures`() = runBlocking {
        val contents = library(document("Messwerte.pdf"))
        val texts = Texts(file)
        texts.keep(contents.documents.single(), (1..50_000).joinToString(" ") { "$it.5" })
        assertEquals(setOf("Messwerte.pdf"), texts.found("1234.5 9999.5", contents))
        assertTrue(file.length() < 250_000)
    }

    @Test
    fun `stays away once its file was deleted with the library`() = runBlocking {
        val contents = library(document("a.pdf"), document("b.pdf"))
        val texts = Texts(file)
        texts.keep(contents.documents[0], "Wort")
        file.delete()
        texts.keep(contents.documents[1], "Wort")
        assertEquals(emptyList(), texts.waiting(contents))
        repeat(200) { texts.keep(contents.documents[1], "Wort") }
        texts.follow(Contents(contents.documents.map { it.copy(id = "neu/${it.id}") }))
        assertFalse(file.exists())
    }

    @Test
    fun `starts with the newest pdf and leaves photos and scans for last`() = runBlocking {
        val scan = document("Scan.pdf", modified = 5)
        val contents =
            library(
                document("Alt.pdf", 1),
                scan,
                document("Foto.jpg", 9),
                document("Neu.pdf", 3),
                document("Neuer.pdf", 4),
            )
        val texts = Texts(file)
        texts.keep(scan, "Seite 1", isScan = true)
        texts.tried(contents.documents.last())
        assertEquals(
            listOf(
                "Neu.pdf" to false,
                "Alt.pdf" to false,
                "Foto.jpg" to true,
                "Scan.pdf" to true,
                "Neuer.pdf" to false,
            ),
            texts.unread(contents).map { it.document.id to it.isScan },
        )
        assertEquals(setOf("Scan.pdf"), texts.found("seite", contents))
    }

    @Test
    fun `carries on after a stop at any moment`() = runBlocking {
        val contents = library(document("a.pdf"), document("b.pdf"), document("c.pdf"))
        val texts = Texts(file)
        texts.follow(contents)
        contents.documents.dropLast(1).forEach {
            texts.tried(it)
            texts.keep(it, "Wort ${it.name}")
        }
        val whole = file.readBytes()
        for (length in 0..whole.size) {
            file.writeBytes(whole.copyOf(length))
            Texts(file).keep(contents.documents.last(), "Letztes")
            val next = Texts(file)
            assertEquals(setOf("c.pdf"), next.found("letztes", contents))
            assertEquals(setOf("a.pdf", "b.pdf") - next.waiting(contents).toSet(), next.found("wort", contents))
        }
        assertEquals(emptyList(), Texts(file).waiting(contents))
    }

    @Test
    fun `reads a changed file again and knows the old words until then`() = runBlocking {
        val old = document("Brief.pdf")
        val new = old.copy(size = 11)
        val texts = Texts(file)
        texts.keep(old, "alte Fassung")
        assertTrue(texts.follow(library(new)))
        assertEquals(listOf("Brief.pdf"), texts.waiting(library(new)))
        assertEquals(setOf("Brief.pdf"), texts.found("alte", library(new)))

        texts.tried(new)
        texts.keep(new, "neue Fassung")
        assertEquals(emptyList(), texts.waiting(library(new)))
        assertEquals(emptySet(), texts.found("alte", library(new)))
        assertEquals(setOf("Brief.pdf"), texts.found("neue", library(new)))
        assertEquals(listOf("Brief.pdf"), texts.waiting(library(new.copy(modified = 2_000))))
    }

    @Test
    fun `tries an unreadable file once until it changes`() = runBlocking {
        val locked = document("Gehalt.pdf")
        Texts(file).giveUp(locked)
        assertEquals(emptyList(), Texts(file).waiting(library(locked)))
        assertEquals(listOf("Gehalt.pdf"), Texts(file).waiting(library(locked.copy(size = 9))))
    }

    @Test
    fun `goes on with a long scan where it stopped`() = runBlocking {
        val scan = document("Ordner.pdf")
        val contents = library(scan)
        Texts(file).keep(scan, "Deckblatt eins", isScan = true, pages = 10)
        val texts = Texts(file)
        texts.tried(scan)
        assertEquals(listOf(true to 10), texts.unread(contents).map { it.isScan to it.pages })
        texts.keep(scan, "Deckblatt zwei", isScan = true, pages = 20)
        assertEquals(setOf("Ordner.pdf"), texts.found("eins zwei", contents))
        texts.keep(scan, "drei")
        assertEquals(emptyList(), Texts(file).waiting(contents))
        assertEquals(setOf("Ordner.pdf"), Texts(file).found("deckblatt eins zwei drei", contents))

        val new = scan.copy(size = 11)
        assertEquals(listOf(0), texts.unread(library(new)).map { it.pages })
        texts.keep(new, "vier")
        assertEquals(emptySet(), texts.found("eins", library(new)))
    }

    @Test
    fun `keeps the typed pages when the scanned ones can't be read`() = runBlocking {
        val mixed = document("Vertrag.pdf")
        val texts = Texts(file)
        texts.keep(mixed, "Kaution", isScan = true)
        texts.tried(mixed)
        texts.giveUp(mixed)
        assertEquals(emptyList(), Texts(file).waiting(library(mixed)))
        assertEquals(setOf("Vertrag.pdf"), Texts(file).found("kaution", library(mixed)))
    }

    @Test
    fun `gives up on a file that stopped the app three times`() = runBlocking {
        val contents = library(document("Kaputt.pdf", 9), document("Brief.pdf", 1))
        repeat(3) { count ->
            val order = listOf("Kaputt.pdf", "Brief.pdf").let { if (count == 0) it else it.reversed() }
            assertEquals(order, Texts(file).waiting(contents))
            Texts(file).tried(contents.documents.first())
        }
        assertEquals(listOf("Brief.pdf"), Texts(file).waiting(contents))
    }

    @Test
    fun `leaves out documents that brought their text until their file changes`() = runBlocking {
        val scanned = document("Scan.pdf", text = "Stadtwerke")
        val long = document("Vertrag.pdf", text = "x".repeat(4000))
        val texts = Texts(file)
        assertEquals(listOf("Vertrag.pdf"), texts.waiting(library(scanned, long)))
        assertFalse(texts.follow(library(scanned)))
        assertFalse(texts.follow(library(scanned.copy(modified = 2_000))))
        val longer = library(scanned.copy(size = 20))
        assertTrue(Texts(file).follow(longer))
        assertEquals(listOf("Scan.pdf"), Texts(file).waiting(longer))
    }

    @Test
    fun `reads files of an older version once more, but only where nobody wrote details`() = runBlocking {
        val bare = document("Scan.pdf")
        val written = document("Gas.pdf").copy(details = Details("Gas"))
        val contents = library(bare, written)
        val old = """{"document":"%s","name":"%s","size":10,"modified":1000,"isRead":true}"""
        file.writeText(contents.documents.joinToString("") { "\nwort\t${old.format(it.id, it.name)}" })
        val texts = Texts(file)
        assertTrue(texts.follow(contents))
        assertFalse(texts.follow(contents))
        assertEquals(listOf("Scan.pdf" to true), texts.unread(contents).map { it.document.id to it.isKnown })
        assertEquals(emptyMap(), texts.letters(contents))

        texts.tried(bare)
        texts.keep(bare, "", letter = Transcript("Ein   Brief"))
        assertEquals(emptyList(), Texts(file).waiting(contents))
        assertEquals(setOf("Scan.pdf", "Gas.pdf"), Texts(file).found("wort", contents))
        val key = Texts(file).letters(contents).getValue("Scan.pdf")
        assertEquals("Ein   Brief", Texts(file).letter(key)?.text)
    }

    @Test
    fun `gives up on a file of an older version that can't be read any more`() = runBlocking {
        val bare = document("Scan.pdf")
        file.writeText(
            """
            |
            |wort	{"document":"Scan.pdf","name":"Scan.pdf","size":10,"modified":1000,"isRead":true}
            """
                .trimMargin()
        )
        repeat(3) {
            assertEquals(listOf("Scan.pdf"), Texts(file).waiting(library(bare)))
            Texts(file).tried(bare)
        }
        assertEquals(emptyList(), Texts(file).waiting(library(bare)))
        assertEquals(setOf("Scan.pdf"), Texts(file).found("wort", library(bare)))
    }

    @Test
    fun `keeps one letter per file and none of a file that is gone`() = runBlocking {
        val letters = folder.resolve("library.letters").toFile()
        val documents = List(3) { document("$it.pdf") }
        val texts = Texts(file)
        repeat(120) { texts.keep(documents[it % 3], "Wort", letter = Transcript("Brief $it")) }
        assertEquals(3, letters.list().orEmpty().size)
        val contents = Contents(documents.drop(1))
        texts.follow(contents)
        assertEquals(2, letters.list().orEmpty().size)
        val last = texts.letters(contents).values.mapNotNull { Texts(file).letter(it)?.text }
        assertEquals(listOf("Brief 118", "Brief 119"), last.sorted())
        assertNull(texts.letter("weg"))
    }

    @Test
    fun `tells of new files only once`() = runBlocking {
        val contents = library(document("a.pdf"))
        assertTrue(Texts(file).follow(contents))
        assertFalse(Texts(file).follow(contents))
        assertEquals(listOf("a.pdf"), Texts(file).waiting(contents))
        assertTrue(Texts(file).follow(library(document("a.pdf"), document("b.pdf"))))
    }

    @Test
    fun `keeps the words of files that were moved or are away for a while`() = runBlocking {
        val texts = Texts(file)
        val documents = List(120) { document("$it.pdf", modified = it.toLong()) }
        documents.forEach { texts.keep(it, "Wort${it.name}") }
        assertFalse(texts.follow(Contents()))
        assertFalse(texts.follow(Contents(documents)))

        val moved = Contents(documents.map { document("Ordner/${it.name}", modified = it.modified) })
        val before = texts.changes.value
        assertFalse(texts.follow(moved))
        assertTrue(texts.changes.value > before)
        assertEquals(emptyList(), Texts(file).waiting(moved))
        assertEquals(setOf("Ordner/2.pdf"), Texts(file).found("wort2.pdf", moved))
    }

    @Test
    fun `never mixes up two files that look the same`() = runBlocking {
        val texts = Texts(file)
        texts.keep(document("a/Rechnung.pdf"), "Januar")
        texts.keep(document("b/Rechnung.pdf"), "Februar")
        val moved = library(document("2026/a/Rechnung.pdf"), document("2026/b/Rechnung.pdf"))
        assertTrue(texts.follow(moved))
        assertEquals(2, texts.waiting(moved).size)
        assertEquals(emptySet(), texts.found("januar", moved))
    }

    @Test
    fun `throws away what nobody needs any more`() = runBlocking {
        val texts = Texts(file)
        val documents = List(3) { document("$it.pdf") }
        texts.keep(documents[0], "geheim")
        repeat(200) { texts.keep(documents[1], "Fassung $it") }
        texts.keep(documents[2], "Brief")
        val contents = Contents(documents.drop(1))
        texts.follow(contents)
        assertEquals(2, file.readLines().count { it.isNotEmpty() })
        assertFalse("geheim" in file.readText())
        listOf(texts, Texts(file)).forEach {
            assertEquals(emptyList(), it.waiting(contents))
            assertEquals(setOf("1.pdf"), it.found("fassung 199", contents))
        }
    }
}
