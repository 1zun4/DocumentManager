package net.ccbluex.documentmanager.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Change
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Hold
import net.ccbluex.documentmanager.archive.Pending
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class SignInTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val library = library("http://localhost:1/", "old")
    private val other = library("http://localhost:2/", "new")
    private val contents = Contents(listOf(Document("a1", "Strom.pdf", details = Details("Strom"))))
    private val refused = Pending(id(), library.id, emptyList(), Details("Gas"), hold = Hold.REFUSED, error = "no")

    private fun id() = UUID.randomUUID().toString()

    private fun library(url: String, password: String) =
        Library("test-${id()}", "Haushalt", Location.WebDav(url, "me", password), inbox = "Eingang")

    private suspend fun shelf(id: String): Shelf? = app.shelves().firstOrNull { it.library.id == id }

    private suspend fun waiting(): Pending = app.outbox.items.first().single { it.key == refused.key }

    @Before
    fun setUp() = runBlocking {
        app.settings.updateData { it.copy(libraries = listOf(library) + it.libraries) }
        app.outbox.add(refused) { it.writeText("gas") }
        Unit
    }

    @After
    fun tearDown() = runBlocking {
        app.outbox.discard(refused.key)
        app.remove(library)
        app.remove(other)
    }

    @Test
    fun theLibraryStaysTheSameAndRefusedDocumentsGoOut() = runBlocking {
        val shelf = shelf(library.id)
        app.relocate(library.copy(name = "", location = other.location), contents)
        assertSame(shelf, shelf(library.id))
        assertEquals(library.copy(location = other.location), shelf?.library)
        assertEquals(contents, shelf?.contents?.value)
        assertNull(shelf?.problem?.value)
        assertNotEquals(Hold.REFUSED, waiting().hold)
        withTimeout(20_000) { app.outbox.items.first { items -> items.any { it.hold == Hold.CONNECTION } } }
        assertEquals(library.id, app.settings.data.first().libraries.first().id)
    }

    @Test
    fun aPlaceWithoutTheDocumentsIsAnotherLibrary() = runBlocking {
        app.outbox.add(refused.copy(change = Change("a1", 1))) { it.writeText("gas") }
        val list = File(app.filesDir, "libraries/${library.id}.json").apply { writeText("{}") }
        app.replace(library, other)
        assertEquals(library.copy(id = other.id, location = other.location), shelf(other.id)?.library)
        assertNull(shelf(library.id))
        assertEquals(other.id to null, waiting().library to waiting().change)
        withTimeout(20_000) { while (list.exists()) delay(50) }
        assertFalse(app.settings.data.first().libraries.any { it.id == library.id })
    }
}
