package net.ccbluex.documentmanager.pdf

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-5 */
@RunWith(AndroidJUnit4::class)
class MarksTest {
    @Test
    fun numbersPages() = runBlocking {
        val numbered = engine.numberPages(sample(), Position.BOTTOM_RIGHT) { number, total -> "$number / $total" }
        val text = engine.text(numbered)
        assertContains(text[1], "2 / 3")
        assertContains(text[2], "3 / 3")
    }

    @Test
    fun numbersTurnedPagesAtTheShownBottom() = runBlocking {
        val numbered = engine.numberPages(sample(pages = 1, rotation = 90), Position.BOTTOM_CENTER) { n, _ -> "$n" }
        val bitmap = engine.render(numbered, 0, 842)
        fun ink(rows: IntRange) = rows.sumOf { y ->
            (380 until 460).count { x -> Color.red(bitmap.getPixel(x, y)) < 200 }
        }
        assertTrue(
            ink(bitmap.height - 40 until bitmap.height - 20) > 5,
            "the number sits at the bottom of the turned page",
        )
        assertEquals(0, ink(20 until 60), "and not at the top")
    }

    @Test
    fun watermarksEveryPage() = runBlocking {
        val marked = engine.watermark(sample(pages = 2), "DRAFT", 0.3f)
        engine.text(marked).forEach { assertContains(it.squeezed(), "DRAFT") }
        open(marked) { document ->
            val states =
                document.getPage(1).resources.extGStateNames.map { document.getPage(1).resources.getExtGState(it) }
            assertTrue(states.any { it.nonStrokingAlphaConstant == 0.3f })
        }
    }

    @Test
    fun signsWithVectorStrokes() = runBlocking {
        val strokes =
            listOf(
                listOf(PointF(10f, 50f), PointF(40f, 10f), PointF(70f, 60f), PointF(100f, 20f)),
                listOf(PointF(20f, 70f), PointF(90f, 70f)),
            )
        val signed = engine.sign(sample(pages = 2), 1, RectF(300f, 600f, 500f, 700f), strokes, width = 4f)
        open(signed) { document ->
            val resources = document.getPage(1).resources
            val form = resources.xObjectNames.map { resources.getXObject(it) }.single()
            assertEquals(COSName.FORM, form.cosObject.getCOSName(COSName.SUBTYPE))
            assertEquals(0, document.getPage(0).resources.xObjectNames.count())
        }
        val bitmap = engine.render(signed, 1, 595)
        val ink = (600 until 700).sumOf { y -> (300 until 500).count { x -> Color.red(bitmap.getPixel(x, y)) < 100 } }
        assertTrue(ink > 200, "the strokes are inside the box")
    }

    @Test
    fun marksTextAndAddsNotes() = runBlocking {
        val quads = listOf(Quad(RectF(72f, 70f, 200f, 86f)))
        var pdf = sample(pages = 1)
        Markup.entries.forEach { pdf = engine.mark(pdf, 0, it, quads) }
        pdf = engine.note(pdf, 0, PointF(500f, 100f), "Pay by Friday")
        open(pdf) { document ->
            val annotations = document.getPage(0).annotations
            val markups = annotations.filterIsInstance<PDAnnotationTextMarkup>()
            assertEquals(listOf("Highlight", "Underline", "StrikeOut"), markups.map { it.subtype })
            markups.forEach { markup ->
                assertNotNull(markup.normalAppearanceStream)
                assertEquals(72f, markup.quadPoints[0], 0.01f)
                assertEquals(841.89f - 70f, markup.quadPoints[1], 0.01f)
            }
            val note = annotations.filterIsInstance<PDAnnotationText>().single()
            assertEquals("Pay by Friday", note.contents)
            assertEquals(500f, note.rectangle.lowerLeftX + 12f, 0.01f)
            assertEquals(741.89f, note.rectangle.lowerLeftY + 12f, 0.01f)
        }
    }

    @Test
    fun flattensFormsAndMarkup() = runBlocking {
        val filled =
            sample(pages = 1) {
                addTextField("Erika Mustermann")
                addLinkAndScript()
            }
        val marked = engine.mark(filled, 0, Markup.HIGHLIGHT, listOf(Quad(RectF(72f, 70f, 200f, 86f))))
        val flat = engine.flatten(marked)
        open(flat) { document ->
            assertTrue(document.documentCatalog.acroForm?.fields.isNullOrEmpty())
            assertTrue(document.getPage(0).annotations.all { it is PDAnnotationLink })
        }
        assertContains(engine.text(flat)[0], "Erika Mustermann")
    }

    @Test
    fun removesMarkupButKeepsLinks() = runBlocking {
        val marked =
            engine.mark(
                sample(pages = 1) { addLinkAndScript() },
                0,
                Markup.HIGHLIGHT,
                listOf(Quad(RectF(72f, 70f, 200f, 86f))),
            )
        val clean = engine.removeAnnotations(marked)
        open(clean) { document -> assertTrue(document.getPage(0).annotations.single() is PDAnnotationLink) }
    }
}
