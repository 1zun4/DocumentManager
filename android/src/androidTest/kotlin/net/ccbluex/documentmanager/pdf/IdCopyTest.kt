package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class IdCopyTest {
    private val front = Color.rgb(90, 140, 200)
    private val back = Color.rgb(120, 180, 110)

    private fun card(color: Int, width: Int = 1284, height: Int = 810): ByteArray =
        createBitmap(width, height).apply { Canvas(this).drawColor(color) }.jpeg()

    private fun picture(copy: ByteArray): Bitmap =
        open(copy) { document ->
            assertEquals(1, document.numberOfPages)
            assertTrue(document.getPage(0).annotations.isEmpty())
            val resources = document.getPage(0).resources
            (resources.getXObject(resources.xObjectNames.single()) as PDImageXObject).image
        }

    private fun isLike(color: Int, other: Int) =
        abs(Color.red(color) - Color.red(other)) < 12 &&
            abs(Color.green(color) - Color.green(other)) < 12 &&
            abs(Color.blue(color) - Color.blue(other)) < 12

    private fun Bitmap.find(color: Int): Rect {
        val rows = (0 until height).filter { isLike(this[width / 2 - 300, it], color) }
        val middle = rows.first() + 25
        val columns = (0 until width).filter { !isLike(this[it, middle], Color.WHITE) }
        return Rect(columns.first(), rows.first(), columns.last() + 1, rows.last() + 1)
    }

    private fun millimeters(pixels: Int) = pixels * 25.4f / 300

    @Test
    fun bothSidesHaveTheSizeOfACard() = runBlocking {
        val scan = engine.fromImages(listOf(card(front), card(back)))
        val copy = engine.idCopy(listOf(scan), IdSize.CARD, "COPY", "for the flat in Musterstraße 1 · 23 Dec 2026")
        File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "id-copy.pdf").writeBytes(copy)
        val size = engine.pageSizes(copy).single()
        assertEquals(595.28f, size.width, 0.1f)
        assertEquals(841.89f, size.height, 0.1f)
        val sheet = picture(copy)
        val sides = listOf(front, back).map { sheet.find(it) }
        sides.forEach { side ->
            assertEquals(85.6f, millimeters(side.width()), 0.4f)
            assertEquals(54f, millimeters(side.height()), 0.8f)
        }
        assertTrue(sides[0].bottom < sides[1].top)
        assertEquals(sides[0].left, sides[1].left)
    }

    @Test
    fun theMarkCrossesBothSides() = runBlocking {
        val scan = engine.fromImages(listOf(card(front), card(back)))
        val sheet = picture(engine.idCopy(listOf(scan), IdSize.CARD, "COPY", "for the flat"))
        listOf(front, back).forEach { color ->
            val side = sheet.find(color)
            val columns = side.left until side.right step 4
            val marked = columns.count { x ->
                (side.top + 10 until side.bottom - 10 step 2).any { y -> !isLike(sheet[x, y], color) }
            }
            assertTrue(marked > columns.count() * 6 / 10, "$marked of ${columns.count()}")
        }
    }

    @Test
    fun twoDocumentsAndOtherSizesFitOnThePage() = runBlocking {
        val sides = listOf(card(front, 1250, 880), card(back, 1250, 880)).map { engine.fromImages(listOf(it)) }
        val passport = picture(engine.idCopy(sides, IdSize.PASSPORT, "COPY", "for the flat"))
        assertEquals(125f, millimeters(passport.find(front).width()), 0.4f)
        val page = picture(engine.idCopy(sides, IdSize.PAGE, "COPY", "for the flat"))
        assertTrue(page.find(front).bottom < page.find(back).top)
        assertTrue(page.find(back).bottom < page.height - 100)
        val single = picture(engine.idCopy(sides.take(1), IdSize.PASSPORT, "COPY", ""))
        assertEquals(88f, millimeters(single.find(front).height()), 0.8f)
    }
}
