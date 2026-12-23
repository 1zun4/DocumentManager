package net.ccbluex.documentmanager.review

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Directory
import net.ccbluex.documentmanager.archive.FolderArchive
import net.ccbluex.documentmanager.archive.Pending
import net.ccbluex.documentmanager.pdf.ScannedPage
import net.ccbluex.documentmanager.pdf.append
import net.ccbluex.documentmanager.pdf.protect
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class ReviewModelTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val scratch = File(app.cacheDir, "test-${UUID.randomUUID()}").apply { mkdirs() }
    private val ids = mutableListOf<String>()
    private var store = ViewModelStore()

    @After
    fun tearDown() {
        store.clear()
        ids.forEach(app.reviews::remove)
        scratch.deleteRecursively()
    }

    private fun letter(text: String): File {
        val page = createBitmap(1240, 1754)
        val canvas = Canvas(page)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 44f }
        repeat(12) { canvas.drawText("$text Zeile ${it + 1}", 100f, 200f + it * 90, paint) }
        val file = File(scratch, "${UUID.randomUUID()}.jpg")
        file.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return file
    }

    private fun photo(text: String): File {
        val table = createBitmap(1500, 2000)
        val canvas = Canvas(table)
        canvas.drawColor(Color.rgb(90, 70, 55))
        canvas.rotate(8f, 750f, 1000f)
        val letter = BitmapFactory.decodeFile(letter(text).path)
        canvas.drawBitmap(letter, null, RectF(225f, 257f, 1275f, 1742f), Paint(Paint.FILTER_BITMAP_FLAG))
        val file = File(scratch, "${UUID.randomUUID()}.jpg")
        file.outputStream().use { table.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return file
    }

    private fun size(picture: File): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(picture.path, bounds)
        return bounds.outWidth to bounds.outHeight
    }

    private fun started(vararg arrivals: Arrival): String =
        app.reviews.start(Review(arrivals = arrivals.toList())).also { ids += it }

    private suspend fun opened(id: String): ReviewModel =
        withContext(Dispatchers.Main) {
            store.clear()
            store = ViewModelStore()
            val review = assertNotNull(app.reviews.find(id))
            val factory = viewModelFactory { initializer { ReviewModel(app, id, review) } }
            ViewModelProvider(store, factory)[ReviewModel::class.java]
        }

    private suspend fun ready(model: ReviewModel) =
        withTimeout(60_000) {
            delay(100)
            while (model.stage != Stage.READY) delay(50)
        }

    @Test
    fun straightensPhotosAndPutsThemBack() = runBlocking {
        val model = opened(started(Arrival(photo("Strom").path), Arrival(photo("Gas").path, isPage = true)))
        ready(model)
        withContext(Dispatchers.Main) {
            model.merge()
            model.update(0) { it.copy(title = "Mein Strom") }
        }
        assertEquals(1, model.straightened.size)
        val (width, height) = size(model.file(0))
        assertTrue(width in 1040..1070 && height in 1475..1505, "$width x $height")
        assertEquals(1500 to 2000, size(model.file(1)))

        withContext(Dispatchers.Main) { model.unstraighten() }
        ready(model)
        assertEquals(1500 to 2000, size(model.file(0)))
        assertTrue(model.straightened.isEmpty())
        assertEquals("Mein Strom", model.items.single().title)
        assertEquals(listOf(0, 1), model.items.single().pages)
    }

    @Test
    fun goesOnWhereItWasLeft() = runBlocking {
        val pages = listOf("Strom", "Gas", "Wasser").map { Arrival(letter(it).path, isPage = true) }
        val id = started(*pages.toTypedArray())
        val first = opened(id)
        ready(first)
        withContext(Dispatchers.Main) {
            first.merge()
            first.splitAt(0, 1)
            first.splitAt(1, 1)
            first.update(0) { it.copy(title = "Mein Strom") }
        }
        ready(first)
        delay(1_000)
        val left = first.items
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), left.map { it.pages })

        val again = opened(id)
        assertEquals(left, again.items)
        ready(again)
        assertEquals(left, again.items)
        assertEquals("Mein Strom", again.items.first().title)
        assertTrue(pages.none { File(it.file).exists() })
        assertTrue((0..2).all { again.file(it).exists() })
    }

    @Test
    fun aScanAddedWhileReadingIsNotForgotten() = runBlocking {
        val id = started(Arrival(letter("Strom").path, isPage = true))
        val first = opened(id)
        withContext(Dispatchers.Main) { first.add(listOf(letter("Gas").path)) }
        val again = opened(id)
        ready(again)
        assertEquals(setOf(0, 1), again.items.flatMap { it.pages }.toSet())
    }

    @Test
    fun leavingWhileAFileIsReadKeepsTheFile() = runBlocking {
        val scan = ScannedPage(letter("Strom").readBytes())
        val pdf = File(scratch, "Vertrag.pdf").apply { writeBytes(app.pdf.append(null, List(8) { scan })) }
        val id = started(Arrival(pdf.path))
        repeat(6) {
            opened(id)
            delay(150L * it)
        }
        val again = opened(id)
        ready(again)
        assertEquals(emptyList(), again.unread)
        assertEquals(listOf((0..7).toList()), again.items.map { it.pages })
        assertEquals(8, File(app.reviews.folder(id), Reviews.PAGES).list()?.size)
    }

    private suspend fun library(name: String, vararg projects: String): Library {
        val folder = File(scratch, name).apply { mkdirs() }
        val library = Library("test-${UUID.randomUUID()}", name, Location.WebDav("http://localhost:1", "", ""))
        app.settings.updateData { it.copy(libraries = it.libraries + library) }
        val shelf = app.shelves().first { it.library.id == library.id }
        shelf.connect(library, FolderArchive(Directory(folder.toPath())))
        val pdf = File(scratch, "a.pdf").apply { writeText("a") }
        projects.forEach { project ->
            val bill = Details("Stromrechnung", correspondent = "Stadtwerke Musterstadt", type = "Rechnung")
            shelf.save(listOf(project), bill, pdf, UUID.randomUUID().toString())
        }
        app.shelves.first { shelves -> shelves.any { it.library.id == library.id } }
        return library
    }

    @Test
    fun looksAgainInAnotherLibraryAndLeavesWhatWasTyped() = runBlocking {
        val libraries = listOf(library("Leer"), library("Haushalt", "Wohnung"))
        try {
            val scan = Arrival(letter("Stadtwerke Musterstadt Stromrechnung").path, isPage = true)
            val id = app.reviews.start(Review(libraries[0].id, arrivals = listOf(scan))).also { ids += it }
            val model = opened(id)
            ready(model)
            assertEquals(null, model.items.single().project)
            withContext(Dispatchers.Main) {
                model.update(0) { it.copy(title = "Mein Strom") }
                model.choose(libraries[1].id)
            }
            withTimeout(20_000) { while (model.items.single().project == null) delay(50) }
            assertEquals(listOf("Wohnung"), model.items.single().project)
            assertEquals("Mein Strom", model.items.single().title)
        } finally {
            libraries.forEach { app.remove(it) }
        }
    }

    private suspend fun savedAgain(pending: Pending, edit: (ReviewModel) -> Unit): Pending {
        val pdf = File(scratch, "${UUID.randomUUID()}.pdf")
        File(pending.pdf).copyTo(pdf)
        val id = app.reviews.start(Review.of(pending.copy(pdf = pdf.path))).also { ids += it }
        val model = opened(id)
        ready(model)
        withContext(Dispatchers.Main) {
            edit(model)
            model.save {}
        }
        val saved =
            withTimeout(20_000) {
                app.outbox.items.mapNotNull { items -> items.find { it.library == pending.library } }.first()
            }
        withTimeout(20_000) { app.reviews.unfinished.first { id !in it } }
        app.outbox.discard(saved.key)
        return saved
    }

    @Test
    fun aDocumentWithOtherPagesIsAnotherDocument() = runBlocking {
        val pages = listOf("Strom", "Gas").map { ScannedPage(letter(it).readBytes()) }
        val pdf = File(scratch, "Vertrag.pdf").apply { writeBytes(app.pdf.append(null, pages)) }
        val nowhere = Library("test-${UUID.randomUUID()}", "Test", Location.WebDav("http://localhost:1", "", ""))
        val first = Pending(UUID.randomUUID().toString(), nowhere.id, emptyList(), Details("Vertrag"), pdf.path)
        app.settings.updateData { it.copy(libraries = it.libraries + nowhere) }
        try {
            val renamed = savedAgain(first) { model -> model.update(0) { it.copy(title = "Mietvertrag") } }
            assertEquals(first.key to "Mietvertrag", renamed.key to renamed.details.title)
            assertTrue(renamed.wasSent)
            val shorter = savedAgain(first) { it.remove(0, 1) }
            assertNotEquals(first.key, shorter.key)
            assertFalse(shorter.wasSent)
        } finally {
            app.remove(nowhere)
        }
    }

    @Test
    fun keepsTheRestWhenFilesAreDamagedHalfWrittenOrLocked() = runBlocking {
        val pdf = app.pdf.append(null, listOf(ScannedPage(letter("Strom").readBytes())))
        val open = File(scratch, "Strom.pdf").apply { writeBytes(pdf) }
        val locked = File(scratch, "Lohn.pdf").apply { writeBytes(app.pdf.protect(pdf, "secret")) }
        val damaged = File(scratch, "Kaputt.pdf").apply { writeText("%PDF-1.4 nothing") }
        val whole = letter("Gas").readBytes()
        val half = File(scratch, "photo.jpg").apply { writeBytes(whole.copyOf(whole.size / 2)) }
        val id = started(Arrival(damaged.path), Arrival(half.path), Arrival(locked.path), Arrival(open.path))
        ready(opened(id))

        val again = opened(id)
        ready(again)
        assertEquals(listOf("Kaputt.pdf", "photo.jpg"), again.unread)
        assertEquals("Lohn.pdf", again.locked)
        assertEquals(1, again.items.size)
        withContext(Dispatchers.Main) { again.open("wrong", remember = false) }
        ready(again)
        assertTrue(again.isWrongPassword)
        withContext(Dispatchers.Main) { again.open("secret", remember = false) }
        ready(again)
        assertEquals(null, again.locked)
        assertEquals(2, again.items.size)
    }
}
