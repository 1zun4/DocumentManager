package net.ccbluex.documentmanager.scan

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** @agent claude-opus-5-6 */
class BlankTest {
    private val print = 40f

    private fun page(
        paper: Int = 255,
        ink: Int = 20,
        noise: Int = 0,
        turned: Double = 0.0,
        draw: Graphics2D.() -> Unit,
    ): Raster {
        val image = BufferedImage(1200, 500, BufferedImage.TYPE_BYTE_GRAY)
        val pen = image.createGraphics()
        pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        pen.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        pen.color = Color(paper, paper, paper)
        pen.fillRect(0, 0, image.width, image.height)
        pen.rotate(Math.toRadians(turned), 600.0, 250.0)
        pen.color = Color(ink, ink, ink)
        pen.font = Font(Font.SANS_SERIF, Font.PLAIN, print.toInt())
        pen.draw()
        pen.dispose()
        val gray = (image.raster.dataBuffer as DataBufferByte).data
        val random = Random(5)
        val levels = gray.map { (it.toInt() and 0xFF) + if (noise == 0) 0 else random.nextInt(-noise, noise) }
        return Raster(image.width, image.height, ByteArray(gray.size) { levels[it].coerceIn(0, 255).toByte() })
    }

    private fun Graphics2D.box(x: Int, y: Int, size: Int = 34, thickness: Float = 3f) {
        stroke = BasicStroke(thickness)
        drawRect(x, y, size, size)
    }

    private fun Graphics2D.row(letter: Char): String {
        val width = font.getStringBounds(letter.toString().repeat(100), fontRenderContext).width / 100
        return letter.toString().repeat((490 / width).toInt())
    }

    private fun boxes(): List<Raster> {
        val draw: Graphics2D.() -> Unit = {
            listOf(100, 180, 260).forEachIndexed { index, y ->
                box(80, y)
                drawString(listOf("kann schwimmen", "Oder noch nicht", "darf nicht")[index], 150, y + 32)
            }
        }
        return listOf(
            page(draw = draw),
            page(paper = 214, ink = 96, noise = 14, draw = draw),
            page(turned = 1.0, draw = draw),
        )
    }

    private fun assertNear(expected: Float, actual: Float, by: Float, what: String) =
        assertTrue(abs(expected - actual) <= by, "$what: $actual instead of $expected")

    @Test
    fun `finds the box under a finger that is a little off`() =
        boxes().forEach { page ->
            listOf(100, 180, 260).forEach { y ->
                listOf(0 to 0, -30 to 10, 25 to -22, 14 to 26).forEach { (across, down) ->
                    val box =
                        assertNotNull(
                            page.tickBox(97f + across, y + 17f + down, print, reach = 60f),
                            "$y $across $down",
                        )
                    assertNear(80f, box.left.toFloat(), 12f, "left")
                    assertNear(y.toFloat(), box.top.toFloat(), 12f, "top")
                    assertNear(34f, box.width.toFloat(), 8f, "width")
                }
            }
        }

    @Test
    fun `finds circles, thin boxes and table cells`() {
        val page = page {
            stroke = BasicStroke(3f)
            drawOval(80, 100, 40, 40)
            box(200, 100, thickness = 1f)
            listOf(0, 60, 120).forEach { drawLine(400 + it, 80, 400 + it, 200) }
            listOf(0, 60, 120).forEach { drawLine(400, 80 + it, 520, 80 + it) }
        }
        assertNear(80f, assertNotNull(page.tickBox(100f, 118f, print, 40f)).left.toFloat(), 4f, "circle")
        assertNear(200f, assertNotNull(page.tickBox(215f, 118f, print, 40f)).left.toFloat(), 4f, "thin box")
        val cell = assertNotNull(page.tickBox(490f, 170f, print, 40f))
        assertNear(460f, cell.left.toFloat(), 4f, "cell")
        assertNear(140f, cell.top.toFloat(), 4f, "cell")
    }

    @Test
    fun `a letter is no box and neither is an empty page`() {
        assertNull(page { drawString("OBEN Datum BOOT 0800", 100, 200) }.tickBox(180f, 185f, print, 60f))
        assertNull(page {}.tickBox(180f, 185f, print, 60f))
        assertNull(boxes().first().tickBox(900f, 400f, print, 60f))
    }

    @Test
    fun `writes on the line that was tapped, from its beginning`() {
        val lines =
            listOf<Pair<String, Graphics2D.(Int) -> Unit>>(
                "drawn" to { y -> fillRect(330, y + 6, 500, 3) },
                "thin" to { y -> fillRect(330, y + 6, 500, 1) },
                "typed" to { y -> drawString(row('_'), 330, y) },
                "dotted" to { y -> drawString(row('.'), 330, y) },
            )
        lines.forEach { (kind, line) ->
            listOf(0, 14).forEach { noise ->
                val page =
                    page(paper = 240, noise = noise) {
                        drawString("Mein Kind", 100, 200)
                        line(200)
                        drawString(", Klasse 3b", 860, 200)
                        drawString("Straße", 100, 290)
                        line(290)
                    }
                listOf(200, 290).forEach { y ->
                    listOf(400f to -20f, 600f to 5f, 780f to -30f).forEach { (x, down) ->
                        val blank = assertNotNull(page.blank(x, y + down, print), "$kind $noise $y $x")
                        assertNear(330f, blank.left, 22f, "$kind left")
                        assertNear(y.toFloat(), blank.baseline, 9f, "$kind baseline")
                        assertTrue(blank.right in 770f..860f, "$kind right ${blank.right}")
                    }
                }
            }
        }
    }

    @Test
    fun `starts after a label inside of a cell`() {
        val page = page {
            stroke = BasicStroke(3f)
            drawRect(100, 100, 400, 70)
            drawRect(500, 100, 400, 70)
            drawString("Name:", 115, 152)
        }
        val first = assertNotNull(page.blank(300f, 140f, print))
        assertTrue(first.left in 230f..270f && first.right in 470f..500f, "$first")
        assertNear(160f, first.baseline, 8f, "baseline")
        val second = assertNotNull(page.blank(700f, 140f, print))
        assertTrue(second.left in 500f..525f && second.right in 870f..900f, "$second")
    }

    @Test
    fun `a finger anywhere on a box writes inside of it`() {
        val fields = page {
            stroke = BasicStroke(2f)
            drawString("Name:", 100, 152)
            drawRect(300, 100, 600, 80)
            drawString("Bemerkung:", 60, 272)
            drawRect(300, 220, 600, 80)
        }
        val rounded = page {
            stroke = BasicStroke(2f)
            drawRoundRect(300, 100, 600, 80, 16, 16)
            drawRoundRect(300, 220, 600, 80, 16, 16)
        }
        val table = page {
            stroke = BasicStroke(2f)
            listOf(100, 180, 260).forEach { drawRect(300, it, 600, 80) }
        }
        listOf(fields to listOf(180, 300), rounded to listOf(180, 300), table to listOf(180, 260, 340)).forEach {
            (page, bottoms) ->
            bottoms.forEach { bottom ->
                listOf(-76f, -60f, -40f, -20f, -3f).forEach { up ->
                    val blank = assertNotNull(page.blank(500f, bottom + up, print), "$bottom $up")
                    assertNear(bottom - 8f, blank.baseline, 5f, "$bottom $up baseline")
                    assertNear(308f, blank.left, 8f, "$bottom $up left")
                }
            }
        }
        assertNear(292f, assertNotNull(fields.blank(500f, 212f, print)).baseline, 5f, "just above the box")
        assertNull(page { drawRect(300, 100, 600, 300) }.blank(500f, 104f, print))
    }

    @Test
    fun `a line with its name in small print below is a line to write on`() {
        val page = page {
            fillRect(330, 206, 500, 3)
            font = font.deriveFont(26f)
            drawString("Unterschrift der Eltern", 330, 238)
            fillRect(330, 296, 500, 3)
        }
        listOf(-30f, -5f, 12f).forEach {
            assertNear(200f, assertNotNull(page.blank(500f, 206f + it, print)).baseline, 6f, "$it")
        }
        assertNear(290f, assertNotNull(page.blank(500f, 262f, print)).baseline, 6f, "next line")
    }

    @Test
    fun `printed text and empty paper are no line to write on`() {
        val text = page {
            drawString("Bitte geben Sie den unteren Abschnitt bis zum Montag ab.", 80, 200)
            fillRect(80, 206, 700, 3)
        }
        assertNull(text.blank(400f, 190f, print))
        assertNull(page { drawString("Oben", 80, 60) }.blank(500f, 300f, print))
        val paragraph = page {
            drawString("Abgerechnet wird einmal im Jahr, verteilt nach Fläche,", 80, 200)
            drawString("soweit nichts anderes angegeben ist.", 80, 248)
        }
        (90..1100 step 7).forEach { x ->
            listOf(180f, 195f, 215f, 235f, 250f).forEach { y ->
                assertNull(paragraph.blank(x.toFloat(), y, print), "$x $y")
            }
        }
    }

    @Test
    fun `knows the size and the line of the print around`() {
        fun word(text: String, left: Float, baseline: Float, size: Float) =
            PlacedWord(text, Area(left, baseline - size, left + size * text.length / 2, baseline + size / 4))
        val words =
            listOf(word("Grundschule", 100f, 60f, 24f)) +
                listOf(400f, 420f, 440f).flatMap { y ->
                    listOf("Mein", "Kind", "schwimmt").mapIndexed { i, text -> word(text, 80f + i * 60, y, 11f) }
                } +
                word("_______", 260f, 400f, 11f)
        assertNear(11f, assertNotNull(words.printSize(300f, 398f)), 0.6f, "size")
        assertNear(24f, assertNotNull(words.take(1).printSize(300f, 398f)), 1f, "size")
        assertNear(420f, assertNotNull(words.baseline(300f, 416f)), 1f, "baseline")
        assertNull(words.baseline(300f, 200f))
        assertEquals(null, emptyList<PlacedWord>().printSize(1f, 1f))
    }
}
