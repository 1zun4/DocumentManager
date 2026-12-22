package net.ccbluex.documentmanager.pdf

import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

    @Test
    fun zipsFiles() = runBlocking {
        val zip = engine.zip(mapOf("a.pdf" to sample(pages = 1), "b.txt" to "hi".toByteArray()))
        val names =
            ZipInputStream(ByteArrayInputStream(zip)).use { input ->
                generateSequence { input.nextEntry?.name }.toList()
            }
        assertEquals(listOf("a.pdf", "b.txt"), names)
    }
}
