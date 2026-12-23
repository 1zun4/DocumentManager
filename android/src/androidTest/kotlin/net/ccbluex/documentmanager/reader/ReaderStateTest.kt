package net.ccbluex.documentmanager.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.os.PowerManager
import android.os.SystemClock
import android.view.MotionEvent
import androidx.lifecycle.ViewModelStore
import androidx.pdf.PdfPoint
import androidx.pdf.view.PdfView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.DocumentChangedException
import net.ccbluex.documentmanager.archive.isSame
import net.ccbluex.documentmanager.pdf.jpeg
import net.ccbluex.documentmanager.pdf.open
import net.ccbluex.documentmanager.pdf.sample
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class ReaderStateTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val stored = File(app.cacheDir, "stored-${UUID.randomUUID()}.pdf")
    private val store = ViewModelStore()
    private val state = ReaderState(app, "test").also { store.put("reader", it) }
    private var handOver: suspend (File, File, Boolean) -> Unit = { edited, basis, canUndo ->
        assertTrue(basis.isSame(stored))
        assertTrue(canUndo)
        edited.copyTo(stored, overwrite = true)
    }

    @After
    fun tearDown() = runBlocking {
        withContext(Dispatchers.Main) { store.clear() }
        stored.delete()
        Unit
    }

    private suspend fun show(version: Int) =
        withContext(Dispatchers.Main) {
            state.open(version, { stored.copyTo(it, overwrite = true) }) { file, basis, canUndo ->
                handOver(file, basis, canUndo)
            }
        }

    private suspend fun note(text: String) =
        withContext(Dispatchers.Main) { state.saveNote(PdfPoint(0, 100f, 100f), null, text) }

    private suspend fun await(condition: () -> Boolean) =
        withTimeout(60_000) { while (!withContext(Dispatchers.Main) { condition() }) delay(50) }

    private fun notes(): List<String> = open(stored.readBytes()) { document -> document.stickyNotes().map { it.text } }

    @Test
    fun aNoteIsHandedOverAfterTheScreenIsGone() = runBlocking {
        stored.writeBytes(sample())
        show(1)
        await { state.document != null }
        withContext(Dispatchers.Main) {
            state.saveNote(PdfPoint(0, 100f, 100f), null, "Call them")
            store.clear()
        }
        withTimeout(20_000) { while (notes().isEmpty()) delay(100) }
        assertEquals(listOf("Call them"), notes())
    }

    @Test
    fun fiveNotesInARowAllArrive() = runBlocking {
        stored.writeBytes(sample())
        show(1)
        await { state.document != null }
        repeat(5) { note("Note $it") }
        await { state.notes.size == 5 }
        assertEquals(List(5) { "Note $it" }, notes())
    }

    @Test
    fun marksADocumentThatForbidsChanges() = runBlocking {
        val policy = StandardProtectionPolicy("owner", "", AccessPermission().apply { setCanModify(false) })
        stored.writeBytes(sample { protect(policy) })
        show(1)
        await { state.document != null }
        note("Checked")
        await { state.notes.size == 1 }
        assertNull(state.notice)
        assertEquals(listOf("Checked"), notes())
    }

    @Test
    fun showsAndChangesTheNewFileAfterItWasReplaced() = runBlocking {
        stored.writeBytes(sample(pages = 3))
        show(1)
        await { state.pageCount == 3 }
        withContext(Dispatchers.Main) { state.goTo(2) }
        stored.writeBytes(sample(pages = 2))
        show(2)
        await { state.pageCount == 2 }
        note("On the new one")
        await { state.notes.size == 1 }
        assertEquals(2, open(stored.readBytes()) { it.numberOfPages })
    }

    @Test
    fun aNewFileAppearsAfterTheOldOneWasDragged() = runBlocking {
        assumeTrue(app.getSystemService(PowerManager::class.java).isInteractive)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var loads = 0
            val shown = CompletableDeferred<PdfView>()
            scenario.onActivity { activity ->
                val view = PdfView(activity)
                activity.setContentView(view)
                view.addOnFirstContentLoadListener(
                    object : PdfView.OnFirstContentLoadListener {
                        override fun onFirstContentLoad() {
                            loads++
                        }
                    }
                )
                state.attach(view)
                shown.complete(view)
            }
            stored.writeBytes(sample(pages = 1))
            show(1)
            await { loads == 1 }
            withContext(Dispatchers.Main) { shown.await().drag() }
            stored.writeBytes(sample(pages = 1, rotation = 90))
            show(2)
            await { loads == 2 }
        }
    }

    private fun PdfView.drag() {
        val start = SystemClock.uptimeMillis()
        fun touch(action: Int, after: Long, y: Float) {
            val event = MotionEvent.obtain(start, start + after, action, width / 2f, y, 0)
            dispatchTouchEvent(event)
            event.recycle()
        }
        touch(MotionEvent.ACTION_DOWN, 0, 900f)
        repeat(10) { touch(MotionEvent.ACTION_MOVE, 50L * (it + 1), 880f - 20 * it) }
        repeat(6) { touch(MotionEvent.ACTION_MOVE, 550L + 50 * it, 700f) }
        touch(MotionEvent.ACTION_UP, 850, 700f)
    }

    @Test
    fun keepsWhatIsOnScreenWhenTheFileIsTheSame() = runBlocking {
        stored.writeBytes(sample())
        show(1)
        await { state.document != null }
        val document = state.document
        show(2)
        delay(1_000)
        assertTrue(document === state.document)
    }

    @Test
    fun saysWhenAChangeWasNotTaken() = runBlocking {
        stored.writeBytes(sample())
        show(1)
        await { state.document != null }
        handOver = { _, _, _ -> throw IOException("No space left") }
        note("Lost")
        await { state.notice != null }
        assertEquals(R.string.reader_edit_failed, state.notice)
        assertEquals(emptyList(), state.notes)
        withContext(Dispatchers.Main) { state.notice = null }
        handOver = { _, _, _ -> throw DocumentChangedException("a.pdf") }
        note("Too late")
        await { state.notice != null }
        assertEquals(R.string.reader_changed, state.notice)
        assertEquals(emptyList(), notes())
    }

    @Test
    fun triesAgainWhenTheFileCouldNotBeFetched() = runBlocking {
        var isDown = true
        stored.writeBytes(sample())
        withContext(Dispatchers.Main) {
            state.open(1, { if (isDown) throw IOException("Nobody answers") else stored.copyTo(it, true) }, handOver)
        }
        await { state.problem != null }
        assertTrue(state.isUnreachable)
        isDown = false
        withContext(Dispatchers.Main) { state.reload() }
        await { state.document != null }
        assertFalse(state.isUnreachable)
    }

    @Test
    fun opensAndMarksAScanOfAHundredMegabytes() = runBlocking {
        write(100)
        assertTrue(stored.length() > 100L shl 20)
        show(1)
        await { state.document != null }
        note("Huge")
        await { state.notes.size == 1 || state.notice != null }
        assertNull(state.notice)
        val settings = MemoryUsageSetting.setupTempFileOnly().setTempDir(app.cacheDir)
        val note = PDDocument.load(stored, settings).use { it.stickyNotes().singleOrNull() }
        assertEquals("Huge", assertNotNull(note).text)
    }

    private fun write(megabytes: Int) {
        val pixels = IntArray(1200 * 1600)
        var size = 0L
        PDDocument(MemoryUsageSetting.setupTempFileOnly().setTempDir(app.cacheDir)).use { document ->
            while (size <= megabytes.toLong() shl 20) {
                pixels.indices.forEach { pixels[it] = Color.BLACK or Random.nextInt(0xFFFFFF) }
                val picture = Bitmap.createBitmap(pixels, 1200, 1600, Bitmap.Config.ARGB_8888).jpeg()
                size += picture.size
                val image = JPEGFactory.createFromStream(document, ByteArrayInputStream(picture))
                val page = PDPage(PDRectangle.A4).also(document::addPage)
                PDPageContentStream(document, page).use { it.drawImage(image, 0f, 0f, 595f, 842f) }
            }
            document.save(stored)
        }
    }
}
