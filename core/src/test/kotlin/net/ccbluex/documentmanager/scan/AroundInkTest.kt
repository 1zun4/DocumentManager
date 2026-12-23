package net.ccbluex.documentmanager.scan

import java.awt.Color
import java.awt.Font
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** @agent claude-opus-5-6 */
class AroundInkTest {
    private val font = Font(Font.SERIF, Font.PLAIN, 42)

    private fun page(paper: Int = 255, ink: Int = 20, noise: Int = 0, line: Int? = null): Pair<Raster, Rectangle> {
        val image = BufferedImage(700, 90, BufferedImage.TYPE_BYTE_GRAY)
        val pen = image.createGraphics()
        pen.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        pen.color = Color(paper, paper, paper)
        pen.fillRect(0, 0, image.width, image.height)
        pen.color = Color(ink, ink, ink)
        pen.font = font
        val before = "Konto ".let { pen.drawString(it, 60, 60).run { pen.fontMetrics.stringWidth(it) } }
        val word = font.createGlyphVector(pen.fontRenderContext, "0090").getPixelBounds(null, 60f + before, 60f)
        pen.drawString("0090 zahlen", 60 + before, 60)
        line?.let {
            pen.fillRect(0, it, image.width, 3)
            pen.fillRect(word.x + word.width + 6, 0, 3, image.height)
        }
        pen.dispose()
        val gray = (image.raster.dataBuffer as DataBufferByte).data
        val random = Random(3)
        val dirty =
            ByteArray(gray.size) { i ->
                ((gray[i].toInt() and 0xFF) + if (noise == 0) 0 else random.nextInt(-noise, noise))
                    .coerceIn(0, 255)
                    .toByte()
            }
        return Raster(image.width, image.height, dirty) to word
    }

    private fun check(page: Raster, word: Rectangle, box: Region) {
        val whole = page.aroundInk(box)
        assertTrue(whole.left <= word.x && whole.right >= word.x + word.width, "$whole covers $word")
        assertTrue(whole.top <= word.y && whole.bottom >= word.y + word.height, "$whole covers $word")
        assertTrue(whole.left >= word.x - 8 && whole.right <= word.x + word.width + 8, "$whole leaves the neighbours")
    }

    @Test
    fun aBoxThatCutsLettersGrowsToTheNextGap() {
        val (page, word) = page()
        check(page, word, Region(word.x + 9, word.y + 6, word.x + word.width - 9, word.y + word.height - 6))
        check(page, word, Region(word.x + 3, word.y, word.x + word.width - 3, word.y + word.height))
    }

    @Test
    fun aGreyAndNoisyScanIsTheSame() {
        val (page, word) = page(paper = 215, ink = 90, noise = 12)
        check(page, word, Region(word.x + 9, word.y + 6, word.x + word.width - 9, word.y + word.height - 6))
    }

    @Test
    fun lightLettersOnADarkBarAreTheSame() {
        val (page, word) = page(paper = 60, ink = 250)
        check(page, word, Region(word.x + 9, word.y + 6, word.x + word.width - 9, word.y + word.height - 6))
    }

    @Test
    fun aTableRuleDoesNotStopIt() {
        val (page, word) = page(line = 45)
        check(page, word, Region(word.x + 9, word.y, word.x + word.width - 9, word.y + word.height))
    }

    @Test
    fun theBarOfALetterIsNoGap() {
        val image = BufferedImage(200, 90, BufferedImage.TYPE_BYTE_GRAY)
        val pen = image.createGraphics()
        pen.color = Color.WHITE
        pen.fillRect(0, 0, image.width, image.height)
        pen.color = Color.BLACK
        pen.fillRect(60, 30, 30, 3)
        pen.fillRect(74, 30, 3, 32)
        pen.dispose()
        val letter = Raster(200, 90, (image.raster.dataBuffer as DataBufferByte).data)
        assertEquals(59, letter.aroundInk(Region(66, 26, 100, 66)).left)
    }

    @Test
    fun aBoxInBlankPaperStaysWhereItIs() {
        val (page, word) = page()
        val exact = Region(word.x - 2, word.y - 2, word.x + word.width + 2, word.y + word.height + 2)
        assertEquals(exact, page.aroundInk(exact))
        val empty = Raster(200, 100, ByteArray(20_000) { -1 })
        assertEquals(Region(50, 20, 150, 60), empty.aroundInk(Region(50, 20, 150, 60)))
    }

    @Test
    fun aBoxInAPictureStaysAsItWasDrawn() {
        val random = Random(1)
        val picture = Raster(300, 200, ByteArray(60_000) { random.nextInt(0, 255).toByte() })
        assertEquals(Region(80, 60, 220, 140), picture.aroundInk(Region(80, 60, 220, 140)))
    }
}
