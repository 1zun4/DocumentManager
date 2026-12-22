package net.ccbluex.documentmanager.review

import java.io.File
import java.time.LocalDate
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.edit.Transfer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** @agent claude-opus-5-6 */
class ReviewsTest {
    @TempDir lateinit var phone: File

    private val filesDir: File
        get() = File(phone, "files").apply { mkdirs() }

    private val root: File
        get() = File(filesDir, "reviews")

    private val scopes = mutableListOf<CoroutineScope>()

    private fun started(vararg handedOver: String): Reviews {
        scopes.forEach { it.cancel() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scopes += scope
        return Reviews(filesDir, scope) { handedOver.toSet() }
    }

    @AfterEach fun stop() = scopes.forEach { it.cancel() }

    private fun picture(name: String): String =
        File(File(phone, "cache").apply { mkdirs() }, name).apply { writeText(name) }.path

    private suspend fun until(isDone: () -> Boolean) = withTimeout(10_000) { while (!isDone()) delay(10) }

    private fun stored(id: String): String = File(root, "$id/review.json").takeIf { it.exists() }?.readText().orEmpty()

    @Test
    fun `comes back with pages, splits and everything typed`() = runBlocking {
        val first = started()
        val id =
            first.start(Review("nas", arrivals = listOf("a", "b", "c").map { Arrival(picture(it), isPage = true) }))
        val files = assertNotNull(first.find(id)).arrivals.map { it.file }
        assertEquals(listOf("a", "b", "c"), files.map { File(first.folder(id), it).readText() })
        val bill =
            Item(
                pages = listOf(0),
                title = "Strom",
                project = listOf("Wohnung", "Strom"),
                created = LocalDate.of(2026, 12, 3),
                transfer = Transfer("Stadtwerke", "DE12 typo", amount = "54,", due = LocalDate.of(2027, 1, 15)),
                contact = Contact("Stadtwerke", "+49 30 1"),
                deadline = Reminder(LocalDate.of(2027, 1, 8), "Bis zum 15. Januar"),
            )
        val typed =
            Review(
                library = "phone",
                inbox = "nas",
                received = listOf("scan-1"),
                files = files,
                origins = mapOf(1 to Origin("x/brief.pdf", 0, isWhole = true)),
                sorted = 3,
                items = listOf(bill, Item(pages = listOf(2, 1), printed = listOf(2, 1))),
                suggested = listOf(bill),
                repeats = mapOf(2 to 1),
                cuts = listOf(Cut("pages/a.jpg", listOf("pages/b.jpg"))),
                unread = listOf("kaputt.pdf"),
                started = 5,
            )
        first.keep(id, typed)
        until { "Stadtwerke" in stored(id) }

        assertEquals(typed, started().find(id))
    }

    @Test
    fun `a new scan keeps the first one`() = runBlocking {
        val reviews = started()
        val ids = listOf("a", "b").map { reviews.start(Review(arrivals = listOf(Arrival(picture(it))))) }
        until { ids.all { stored(it).isNotEmpty() } }
        assertEquals(
            ids.toSet(),
            started().run {
                find(ids[0]).also { assertNotNull(it) }
                unfinished.value.keys
            },
        )
    }

    @Test
    fun `writes what was typed as soon as there is room again`() = runBlocking {
        val reviews = started()
        val id = reviews.start(Review(arrivals = listOf(Arrival(picture("a")))))
        until { stored(id).isNotEmpty() }
        val folder = reviews.folder(id)
        folder.setWritable(false)
        reviews.keep(id, Review(files = listOf("a"), items = listOf(Item(pages = listOf(0), title = "Strom"))))
        until { reviews.isFull.value }
        assertFalse("Strom" in stored(id))
        folder.setWritable(true)
        until { !reviews.isFull.value }
        assertTrue("Strom" in stored(id))
    }

    @Test
    fun `leaves nothing behind when it is thrown away, even when killed halfway`() = runBlocking {
        val reviews = started()
        val id = reviews.start(Review(arrivals = listOf(Arrival(picture("a")))))
        until { stored(id).isNotEmpty() }
        reviews.remove(id)
        reviews.keep(id, Review(files = listOf("late")))
        assertNull(reviews.find(id))
        until { root.list().isNullOrEmpty() }

        File(root, ".half").apply { mkdirs() }.let { File(it, "a.jpg").writeText("a") }
        started().find(id)
        until { root.list().isNullOrEmpty() }
    }

    @Test
    fun `a finished review does not come back`() = runBlocking {
        val reviews = started()
        val id = reviews.start(Review(arrivals = listOf(Arrival(picture("a")))))
        reviews.keep(id, Review(files = listOf("a"), sorted = 1))
        until { "sorted" in stored(id) }
        assertNull(started().find(id))
        until { root.list().isNullOrEmpty() }
    }

    @Test
    fun `a document that was handed over does not come back`() = runBlocking {
        val reviews = started()
        val id = reviews.start(Review(arrivals = listOf(Arrival(picture("a")))))
        val (sent, open) = listOf(0, 1).map { Item(pages = listOf(it), title = "Brief $it") }
        val review = Review(files = listOf("a", "b"), sorted = 2, items = listOf(sent, open), suggested = listOf(sent))
        reviews.keep(id, review)
        until { "Brief 1" in stored(id) }

        assertEquals(review.copy(items = listOf(open), suggested = emptyList()), started(sent.key).find(id))
        assertFalse("Brief 0" in stored(id))
        assertEquals(listOf(open), started().find(id)?.items)
        assertNull(started(open.key).find(id))
        until { root.list().isNullOrEmpty() }
    }

    @Test
    fun `finds scans that lost their review`() = runBlocking {
        val orphans = File(filesDir, "scans").apply { mkdirs() }
        listOf("2.jpg", "1.jpg").forEachIndexed { index, name ->
            File(orphans, name).apply { writeText(name) }.setLastModified(1_000_000L * (index + 1))
        }
        val reviews = started()
        val damaged = reviews.start(Review(arrivals = listOf(Arrival(picture("brief.pdf")))))
        until { stored(damaged).isNotEmpty() }
        val folder = reviews.folder(damaged)
        File(folder, "review.json").writeText("{ not json")
        File(folder, "pages").mkdirs()
        File(folder, "pages/rendered.jpg").writeText("again from the PDF")
        File(folder, "half.jpg.part").writeText("ha")

        val again = started()
        val found = assertNotNull(again.find(damaged))
        assertEquals(listOf("brief.pdf"), found.arrivals.map { File(it.file).name })
        val (id, review) = again.unfinished.value.entries.single { it.key != damaged }
        assertEquals(listOf("2.jpg", "1.jpg"), review.arrivals.map { it.file })
        assertContentEquals("2.jpg".toByteArray(), File(again.folder(id), "2.jpg").readBytes())
        assertFalse(orphans.exists())
        assertTrue(again.unfinished.value.values.none { it.isEmpty })
    }
}
