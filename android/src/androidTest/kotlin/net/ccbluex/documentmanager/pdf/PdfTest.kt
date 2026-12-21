package net.ccbluex.documentmanager.pdf

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-5 */
@RunWith(AndroidJUnit4::class)
class PdfTest {
    @Test
    fun countsPagesAndSizesAsShown() = runBlocking {
        assertEquals(3, engine.pageCount(sample()))
        val upright = engine.pageSizes(sample(pages = 1)).single()
        val turned = engine.pageSizes(sample(pages = 1, rotation = 90)).single()
        assertEquals(595f, upright.width, 1f)
        assertEquals(842f, upright.height, 1f)
        assertEquals(upright.width, turned.height, 0.01f)
        assertEquals(upright.height, turned.width, 0.01f)
    }

    @Test
    fun rendersPagesAtWidth() = runBlocking {
        val pdf = sample()
        val bitmap = engine.render(pdf, 1, 300)
        assertEquals(300, bitmap.width)
        assertEquals(424, bitmap.height, "A4 at 300 pixels wide")
        assertEquals(Color.WHITE, bitmap.getPixel(5, 5))
        val red = bitmap.getPixel((450f / 595 * 300).toInt(), ((842f - 730) / 842 * 424).toInt())
        assertTrue(Color.red(red) > 150 && Color.green(red) < 100, "the red box is drawn")
        assertEquals(3, engine.pages(pdf, 120).toList().size)
    }

    @Test
    fun rendersTurnedPagesUpright() = runBlocking {
        val bitmap = engine.render(sample(pages = 1, rotation = 90), 0, 400)
        assertTrue(bitmap.width > bitmap.height)
    }

    @Test
    fun readsTextOutlineAndAttachments() = runBlocking {
        val xml = "<rsm:CrossIndustryInvoice/>".toByteArray()
        val pdf = sample {
            addOutline()
            addAttachment("factur-x.xml", xml)
        }
        val text = engine.text(pdf)
        assertEquals(3, text.size)
        assertContains(text[1], "Page 2")
        assertEquals(
            listOf(OutlineItem("Invoice", 0, 0), OutlineItem("Items", 1, 1), OutlineItem("Terms", 2, 0)),
            engine.outline(pdf),
        )
        val attachments = engine.attachments(pdf)
        assertEquals(setOf("factur-x.xml"), attachments.keys)
        assertTrue(xml.contentEquals(attachments.getValue("factur-x.xml")))
    }

    @Test
    fun failsWithTypedExceptions() =
        runBlocking<Unit> {
            assertFailsWith<DamagedPdfException> { engine.pageCount("not a pdf at all".toByteArray()) }
            val locked = engine.protect(sample(), "secret")
            assertTrue(engine.needsPassword(locked))
            assertFalse(engine.needsPassword(sample()))
            assertFailsWith<LockedPdfException> { engine.pageCount(locked) }
            assertFailsWith<WrongPasswordException> { engine.unlock(locked, "wrong") }
        }
}
