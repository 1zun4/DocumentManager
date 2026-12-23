package net.ccbluex.documentmanager.archive

import java.io.File
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.payment.Payment
import org.junit.jupiter.api.io.TempDir

/** @agent claude-opus-5-6 */
class CopiesTest {
    @TempDir lateinit var folder: File
    @TempDir lateinit var scratch: File
    private var free = Long.MAX_VALUE / 2
    private val opened by lazy { mutableListOf(open()) }
    private val copies
        get() = opened.last()

    private val letter = Document("a", "Brief.pdf", size = 3, modified = 1000)
    private val listed = Document("7", "scan.pdf", modified = 1000)

    private fun open() = Copies(folder, limit = 15, recentLimit = 9) { free }

    private fun text(name: String): File = File(scratch, name)

    private fun dated(id: String, year: Int) =
        letter.copy(id = id, details = Details(created = LocalDate.of(year, 1, 1)))

    private suspend fun put(document: Document, text: String, library: String = "nas", isOpened: Boolean = true) =
        copies.put(library, document, text("from").apply { writeText(text) }, isOpened)

    private suspend fun fetch(document: Document, text: String, library: String = "nas") =
        put(document, text, library, isOpened = false)

    private suspend fun sort(vararg documents: Document, isKept: Boolean = true, isLoaded: Boolean = true) =
        copies.sort("nas", Contents(documents.toList()), isKept, isLoaded)

    private suspend fun open(document: Document, library: String = "nas"): String? {
        val to = text("to").apply { delete() }
        return if (copies.open(library, document, to)) to.readText() else null
    }

    private suspend fun older(document: Document): String? {
        val to = text("to").apply { delete() }
        return if (copies.openOlder("nas", document, to)) to.readText() else null
    }

    private suspend fun load(contents: Contents, copies: Copies = this.copies, size: (String) -> Int = { 3 }) =
        buildList {
            while (true) {
                val here = copies.sort("nas", contents, isKept = true, isLoaded = true)
                val next = copies.fitting(contents.due(here)).firstOrNull() ?: break
                add(next.id)
                val file = text("from").apply { writeText("x".repeat(size(next.id))) }
                copies.put("nas", next, file, isOpened = false)
            }
        }

    private fun Document.paid() = copy(details = details.copy(payment = Payment("Stadtwerke", null), isPaid = true))

    private suspend fun here(documents: List<Document>, library: String = "nas"): List<String> =
        documents.filter { copies.has(library, it) }.map { it.id }

    private fun age(minutes: Int) {
        folder.walk().filter { it.isFile }.forEach { it.setLastModified(it.lastModified() - minutes * 60_000L) }
        opened += open()
    }

    private fun files(path: String = ""): Int = File(folder, path).walk().count { it.isFile }

    @Test
    fun `a copy counts until the file changes`() = runBlocking {
        put(letter, "one")
        assertEquals("one", open(letter))
        assertTrue(copies.has("nas", letter))
        assertFalse(copies.has("nas", letter.copy(size = 4)))
        assertEquals("one", open(letter.copy(name = "Vertrag.pdf", project = listOf("Wohnung"))))
        assertEquals(null, open(letter, library = "cloud"))
        val changed = letter.copy(size = 4, modified = 2000)
        assertEquals(null, open(changed))
        assertEquals("one", older(changed))
        put(changed, "four")
        assertEquals("four" to "four", open(changed) to older(letter))
        assertEquals(1, files())
        assertEquals(null, older(letter.copy(id = "b")))
    }

    @Test
    fun `a checksum outlives every change that leaves the file alone`() = runBlocking {
        val signed = listed.copy(checksum = "../../etc")
        put(signed, "one")
        assertEquals("one", open(signed.copy(modified = 2000)))
        assertEquals(null, open(signed.copy(checksum = "5d1c")))
        put(listed, "one")
        assertEquals(null, open(listed.copy(modified = 2000)))
        assertEquals("one", older(listed.copy(modified = 2000)))
        assertEquals(1, File(folder, "recent/nas").list()?.size)
    }

    @Test
    fun `what was just filed counts before the server tells its time`() = runBlocking {
        put(letter.undated(), "one")
        assertEquals("one", open(letter))
        assertEquals(emptyList(), Contents(listOf(letter)).due(sort(letter, isLoaded = false)))
        val told = letter.copy(modified = 1500)
        assertEquals(mapOf("a" to told.stamp), sort(told))
        assertEquals("one", open(told))
        assertEquals(null, open(letter.copy(modified = 2000)))
        assertEquals(listed, listed.undated())
    }

    @Test
    fun `what was opened here outlives everything else`() = runBlocking {
        val letters = List(5) { dated("$it", 1960 + it) }
        letters.forEach {
            put(it, "abc", library = "library ${it.id}")
            age(1)
        }
        assertEquals(listOf(3, 2), listOf("recent", "kept").map { files(it) })
        assertEquals("abc", open(letters[0], library = "library 0"))
        assertEquals(emptyList(), copies.fitting(listOf(dated("new", 2024))))
        fetch(dated("new", 2024), "abc")
        assertEquals(letters, letters.filter { copies.has("library ${it.id}", it) })
        assertEquals(0, copies.size("nas"))
        put(letter, "far more than nine")
        assertEquals("far more than nine", open(letter))
    }

    @Test
    fun `the newest documents stay when not all of them fit`() = runBlocking {
        val letters = List(7) { dated("$it", 2010 + it) }
        letters.shuffled(Random(1)).forEach { fetch(it, "abc") }
        assertEquals(listOf("2", "3", "4", "5", "6"), here(letters))
        assertEquals(listOf("4"), copies.fitting(listOf(letters[1], letters[4])).map { it.id })
        assertEquals(emptyList(), copies.fitting(listOf(letters[6].copy(size = 10))))
        copies.copy("nas", letters[2], text("to"))
        fetch(dated("new", 2020), "abc")
        assertEquals(listOf("3", "4", "5", "6"), here(letters))
    }

    @Test
    fun `nothing is ever loaded twice`() = runBlocking {
        val random = Random(7)
        val sizes = List(60) { "$it" to random.nextInt(1, 9) }.toMap()
        val library = Contents(sizes.keys.map { dated(it, 1950 + random.nextInt(80)).copy(size = 0) })
        val copies = Copies(folder, limit = 80, recentLimit = 20) { free }
        suspend fun load(contents: Contents) = load(contents, copies) { sizes[it] ?: 5 }
        val loaded = load(library)
        assertEquals(loaded.distinct(), loaded)
        assertEquals(emptyList(), load(library))
        assertEquals(emptyList(), load(library.copy(documents = library.documents.map { it.paid() })))
        assertTrue(copies.size("nas") in 80..88)
        val dates = library.documents.associate { it.id to it.date }
        val left = library.documents.map { it.id } - loaded.toSet()
        assertTrue(left.maxOf { dates.getValue(it) } <= loaded.minOf { dates.getValue(it) })
        val news = List(9) { dated("new $it", 2040 + it).copy(size = 0) }
        assertEquals(news.map { it.id }.reversed(), load(library.copy(documents = library.documents + news)))
    }

    @Test
    fun `paid bills make room for everything else`() = runBlocking {
        val bills = List(6) { dated("bill $it", 2015 + it).paid() }
        val library = bills + dated("certificate", 1994)
        assertEquals(listOf("certificate", "bill 5", "bill 4", "bill 3", "bill 2"), load(Contents(library)))
        val letters = List(3) { dated("letter $it", 2023 + it) }
        val all = Contents(library + letters)
        assertEquals(listOf("letter 2", "letter 1", "letter 0"), load(all))
        assertEquals(listOf("bill 5", "certificate", "letter 0", "letter 1", "letter 2"), here(all.documents))
        assertEquals(emptyList(), load(all))
    }

    @Test
    fun `a phone that is almost full keeps what was opened last`() = runBlocking {
        val letters = List(3) { dated("$it", 2010 + it) }
        letters.forEach { fetch(it, "abc") }
        free = 1_500_000_000
        assertEquals(listOf(letters[2]), copies.fitting(listOf(dated("x", 2000), letters[2])))
        free = 1_000_000_000 - 3
        put(letter, "abc")
        assertEquals(listOf("1", "2", "a"), here(letters + letter))
        age(1)
        free = 499_000_000
        put(letter.copy(id = "b"), "abc")
        assertEquals(listOf("b"), here(letters + letter + letter.copy(id = "b")))
    }

    @Test
    fun `what the list or the settings no longer have goes`() = runBlocking {
        listOf("a", "b").forEach { put(letter.copy(id = it), "abc") }
        put(letter, "abc", library = "cloud")
        sort(letter, isLoaded = false)
        assertEquals("abc", open(letter.copy(id = "b")))
        sort(letter)
        assertEquals("abc" to null, open(letter) to open(letter.copy(id = "b")))
        fetch(letter.copy(id = "b"), "abc")
        File(folder, "recent/half").writeText("ab")
        copies.keepOnly(setOf("cloud"))
        assertEquals(listOf("cloud"), File(folder, "recent").list()?.toList())
        assertEquals(0, files("kept"))
        assertTrue(copies.copy("cloud", letter, text("to")))
        assertFalse(copies.copy("nas", letter, text("to")))
    }

    @Test
    fun `a library that isn't kept has only what was opened`() = runBlocking {
        val other = letter.copy(id = "b")
        fetch(letter, "abc")
        fetch(other, "abc")
        fetch(letter, "abc", library = "cloud")
        assertEquals("abc", open(letter))
        assertEquals(mapOf("a" to letter.stamp), sort(letter, other, isKept = false))
        assertEquals(3L to 3L, copies.size("nas") to copies.size("cloud"))
        fetch(letter.copy(size = 4), "four")
        assertEquals(listOf(1, 1), listOf("recent", "kept").map { files(it) })
    }

    @Test
    fun `loads outdated documents first and then the newest`() {
        val letters = listOf(dated("old", 1989), dated("new", 2026), dated("here", 2020), dated("changed", 1970))
        val contents = Contents(letters.map { it.copy(project = listOf("Reise", it.id)) })
        val here = mapOf("here" to letter.stamp, "changed" to "2-1000")
        assertEquals(listOf("changed", "new", "old"), contents.due(here).map { it.id })
        val elsewhere = contents.elsewhere(here)
        assertEquals(setOf("old", "new"), elsewhere.documents)
        assertEquals(setOf(listOf("Reise"), listOf("Reise", "old"), listOf("Reise", "new")), elsewhere.projects)
        assertEquals(Elsewhere(), contents.elsewhere(letters.associate { it.id to "" }))
    }
}
