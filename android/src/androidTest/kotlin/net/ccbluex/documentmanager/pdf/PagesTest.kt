package net.ccbluex.documentmanager.pdf

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-5 */
@RunWith(AndroidJUnit4::class)
class PagesTest {
    @Test
    fun arrangesTurnsAndRemovesPages() = runBlocking {
        val result = engine.arrange(sample(), listOf(Page(2, rotation = 90), Page(0)))
        open(result) { document ->
            assertEquals(2, document.numberOfPages)
            assertEquals(90, document.getPage(0).rotation)
            assertEquals(0, document.getPage(1).rotation)
        }
        val text = engine.text(result)
        assertContains(text[0].squeezed(), "Page3")
        assertContains(text[1], "Page 1")
    }

    @Test
    fun splitsIntoRanges() = runBlocking {
        val parts = engine.split(sample(pages = 5), listOf(0..1, 2..2, 3..4))
        assertEquals(listOf(2, 1, 2), parts.map { engine.pageCount(it) })
        assertContains(engine.text(parts[2])[0], "Page 4")
    }

    @Test
    fun mergesDocuments() = runBlocking {
        val merged = engine.merge(listOf(sample(pages = 2), sample(pages = 3)))
        assertEquals(5, engine.pageCount(merged))
    }

    @Test
    fun cropsTheShownArea() = runBlocking {
        val upright = engine.crop(sample(pages = 2), RectF(0f, 0f, 0.5f, 0.25f), setOf(0))
        open(upright) { document ->
            val box = document.getPage(0).cropBox
            assertEquals(297.6f, box.width, 0.5f)
            assertEquals(210.5f, box.height, 0.5f)
            assertEquals(631.4f, box.lowerLeftY, 0.5f)
            assertEquals(842f, document.getPage(1).cropBox.height, 1f)
        }
        val turned = engine.crop(sample(pages = 1, rotation = 90), RectF(0f, 0f, 0.5f, 1f))
        open(turned) { document ->
            val box = document.getPage(0).cropBox
            assertEquals(595f, box.width, 1f)
            assertEquals(421f, box.height, 1f)
            assertEquals(0f, box.lowerLeftY, 1f)
        }
    }

    @Test
    fun resizesWithoutRasterising() = runBlocking {
        val result = engine.resize(sample(pages = 2, rotation = 90), Paper.A5)
        open(result) { document ->
            val page = document.getPage(0)
            assertEquals(0, page.rotation)
            assertEquals(Paper.A5.height, page.mediaBox.width, 0.5f)
            assertEquals(Paper.A5.width, page.mediaBox.height, 0.5f)
            val names = page.resources.xObjectNames.toList()
            assertEquals(1, names.size)
            assertTrue(page.resources.getXObject(names.single()).cosObject.getCOSName(COSName.SUBTYPE) == COSName.FORM)
            assertContains(PDFTextStripper().getText(document).squeezed(), "Page1")
        }
    }

    @Test
    fun makesContactSheets() = runBlocking {
        val sheet =
            engine.contactSheet(listOf(sample(), sample(pages = 2)), columns = 3) { document, page ->
                "Doc ${document + 1} p${page + 1}"
            }
        assertEquals(1, engine.pageCount(sheet))
        val text = engine.text(sheet).single()
        assertContains(text, "Doc 2 p2")
        assertContains(text, "Page 3")
    }

    @Test
    fun appendsScansWithHiddenText() = runBlocking {
        val jpeg = scan(listOf("Hello searchable world")).jpeg()
        val lines = listOf(TextLine("Hello searchable world", Rect(100, 160, 640, 215)))
        val appended = engine.append(sample(pages = 1), listOf(ScannedPage(jpeg, lines)))
        assertEquals(2, engine.pageCount(appended))
        assertContains(engine.text(appended)[1], "Hello searchable world")
        val fresh = engine.append(null, listOf(ScannedPage(jpeg)))
        assertEquals(1, engine.pageCount(fresh))
        assertEquals(842f, engine.pageSizes(fresh).single().height, 1f)
    }

    @Test
    fun makesPdfsFromPictures() = runBlocking {
        val pictures = listOf(picture().jpeg(), picture(600, 900, Color.GREEN).png())
        val fitted = engine.fromImages(pictures)
        assertEquals(2, engine.pageCount(fitted))
        val sizes = engine.pageSizes(fitted)
        assertEquals(842f, sizes[0].width, 1f)
        assertEquals(842f, sizes[1].height, 1f)
        val a4 = engine.fromImages(pictures, Paper.A4)
        assertEquals(Paper.A4.height, engine.pageSizes(a4)[0].width, 1f)
    }

    @Test
    fun turnsPagesIntoImages() = runBlocking {
        val images = engine.toImages(sample(pages = 2), dpi = 72, format = ImageFormat.PNG)
        assertEquals(2, images.size)
        val bitmap = BitmapFactory.decodeByteArray(images[0], 0, images[0].size)
        assertEquals(595, bitmap.width)
        val jpegs = engine.toImages(sample(pages = 1), dpi = 150, format = ImageFormat.JPEG)
        assertEquals(0xFF.toByte(), jpegs[0][0])
    }

    @Test
    fun makesDarkCopies() = runBlocking {
        val dark = engine.darkCopy(sample(pages = 2))
        assertEquals(2, engine.pageCount(dark))
        val corner = engine.render(dark, 0, 200).getPixel(3, 3)
        assertTrue(Color.red(corner) < 40 && Color.green(corner) < 40 && Color.blue(corner) < 40)
    }
}
