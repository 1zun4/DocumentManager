package net.ccbluex.documentmanager.pdf

import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-5 */
@RunWith(AndroidJUnit4::class)
class TextTest {
    private val words = listOf("INVOICE 2026-117", "Total amount 123.45 EUR", "Thank you for your order")

    @Test
    fun recognizesScannedPages() = runBlocking {
        val scanned = engine.append(sample(pages = 1), listOf(ScannedPage(scan(words).jpeg())))
        val text = engine.text(scanned, recognize = true)
        assertContains(text[0], "Page 1")
        assertContains(text[1], "INVOICE")
        assertContains(text[1], "123.45")
    }

    @Test
    fun readsAFileInPortions() = runBlocking {
        val file = File.createTempFile("scan", ".pdf", engine.context.cacheDir)
        file.writeBytes(engine.append(sample(pages = 1), List(3) { ScannedPage(scan(words).jpeg()) }))
        assertEquals(listOf(false, true, true, true), engine.typed(file).pages.map { it.text.isScanned })
        val now = TimeSource.Monotonic.markNow()
        assertEquals(1, engine.recognize(file, listOf(1, 2, 3), now) { "text" }.size)
        assertEquals(3, engine.recognize(file, listOf(1, 2, 3), now + 1.minutes) { "text" }.size)
        file.delete()
        Unit
    }

    @Test
    fun keepsTheRowsOfATypedLetter() = runBlocking {
        val file = File.createTempFile("bill", ".pdf", engine.context.cacheDir)
        val rows = listOf("Gesamtbetrag" to "119,00 EUR", "Bitte zahlen Sie" to "bis 03.01.2027")
        file.writeBytes(sample(pages = 1) { rows.forEachIndexed { at, (left, right) -> addRow(at, left, right) } })
        val layout = engine.typed(file).pages.single().layout
        assertContains(layout, "Gesamtbetrag   119,00 EUR")
        assertContains(layout, "Bitte zahlen Sie   bis 03.01.2027")
        file.delete()
        Unit
    }

    private fun PDDocument.addRow(index: Int, left: String, right: String) =
        listOf(right to 400f, left to 72f).forEach { (text, x) ->
            PDPageContentStream(this, getPage(0), AppendMode.APPEND, true, true).use { content ->
                content.beginText()
                content.setFont(PDType1Font.HELVETICA, 12f)
                content.newLineAtOffset(x, 600f - index * 20f)
                content.showText(text)
                content.endText()
            }
        }

    @Test
    fun makesScansSearchable() = runBlocking {
        assertNull(engine.searchable(sample()))
        val scanned = engine.append(null, listOf(ScannedPage(scan(words).jpeg())))
        val searchable = assertNotNull(engine.searchable(scanned))
        val text = engine.text(searchable).single()
        assertContains(text, "Thank you for your order")
    }

    @Test
    fun writesRecognizedTextBehindThePage() = runBlocking {
        val scanned = engine.append(null, listOf(ScannedPage(scan(words).jpeg())))
        val line = TextLine("Rechnung für März", Rect(100, 160, 640, 215))
        val searchable = engine.withText(scanned, mapOf(0 to Recognition(1240, listOf(line))))
        assertContains(engine.text(searchable).single(), "Rechnung für März")
        assertTrue(searchable.size - scanned.size in 1..60_000)
    }

    @Test
    fun comparesVersions() = runBlocking {
        val before = engine.append(null, listOf(ScannedPage(scan(words).jpeg())))
        val after =
            engine.append(
                null,
                listOf(ScannedPage(scan(words.take(1) + "Total amount 150.00 EUR" + words.drop(2)).jpeg())),
            )
        val changes = engine.compare(before, after)
        assertEquals(1, changes.size)
        assertEquals(listOf("Total amount 123.45 EUR"), changes[0].removed)
        assertEquals(listOf("Total amount 150.00 EUR"), changes[0].added)
        assertTrue(engine.compare(sample(), sample()).isEmpty())
    }

    @Test
    fun diffsLines() {
        val old = lines(listOf("a\nb\nc", "d\ne"))
        val new = lines(listOf("a\nB\nc", "d\ne\nf"))
        assertEquals(listOf(Change(0, listOf("b"), listOf("B")), Change(1, emptyList(), listOf("f"))), diff(old, new))
    }
}
