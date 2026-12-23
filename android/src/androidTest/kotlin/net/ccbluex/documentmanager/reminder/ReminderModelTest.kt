package net.ccbluex.documentmanager.reminder

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Directory
import net.ccbluex.documentmanager.archive.FolderArchive
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class ReminderModelTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val id = UUID.randomUUID().toString()
    private val folder = File(app.cacheDir, "test-$id").apply { mkdirs() }
    private val library = Library(id, "Haushalt", Location.WebDav("http://localhost:1/", "", ""))
    private val reminder = Reminder(LocalDate.now().plusDays(3), "Abschnitt ausfüllen")

    @Before
    fun setUp() = runBlocking {
        app.settings.updateData { it.copy(libraries = it.libraries + library) }
        Unit
    }

    @After
    fun tearDown() = runBlocking {
        app.remove(library)
        folder.deleteRecursively()
        Unit
    }

    @Test
    fun aFinishedReminderCanComeBack() = runBlocking {
        val shelf = app.shelves().first { it.library.id == id }
        shelf.connect(library, FolderArchive(Directory(folder.toPath())))
        val pdf = File(app.cacheDir, "$id.pdf").apply { writeText("a") }
        val document = shelf.save(emptyList(), Details("Schwimmen", reminder = reminder), pdf, id)
        pdf.delete()
        val model = ReminderModel(app, id)

        model.finish(document)
        withTimeout(10_000) { while (model.message == null) delay(20) }
        assertNull(assertNotNull(shelf.document(document.id)).details.reminder)

        model.message?.action?.invoke()
        withTimeout(10_000) { shelf.contents.first { it?.document(document.id)?.details?.reminder != null } }
        assertEquals(reminder, FolderArchive(Directory(folder.toPath())).load().documents.single().details.reminder)
    }
}
