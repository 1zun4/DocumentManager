package net.ccbluex.documentmanager.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** @agent claude-opus-5-6 */
class PlacedWordTest {
    private val reach = 17f

    private fun line(
        text: String,
        left: Float,
        baseline: Float,
        size: Float = 9f,
        slope: Float = 0f,
    ): List<PlacedWord> {
        var x = left
        return text.split(' ').map { word ->
            val y = baseline + slope * (x - left)
            val area = Area(x, y - size, x + word.length * size * 0.55f, y + size / 4)
            x = area.right + size * 0.3f
            PlacedWord(word, area)
        }
    }

    private val name = line("Henning Hollerbach", 47f, 158f)
    private val street = line("Rohrdommelweg 14", 47f, 172f)
    private val town = line("43712 Wiesenbrück", 47f, 186f)
    private val iban = line("Überwiesen auf IBAN DE38 9105 0070 0004 4102 38, Sparbank", 47f, 640f)
    private val page = name + street + town + iban

    private fun covered(box: Area, words: List<PlacedWord> = page) =
        words
            .filter {
                box.left <= it.area.left &&
                    box.right >= it.area.right &&
                    box.top <= it.area.top &&
                    box.bottom >= it.area.bottom
            }
            .joinToString(" ") { it.text }

    private fun touched(box: Area, words: List<PlacedWord> = page) =
        words.filter { it.area.across(box) > 0 && it.area.down(box) > it.area.height / 4 }.joinToString(" ") { it.text }

    @Test
    fun aStrokeAlongALineCoversItsWordsAndNothingElse() {
        val start = iban[3].area
        val end = iban[8].area
        val box = page.box(Stroke(start.left + 4, start.middle, end.right - 3, end.middle), reach)
        assertEquals("DE38 9105 0070 0004 4102 38,", covered(box))
        assertEquals("DE38 9105 0070 0004 4102 38,", touched(box))
        assertEquals(start.top, box.top)
        assertEquals(start.bottom, box.bottom)
    }

    @Test
    fun aDriftingThumbStaysOnTheLineItStartedOn() {
        val start = name.first().area
        val end = name.last().area
        listOf(-10f, -5f, 5f, 10f).forEach { drift ->
            val box = page.box(Stroke(start.left + 6, start.middle, end.right, start.middle + drift), reach)
            assertEquals("Henning Hollerbach", covered(box), "$drift")
            assertEquals("Henning Hollerbach", touched(box), "$drift")
        }
    }

    @Test
    fun aStrokeBesideTheLineStillFindsIt() {
        val start = iban[3].area
        val end = iban[8].area
        listOf(-14f, 14f).forEach { off ->
            val box = page.box(Stroke(start.left, start.middle + off, end.right, end.middle + off), reach)
            assertEquals("DE38 9105 0070 0004 4102 38,", covered(box), "$off")
        }
    }

    @Test
    fun aStrokeFromRightToLeftIsTheSame() {
        val start = name.last().area
        val box = page.box(Stroke(start.right - 5, start.middle, name.first().area.left + 3, start.middle), reach)
        assertEquals("Henning Hollerbach", covered(box))
    }

    @Test
    fun theNextWordIsLeftAloneWhenItIsOnlyTouched() {
        val end = iban[8].area
        val next = iban[9].area
        listOf(next.left - 1, next.left + 4).forEach { x ->
            val box = page.box(Stroke(iban[3].area.left, end.middle, x, end.middle), reach)
            assertEquals("DE38 9105 0070 0004 4102 38,", touched(box))
            assertEquals(end.right, box.right)
        }
    }

    @Test
    fun aStrokeThatGoesOnIntoBlankPaperIsNotCutShort() {
        val name = name.last().area
        val box = page.box(Stroke(name.left, name.middle, name.right + 80, name.middle), reach)
        assertEquals(name.right + 80, box.right)
    }

    @Test
    fun aLongNumberCanBeCoveredInPart() {
        val number = PlacedWord("DE38910500700004410238", Area(100f, 300f, 230f, 312f))
        val box = listOf(number).box(Stroke(130f, 306f, 190f, 306f), 6f)
        assertEquals(130f, box.left)
        assertEquals(190f, box.right)
        assertEquals(300f, box.top)
    }

    @Test
    fun severalLinesAreCoveredCompletely() {
        val box =
            page.box(
                Stroke(50f, name.first().area.middle + 1, town.last().area.right - 4, town.last().area.middle),
                reach,
            )
        assertEquals("Henning Hollerbach Rohrdommelweg 14 43712 Wiesenbrück", covered(box))
        assertEquals("Henning Hollerbach Rohrdommelweg 14 43712 Wiesenbrück", touched(box))
    }

    @Test
    fun aSkewedLineIsFollowed() {
        val skewed = line("Persönliche Kundennummer lautet 4711 0815 4242 und bleibt", 60f, 300f, slope = 0.035f)
        val below = line("Bitte geben Sie sie bei jeder Zahlung immer an", 60f, 314f, slope = 0.035f)
        val number = skewed.subList(3, 6)
        val box =
            (skewed + below).box(
                Stroke(skewed[0].area.left, skewed[0].area.middle, number.last().area.right, number.last().area.middle),
                reach,
            )
        assertEquals("Persönliche Kundennummer lautet 4711 0815 4242", covered(box, skewed))
    }

    @Test
    fun aWatermarkDoesNotPullTheBoxOpen() {
        val mark = PlacedWord("COPY", Area(20f, 100f, 560f, 720f))
        val start = name.first().area
        val box = (page + mark).box(Stroke(start.left, start.middle, name.last().area.right, start.middle), reach)
        assertEquals(start.top, box.top)
        assertEquals(start.bottom, box.bottom)
    }

    @Test
    fun aBoxOverAPictureStaysAsDrawn() {
        val drawn = page.box(Stroke(300f, 300f, 420f, 460f), reach)
        assertEquals(Area(300f, 300f, 420f, 460f), drawn)
        val flat = emptyList<PlacedWord>().box(Stroke(300f, 300f, 420f, 301f), reach)
        assertEquals(reach, flat.height)
        assertTrue(flat.top < 300f && flat.bottom > 301f)
    }

    @Test
    fun aPictureBelowALineDoesNotTakeTheLineAlong() {
        val top = name.first().area.top - 90
        val caption = line("Unterschrift des Kontoinhabers", 47f, top - 12)
        val box = (page + caption).box(Stroke(47f, top, 200f, top + 60), reach)
        assertEquals("", touched(box, caption))
        assertEquals(top, box.top)
    }
}
