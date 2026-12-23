package net.ccbluex.documentmanager.archive

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir

/** @agent claude-opus-5-6 */
class CopiesTest {
    @TempDir lateinit var folder: File
    @TempDir lateinit var scratch: File
    private var free = Long.MAX_VALUE / 2
    private val copies by lazy { Copies(File(folder, "recent"), limit = 10) { free } }
    private val letter = Document("a", "Brief.pdf", size = 3, modified = 1000)
    private val listed = Document("7", "scan.pdf", modified = 1000)

    private fun text(name: String): File = File(scratch, name)

    private suspend fun put(document: Document, text: String, library: String = "nas") =
        copies.put(library, document, text("from").apply { writeText(text) })

    private suspend fun open(document: Document, library: String = "nas"): String? {
        val to = text("to").apply { delete() }
        return if (copies.open(library, document, to)) to.readText() else null
    }

    private suspend fun older(document: Document): String? {
        val to = text("to").apply { delete() }
        return if (copies.openOlder("nas", document, to)) to.readText() else null
    }

    private fun age(minutes: Int) =
        folder.walk().filter { it.isFile }.forEach { it.setLastModified(it.lastModified() - minutes * 60_000L) }

    private fun files(): Int = folder.walk().count { it.isFile }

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
        copies.follow("nas", Contents(listOf(letter.copy(modified = 1500))))
        assertEquals("one", open(letter.copy(modified = 1500)))
        assertEquals(null, open(letter.copy(modified = 2000)))
        assertEquals(listed, listed.undated())
    }

    @Test
    fun `the copy that wasn't opened for the longest time goes first`() = runBlocking {
        val letters = List(4) { letter.copy(id = "$it") }
        letters.take(3).forEach {
            put(it, "abc", library = "library ${it.id}")
            age(1)
        }
        assertEquals("abc", open(letters[0], library = "library 0"))
        age(1)
        put(letters[3], "abc", library = "library 3")
        val left = letters.filter { open(it, library = "library ${it.id}") != null }
        assertEquals(listOf("0", "2", "3"), left.map { it.id })
        put(letters[3], "more than ten")
        assertEquals(3, files())
    }

    @Test
    fun `a phone that is almost full keeps only the last one`() = runBlocking {
        put(letter, "abc")
        age(1)
        free = 500L * 1024 * 1024 - 1
        put(letter.copy(id = "b"), "abc")
        assertEquals(null to "abc", open(letter) to open(letter.copy(id = "b")))
    }

    @Test
    fun `what the list or the settings no longer have goes`() = runBlocking {
        listOf("a", "b").forEach { put(letter.copy(id = it), "abc") }
        put(letter, "abc", library = "cloud")
        copies.follow("nas", Contents(listOf(letter)))
        assertEquals("abc" to null, open(letter) to open(letter.copy(id = "b")))
        File(folder, "recent/half").writeText("ab")
        copies.keepOnly(setOf("cloud"))
        assertEquals(listOf("cloud"), File(folder, "recent").list()?.toList())
        assertTrue(copies.open("cloud", letter, text("to")))
        assertFalse(copies.open("nas", letter, text("to")))
    }
}
