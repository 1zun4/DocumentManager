package net.ccbluex.documentmanager.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.util.SizeF
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.pdf.Entry
import net.ccbluex.documentmanager.pdf.Ink
import net.ccbluex.documentmanager.pdf.Letters
import net.ccbluex.documentmanager.scan.Area
import net.ccbluex.documentmanager.scan.PlacedWord
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class FillingTest {
    private val letters = Letters(InstrumentationRegistry.getInstrumentation().targetContext)
    private val filling = Filling(letters)
    private val ink = Ink.of(listOf(listOf(PointF(0f, 40f), PointF(100f, 0f), PointF(200f, 40f))), 4f)
    private val slip = page {
        text("Mein Kind", 70f, 516f)
        line(118f, 252f, 518f)
        listOf(538f, 560f, 581f).forEach { box(77f, it - 5) }
        text("Datum, Unterschrift:", 70f, 603f)
        line(166f, 345f, 605f)
    }

    /** @agent claude-opus-5-6 */
    private class Pen(private val canvas: Canvas, val words: MutableList<PlacedWord>) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun text(text: String, x: Float, y: Float) {
            paint.style = Paint.Style.FILL
            paint.textSize = 10f
            canvas.drawText(text, x, y, paint)
            words += PlacedWord(text, Area(x, y - 10f, x + paint.measureText(text), y + 2.5f))
        }

        fun line(from: Float, to: Float, y: Float) {
            paint.strokeWidth = 0.7f
            canvas.drawLine(from, y, to, y, paint)
        }

        fun box(x: Float, y: Float) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.8f
            canvas.drawRect(x, y, x + 10, y + 10, paint)
        }
    }

    private fun page(draw: Pen.() -> Unit): PagePicture {
        val scale = 3.5f
        val image = Bitmap.createBitmap((595 * scale).toInt(), (842 * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(Color.WHITE)
        canvas.scale(scale, scale)
        val words = mutableListOf<PlacedWord>()
        Pen(canvas, words).draw()
        return PagePicture(image.asImageBitmap(), SizeF(595f, 842f), words, "")
    }

    private fun tap(x: Float, y: Float) = filling.tap(slip, Offset(x, y), reach = 24f)

    private fun write(text: String) {
        filling.input.setTextAndPlaceCursorAtEnd(text)
        filling.rest()
    }

    private fun assertNear(expected: Float, actual: Float, by: Float = 2f) =
        assertTrue(abs(expected - actual) <= by, "$actual instead of $expected")

    @Test
    fun fillsInTheSlipWithSevenTaps() {
        tap(200f, 514f)
        write("Ida Hollerbach")
        filling.choose(Writing.CROSS)
        tap(85f, 535f)
        filling.choose(Writing.DATE)
        tap(180f, 600f)
        filling.choose(Writing.SIGNATURE)
        tap(290f, 600f)
        filling.signed(ink, slip)

        val (name, cross, date, signature) = filling.entries
        assertIs<Entry.Text>(name)
        assertNear(118f, name.left, 3f)
        assertNear(516f, name.baseline)
        assertIs<Entry.Cross>(cross)
        assertNear(82f, (cross.area.left + cross.area.right) / 2, 1f)
        assertNear(538f, (cross.area.top + cross.area.bottom) / 2, 1f)
        assertIs<Entry.Text>(date)
        assertEquals(LocalDate.now().formatted(), date.text)
        assertNear(166f, date.left, 3f)
        assertIs<Entry.Signature>(signature)
        assertTrue(signature.area.left > letters.area(date).right, "next to the date")
        assertTrue(signature.area.right <= 346f && signature.area.height <= 30f, "${signature.area}")
        assertEquals(3, filling.selected)
    }

    @Test
    fun aLongNameBecomesSmallerUntilItFitsTheLine() {
        tap(200f, 514f)
        write("Ida Marleen Hollerbach-Petersmann")
        val name = filling.entries.single()
        assertIs<Entry.Text>(name)
        assertTrue(name.size < 10f && letters.area(name).right <= 253f, "$name")
    }

    @Test
    fun theNextTapGoesOnWithTheNextLine() {
        tap(200f, 514f)
        filling.input.setTextAndPlaceCursorAtEnd("Ida")
        tap(200f, 600f)
        assertEquals(listOf("Ida"), filling.entries.map { (it as Entry.Text).text })
        assertNotNull(filling.typed)
        tap(200f, 300f)
        assertEquals(1, filling.entries.size)
        filling.rest()
        assertEquals(1, filling.entries.size)
    }

    @Test
    fun aTapOnWhatIsBeingTypedSelectsIt() {
        tap(200f, 514f)
        filling.input.setTextAndPlaceCursorAtEnd("Ida Hollerbach")
        tap(140f, 512f)
        assertNull(filling.typed)
        assertEquals(1 to 0, filling.entries.size to filling.selected)
        filling.change(0)
        filling.input.setTextAndPlaceCursorAtEnd("")
        tap(140f, 512f)
        assertEquals(emptyList(), filling.entries)
        assertNotNull(filling.typed)
    }

    @Test
    fun everyStepCanBeUndone() {
        filling.choose(Writing.CROSS)
        tap(82f, 538f)
        tap(82f, 560f)
        filling.select(0)
        filling.drag(Grab(0, isCorner = false), Offset(100f, -50f), slip)
        filling.drop(isKept = true)
        assertNear(182f, filling.entries.first().let { (it as Entry.Cross).area.run { (left + right) / 2 } })
        filling.scale(0, 2f)
        filling.remove(1)
        assertEquals(1, filling.entries.size)
        repeat(5) {
            assertTrue(filling.canUndo)
            filling.undo()
        }
        assertFalse(filling.canUndo)
        assertTrue(filling.isEmpty)
    }

    @Test
    fun aBoxGetsOneCrossAndTheNextBoxItsOwn() {
        filling.choose(Writing.CROSS)
        listOf(538f, 560f, 581f, 560f).forEach { tap(82f, it) }
        assertEquals(3, filling.entries.size)
        assertEquals(1, filling.selected)
        tap(400f, 300f)
        assertNull(filling.selected)
        assertEquals(3, filling.entries.size)
    }

    @Test
    fun nothingLeavesThePage() {
        filling.choose(Writing.DATE)
        tap(300f, 300f)
        listOf(Offset(-2000f, -2000f), Offset(2000f, 2000f)).forEach { way ->
            filling.drag(Grab(0, isCorner = false), way, slip)
            filling.drop(isKept = true)
            val area = letters.area(filling.entries.single())
            assertTrue(
                area.left >= -0.1f && area.top >= -0.1f && area.right <= 595.1f && area.bottom <= 842.1f,
                "$area",
            )
        }
        filling.drag(Grab(0, isCorner = false), Offset(-50f, 0f), slip)
        filling.drop(isKept = false)
        assertNear(595f, letters.area(filling.entries.single()).right)
    }

    @Test
    fun changesATextAndKeepsItsPlace() {
        tap(200f, 514f)
        write("Ida")
        val before = filling.entries.single()
        filling.change(0)
        assertEquals("Ida", filling.input.text.toString())
        write("Enno")
        assertEquals((before as Entry.Text).copy(text = "Enno"), filling.entries.single())
        filling.change(0)
        write(" ")
        assertEquals(emptyList(), filling.entries)
        filling.undo()
        assertEquals(1, filling.entries.size)
    }

    @Test
    fun aNewSignatureReplacesTheOldOneOnEveryPage() {
        filling.choose(Writing.SIGNATURE)
        tap(290f, 600f)
        filling.signed(ink, slip)
        filling.turnTo(1)
        tap(200f, 300f)
        val height = (filling.entries.single() as Entry.Signature).area.height
        filling.change(0)
        val other = Ink.of(listOf(listOf(PointF(0f, 0f), PointF(100f, 100f))), 4f)
        filling.signed(other, slip)
        val area = (filling.entries.single() as Entry.Signature).area
        assertNear(height, area.height, 0.1f)
        assertNear(area.width * other.height, area.height, 0.1f)
        assertEquals(2, filling.filled.entries.size)
    }

    @Test
    fun aPageThatWasNotMovedShowsWhatWasWrittenLast() {
        val room = Size(2400f, 800f)
        val signature = Area(200f, 590f, 320f, 620f)
        val zoom = Zoom(isWhole = false)
        fun top(focus: Area?) = zoom.place(room, slip.size, focus).run { top + signature.top * width / slip.size.width }
        assertTrue(top(null) > room.height)
        assertTrue(top(signature) in 0f..room.height)
        zoom.show(room, slip.size, zoom.place(room, slip.size))
        assertEquals(top(null), top(signature))
    }

    @Test
    fun comesBackAsItWas() {
        filling.choose(Writing.SIGNATURE)
        tap(290f, 600f)
        filling.signed(ink, slip)
        filling.turnTo(1)
        filling.choose(Writing.TEXT)
        tap(200f, 514f)
        filling.input.setTextAndPlaceCursorAtEnd("Ida Holl")
        val saver = Filling.saver(letters, 5)
        val saved = with(saver) { assertNotNull(SaverScope { true }.save(filling)) }
        val back = assertNotNull(saver.restore(saved))
        assertEquals(filling.filled, back.filled)
        assertEquals(1 to "Ida Holl", back.page to back.input.text.toString())
        assertEquals(filling.selected, back.selected)
        back.rest()
        back.undo()
        back.undo()
        assertTrue(back.isEmpty)
        assertNull(Filling.saver(letters, 6).restore(saved))
    }
}
