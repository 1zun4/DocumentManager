package net.ccbluex.documentmanager.pdf

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-5 */
@RunWith(AndroidJUnit4::class)
class ImagesTest {
    @Test
    fun compressesLargePictures() = runBlocking {
        val pdf = sample(pages = 1, image = picture(3000, 4000))
        val smaller = engine.compress(pdf, Compression.SMALLER)
        val smallest = engine.compress(pdf, Compression.SMALLEST)
        assertTrue(smaller.size < pdf.size / 2, "${pdf.size} to ${smaller.size}")
        assertTrue(smallest.size < smaller.size)
        open(smaller) { document ->
            val image = document.getPage(0).resources.let { it.getXObject(it.xObjectNames.single()) as PDImageXObject }
            assertEquals(1754, image.height)
        }
        assertTrue(engine.text(smallest)[0].contains("Page 1"))
    }

    @Test
    fun turnsColorsGray() = runBlocking {
        val gray = engine.grayscale(sample(pages = 1, image = picture(800, 600)))
        val bitmap = engine.render(gray, 0, 595)
        val red = bitmap.getPixel(450, 842 - 730)
        assertTrue(abs(Color.red(red) - Color.green(red)) < 8, "the red box is gray now")
        val photo = bitmap.getPixel(220, 842 - 420)
        assertTrue(abs(Color.red(photo) - Color.blue(photo)) < 12, "the picture is gray now")
        open(gray) { document ->
            val content = document.getPage(0).contents.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(content.contains(" rg"))
        }
    }

    @Test
    fun extractsPictures() = runBlocking {
        val images = engine.extractImages(sample(pages = 1, image = picture()))
        assertEquals(listOf("1.jpg"), images.keys.toList())
        val bitmap = images.getValue("1.jpg").let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertEquals(1200, bitmap.width)
        open(engine.grayscale(sample(pages = 1, image = picture()))) { document ->
            val image = document.getPage(0).resources.let { it.getXObject(it.xObjectNames.single()) }
            assertEquals(COSName.DCT_DECODE, image.cosObject.filters)
        }
    }
}
