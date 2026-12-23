package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlin.math.abs
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.scan.Area
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class EntriesTest {
    private val letters = Letters(InstrumentationRegistry.getInstrumentation().targetContext)
    private val name = Entry.Text("Ida Hollerbach", left = 120f, baseline = 400f, size = 11f, right = 560f)
    private val cross = Entry.Cross(Area(80f, 440f, 92f, 452f))
    private val ink =
        Ink.of(
            listOf(
                listOf(PointF(10f, 60f), PointF(60f, 10f), PointF(110f, 60f), PointF(160f, 10f)),
                listOf(PointF(20f, 65f)),
            ),
            pen = 4f,
        )
    private val signature = Entry.Signature(Area(200f, 500f, 320f, 500f + 120 * ink.height))

    private suspend fun fill(pdf: ByteArray, vararg entries: Entry) =
        engine.fillIn(pdf, mapOf(0 to entries.toList()), ink)

    private fun Bitmap.ink(area: Area, scale: Float): Int =
        ((area.top * scale).toInt() until (area.bottom * scale).toInt().coerceAtMost(height)).sumOf { y ->
            ((area.left * scale).toInt() until (area.right * scale).toInt().coerceAtMost(width)).count { x ->
                getPixel(x, y).let { Color.blue(it) - Color.red(it) > 40 }
            }
        }

    private suspend fun assertOnlyInside(pdf: ByteArray, areas: List<Area>) {
        val bitmap = engine.render(pdf, 0, 1600)
        val scale = 1600 / engine.pageSizes(pdf).first().width
        val size = engine.pageSizes(pdf).first()
        val all = bitmap.ink(Area(0f, 0f, size.width, size.height), scale)
        val inside = areas.map { bitmap.ink(Area(it.left - 1, it.top - 1, it.right + 1, it.bottom + 1), scale) }
        assertTrue(inside.all { it > 30 }, "$inside")
        assertTrue(all - inside.sum() < 5, "${all - inside.sum()} of $all pixels are elsewhere")
    }

    @Test
    fun entriesStandWhereTheyWerePutOnEveryKindOfPage() = runBlocking {
        val entries = listOf(name, cross, signature)
        listOf(0, 90, 180, 270).forEach { rotation ->
            listOf(false, true).forEach { isCropped ->
                val page =
                    sample(pages = 1, rotation = rotation) {
                        if (isCropped) getPage(0).cropBox = PDRectangle(20f, 30f, 560f, 780f)
                    }
                val filled = fill(page, *entries.toTypedArray())
                assertOnlyInside(filled, entries.map(letters::area))
                val words = engine.words(filled, listOf(0)).first().second
                val ida = words.single { it.text == "Ida" }.area
                assertTrue(abs(ida.left - 120f) < 1f && 400f in ida.top..ida.bottom, "$rotation $isCropped $ida")
            }
        }
    }

    @Test
    fun namesFromAllOverEuropeAreText() = runBlocking {
        val names =
            listOf("Şükrü Öğüt", "Łukasz Żółć", "Đurđa Čačić", "Олексій Їжак", "Γιώργος", "Nguyễn Thị Ánh", "Jörg Groß")
        val written = names.mapIndexed { index, text -> name.copy(text = text, baseline = 300f + index * 20) }
        val filled = fill(sample(pages = 1), *written.toTypedArray())
        val text = engine.text(filled).single()
        names.forEach { assertContains(text, it) }
        val cost = filled.size - fill(sample(pages = 1), cross).size
        assertTrue(cost < 40_000, "the letters cost $cost bytes")
    }

    @Test
    fun otherScriptsAreDrawnWithThePhonesOwnFonts() = runBlocking {
        val texts = listOf("محمد علي", "می\u200Cخواهم", "李雷", "राम शर्मा", "გიორგი", "דוד כהן")
        texts.forEach { text ->
            assertEquals(text, letters.writable(text))
            val written = name.copy(text = text, size = 24f)
            val filled = fill(sample(pages = 1), written)
            assertOnlyInside(
                filled,
                listOf(letters.area(written).let { it.copy(top = it.top - 8, bottom = it.bottom + 8) }),
            )
        }
    }

    @Test
    fun whatCannotBeWrittenIsNotTaken() {
        assertEquals("Ida  Hollerbach", letters.writable("Ida \uD83D\uDE42 Hollerbach"))
        assertEquals("a b", letters.writable("a\nb"))
        assertEquals("", letters.writable("\uDBFF\uDFFE"))
    }

    @Test
    fun aLongAnswerGoesOnInTheNextLineAndStaysOnThePage() = runBlocking {
        val long = name.copy(text = "$FILLER $FILLER", left = 300f, right = 580f)
        val area = letters.area(long)
        assertTrue(letters.lines(long).size == 3 && area.right <= 580f, "$area")
        assertEquals(long.text, letters.lines(long).joinToString(" "))
        val word = long.copy(text = "a".repeat(200))
        assertTrue(letters.area(word).right <= 580f)
        assertOnlyInside(fill(sample(pages = 1), long), listOf(area))
    }

    @Test
    fun entriesLieOnTopOfFormFields() = runBlocking {
        val form = sample(pages = 1) { addTextField("Erika") }
        val onField = Entry.Cross(Area(80f, 222f, 96f, 238f))
        open(fill(form, onField)) { assertTrue(it.documentCatalog.acroForm?.fields.isNullOrEmpty()) }
        open(fill(form, name)) { assertEquals(1, it.documentCatalog.acroForm.fields.size) }
        assertContains(engine.text(fill(form, onField)).single(), "Erika")
    }

    @Test
    fun nothingElseOnThePagesChanges() = runBlocking {
        val before = sample(pages = 3)
        val filled = engine.fillIn(before, mapOf(2 to listOf(name)), null)
        assertEquals(engine.text(before).take(2), engine.text(filled).take(2))
        assertContains(engine.text(filled)[2], "Ida Hollerbach")
        assertContains(engine.text(filled)[2], FILLER)
    }
}
