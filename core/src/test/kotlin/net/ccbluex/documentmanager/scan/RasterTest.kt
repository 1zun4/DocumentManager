package net.ccbluex.documentmanager.scan

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** @agent claude-opus-5-5 */
class RasterTest {
    @Test
    fun `finds receipts on a dark table`() {
        for (count in 1..5) {
            val scene = receipts(count, Surface.TABLE)
            assertFound(scene, scene.image.jpeg(0.85f).toRaster().regions(), scene.papers, slack = 30)
        }
    }

    @Test
    fun `finds receipts on a white scanner lid`() {
        for (count in 1..5) {
            val scene = receipts(count, Surface.LID)
            assertFound(scene, scene.image.toRaster().regions(), scene.texts, slack = 60)
        }
    }

    @Test
    fun `ignores dust and hairs on the scanner glass`() {
        val scene = receipts(3, Surface.LID)
        scene.image.pen().apply {
            val random = Random(5)
            color = gray(40)
            repeat(40) { fillOval(random.nextInt(0, 2480), random.nextInt(0, 3508), random.nextInt(3, 9), 5) }
            stroke = BasicStroke(3f)
            drawArc(760, 1500, 200, 900, 60, 140)
            drawLine(1560, 400, 1640, 1400)
            dispose()
        }
        val regions = scene.image.toRaster().regions()
        assertEquals(3, regions.size, "$regions")
        regions.zip(scene.texts).forEach { (region, text) -> assertCovers(region, text, slack = 60) }
    }

    @Test
    fun `keeps a letter in one piece`() {
        val short = letter(seed = 8, paragraphs = 1)
        val framed = letter(seed = 6, paragraphs = 4)
        framed.pen().apply {
            color = gray(60)
            fillRect(0, 0, 18, 3508)
            fillRect(0, 3480, 2480, 28)
            dispose()
        }
        for (letter in listOf(letter(seed = 1, paragraphs = 4), short, framed)) {
            val regions = letter.toRaster().regions()
            assertEquals(1, regions.size, "$regions")
            assertCovers(regions.single(), Rectangle(295, 142, 2244 - 295, 3314 - 142), slack = 10)
        }
    }

    @Test
    fun `keeps a payment code with its narrow letter`() {
        val random = Random(9)
        val page = canvas(2480, 3508, 252)
        page.pen().apply {
            color = gray(25)
            font = Font(Font.SERIF, Font.PLAIN, 46)
            repeat(14) { line -> drawString(sentence(random, mm(95.0)), mm(20.0), mm(25.0) + line * 70) }
            for (x in 0 until 25) {
                for (y in 0 until 25) {
                    if (random.nextBoolean()) fillRect(1960 + x * 16, 2900 + y * 16, 16, 16)
                }
            }
            dispose()
        }
        assertEquals(1, page.toRaster().regions().size)
    }

    @Test
    fun `keeps a photographed letter in one piece`() {
        val page = Rectangle(600, 700, 1736, 2456)
        val regions = photo(letter(seed = 2, paragraphs = 3), page, Math.toRadians(1.5)).toRaster().regions()
        assertEquals(1, regions.size, "$regions")
        assertCovers(regions.single(), page.rotated(Math.toRadians(1.5)), slack = 30)
    }

    @Test
    fun `keeps a letter together that has a dark band from edge to edge`() {
        val page = Rectangle(600, 700, 1736, 2456)
        val bands = listOf(Rectangle(0, 0, 2480, 420), Rectangle(0, 700, 2480, 300), Rectangle(0, 900, 2480, 18))
        for (band in bands) {
            for (angle in listOf(-4.0, 0.0, 2.5)) {
                val letter = letter(seed = 2, paragraphs = 3)
                letter.pen().apply {
                    color = gray(40)
                    fill(band)
                    color = gray(250)
                    fillRect(700, band.centerY.toInt() - 60, 1100, if (band.height > 200) 120 else 0)
                    dispose()
                }
                val regions = photo(letter, page, Math.toRadians(angle)).toRaster().regions()
                assertEquals(1, regions.size, "$band turned by $angle: $regions")
            }
        }
    }

    @Test
    fun `tells receipts apart that nearly touch`() {
        val image = canvas(3000, 4000, 85)
        val random = Random(4)
        val sheets = List(3) { Rectangle(300 + it * 640, 900 + it * 25, 600, 1300) } + Rectangle(300, 2260, 600, 1200)
        image.pen().apply {
            sheets.forEach { receipt(it, 0.0, random, 40) }
            dispose()
        }
        image.noise(12, random)
        image.shade()
        val regions = image.jpeg(0.85f).toRaster().regions()
        assertEquals(4, regions.size, "$regions")
    }

    @Test
    fun `returns the whole image when it shows nothing`() {
        val blank = canvas(2480, 3508, 250)
        blank.noise(6, Random(3))
        assertEquals(listOf(Region(0, 0, 2480, 3508)), blank.toRaster().regions())
    }

    @Test
    fun `reads a full page scan quickly`() {
        val scan = letter(seed = 1, paragraphs = 4).toRaster()
        scan.regions()
        scan.fingerprint()
        assertTrue(measureTime { scan.regions() } < 1.seconds)
        assertTrue(measureTime { scan.fingerprint() } < 1.seconds)
    }

    @Test
    fun `fingerprint stays put for the same page`() {
        val page = letter(seed = 1, paragraphs = 4)
        val rotated = canvas(2480, 3508, 252)
        rotated.pen().apply {
            rotate(Math.toRadians(1.0), 1240.0, 1754.0)
            drawImage(page, 0, 0, null)
            dispose()
        }
        val copies =
            listOf(
                page.jpeg(0.6f),
                page.getSubimage(74, 105, 2406, 3403),
                page.getSubimage(0, 0, 2406, 3403),
                page.mapped { it * 88 / 100 },
                page.mapped { (255 * (it / 255.0).pow(0.8)).toInt() },
                page.getSubimage(74, 105, 2406, 3403).mapped { it * 9 / 10 }.jpeg(0.6f),
                rotated,
                photo(page, Rectangle(150, 200, 1840, 2603), Math.toRadians(0.8), width = 2140, height = 3000),
            )
        val original = page.toRaster().fingerprint()
        copies.forEach { assertTrue(distance(original, it.toRaster().fingerprint()) <= SAME_PAGE) }
    }

    @Test
    fun `fingerprint tells different pages apart`() {
        val pages =
            listOf(
                letter(seed = 1, paragraphs = 4),
                letter(seed = 2, paragraphs = 3),
                letter(seed = 3, paragraphs = 2),
                letter(seed = 4, paragraphs = 6, first = false),
                receipts(1, Surface.LID, seed = 21).image,
                receipts(1, Surface.LID, seed = 22).image,
                receipts(3, Surface.LID).image,
            )
        val prints = pages.map { it.toRaster().fingerprint() }
        for (a in prints.indices) {
            for (b in a + 1 until prints.size) assertTrue(distance(prints[a], prints[b]) > SAME_PAGE, "pages $a and $b")
        }
    }

    private fun assertFound(scene: Scene, regions: List<Region>, targets: List<Rectangle>, slack: Int) {
        assertEquals(targets.size, regions.size, "$regions")
        regions.zip(targets).zip(scene.papers).forEach { (found, paper) ->
            val (region, target) = found
            assertCovers(region, target, slack)
            assertTrue(
                region.left >= paper.x - slack &&
                    region.top >= paper.y - slack &&
                    region.right <= paper.x + paper.width + slack &&
                    region.bottom <= paper.y + paper.height + slack,
                "$region reaches past $paper",
            )
        }
    }

    private fun assertCovers(region: Region, target: Rectangle, slack: Int) =
        assertTrue(
            region.left <= target.x + slack &&
                region.top <= target.y + slack &&
                region.right >= target.x + target.width - slack &&
                region.bottom >= target.y + target.height - slack,
            "$region does not cover $target",
        )

    /** @agent claude-opus-5-5 */
    private enum class Surface(
        val width: Int,
        val height: Int,
        val level: Int,
        val mm: Double,
        val ink: Int,
        val noise: Int,
    ) {
        LID(2480, 3508, 238, 11.81, 70, 6),
        TABLE(3000, 4000, 85, 7.5, 40, 12),
    }

    /** @agent claude-opus-5-5 */
    private class Scene(val image: BufferedImage, val papers: List<Rectangle>, val texts: List<Rectangle>)

    private fun receipts(count: Int, surface: Surface, seed: Int = count + surface.ordinal * 100): Scene {
        val random = Random(seed)
        val mm = surface.mm
        val image = canvas(surface.width, surface.height, surface.level)
        val pen = image.pen()
        val cellWidth = image.width / min(count, 3)
        val cellHeight = image.height / ((count + 2) / 3)
        val placed =
            (0 until count).map { index ->
                val width = min(((if (random.nextBoolean()) 80 else 58) * mm).toInt(), cellWidth - (18 * mm).toInt())
                val height = min(((110 + random.nextInt(90)) * mm).toInt(), cellHeight - (22 * mm).toInt())
                val sheet =
                    Rectangle(
                        index % 3 * cellWidth + (cellWidth - width) / 2 + random.nextInt(-20, 21),
                        index / 3 * cellHeight + (cellHeight - height) / 2 + random.nextInt(-20, 21),
                        width,
                        height,
                    )
                val angle = Math.toRadians(random.nextDouble(-2.0, 2.0))
                sheet.rotated(angle) to pen.receipt(sheet, angle, random, surface.ink)
            }
        pen.dispose()
        image.noise(surface.noise, random)
        if (surface == Surface.TABLE) image.shade()
        return Scene(image, placed.map { it.first }, placed.map { it.second })
    }

    private fun Graphics2D.receipt(sheet: Rectangle, angle: Double, random: Random, ink: Int): Rectangle {
        val saved = transform
        rotate(angle, sheet.centerX, sheet.centerY)
        color = gray(250)
        fill(sheet)
        color = gray(228)
        stroke = BasicStroke(2f)
        draw(sheet)
        val size = sheet.width / 24
        val pitch = size * 5 / 4
        val margin = sheet.width / 16
        val left = sheet.x + margin
        val right = sheet.x + sheet.width - margin
        val plain = Font(Font.MONOSPACED, Font.PLAIN, size)
        var y = sheet.y + margin + size
        color = gray(ink)
        fun line(text: String, amount: String = "", font: Font = plain, centered: Boolean = false) {
            this.font = font
            drawString(text, if (centered) (left + right - fontMetrics.stringWidth(text)) / 2 else left, y)
            drawString(amount, right - fontMetrics.stringWidth(amount), y)
            y += pitch
        }
        line(STORES.random(random), font = Font(Font.MONOSPACED, Font.BOLD, size * 4 / 3), centered = true)
        line("Musterstraße ${random.nextInt(1, 99)}", centered = true)
        line("12345 Musterstadt", centered = true)
        y += pitch
        repeat(((sheet.height - margin * 2) / pitch - 15).coerceAtLeast(2)) {
            line(ITEMS.random(random), price(random))
        }
        line("-".repeat((right - left) / fontMetrics.charWidth('-')))
        line("SUMME EUR", price(random), Font(Font.MONOSPACED, Font.BOLD, size))
        line("Geg. Bar EUR", "50,00")
        line("Rückgeld EUR", price(random))
        y += pitch
        line("12.12.2026 13:45", "Bon ${random.nextInt(1000, 9999)}")
        line("Kasse 3", "Bed. 1414")
        y += pitch
        line("Vielen Dank für Ihren Einkauf!", centered = true)
        repeat(40) {
            fillRect(left + (right - left) / 4 + it * (right - left) / 80, y - size, random.nextInt(2, 6), pitch * 2)
        }
        y += pitch * 2
        transform = saved
        return Rectangle(left, sheet.y + margin, right - left, y - pitch - sheet.y - margin).rotated(angle, sheet)
    }

    private fun letter(seed: Int, paragraphs: Int, first: Boolean = true): BufferedImage {
        val random = Random(seed)
        val image = canvas(2480, 3508, 252)
        val pen = image.pen()
        pen.color = gray(238)
        pen.fillRect(image.width - mm(6.0), 0, mm(6.0), image.height)
        pen.color = gray(25)
        var y = mm(30.0)
        if (first) {
            pen.letterhead()
            y = mm(103.0) + 220
        } else {
            pen.font = Font(Font.SANS_SERIF, Font.PLAIN, 26)
            pen.drawString("Seite 2 von 2", mm(170.0), mm(15.0))
        }
        pen.font = Font(Font.SERIF, Font.PLAIN, 46)
        repeat(paragraphs) {
            val lines = random.nextInt(2, 6)
            repeat(lines) { line ->
                val width = if (line == lines - 1) mm(random.nextDouble(50.0, 120.0)) else mm(165.0)
                pen.drawString(pen.sentence(random, width), mm(25.0), y)
                y += 55
            }
            y += 55
        }
        pen.drawString("Mit freundlichen Grüßen", mm(25.0), y)
        pen.drawString("Max Mustermann", mm(25.0), y + 55 * 4)
        pen.font = Font(Font.SANS_SERIF, Font.PLAIN, 26)
        FOOTER.forEachIndexed { column, lines ->
            lines.forEachIndexed { row, text -> pen.drawString(text, mm(25.0 + column * 58), mm(272.0) + row * 32) }
        }
        pen.dispose()
        image.noise(4, random)
        return image
    }

    private fun Graphics2D.letterhead() {
        fillRect(mm(150.0), mm(12.0), mm(40.0), mm(18.0))
        font = Font(Font.SANS_SERIF, Font.BOLD, 64)
        drawString("Stadtwerke Musterstadt", mm(25.0), mm(26.0))
        font = Font(Font.SANS_SERIF, Font.PLAIN, 26)
        drawString("Stadtwerke Musterstadt GmbH · Postfach 12 34 · 12345 Musterstadt", mm(25.0), mm(50.0))
        font = Font(Font.SERIF, Font.PLAIN, 46)
        listOf("Frau", "Erika Mustermann", "Heidestraße 17", "51147 Köln").forEachIndexed { row, text ->
            drawString(text, mm(25.0), mm(62.0) + row * 55)
        }
        font = Font(Font.SANS_SERIF, Font.PLAIN, 34)
        listOf("Kundennummer 4711 0815", "Vertragskonto 2026 0042", "Telefon 0123 45678-0", "Datum 15.12.2026")
            .forEachIndexed { row, text -> drawString(text, mm(125.0), mm(55.0) + row * 44) }
        font = Font(Font.SERIF, Font.BOLD, 46)
        drawString("Ihre Jahresverbrauchsabrechnung 2026", mm(25.0), mm(103.0))
        font = Font(Font.SERIF, Font.PLAIN, 46)
        drawString("Sehr geehrte Frau Mustermann,", mm(25.0), mm(103.0) + 110)
    }

    private fun photo(page: BufferedImage, at: Rectangle, angle: Double, width: Int = 3000, height: Int = 4000) =
        canvas(width, height, 85)
            .also {
                it.pen().apply {
                    rotate(angle, at.centerX, at.centerY)
                    drawImage(page, at.x, at.y, at.width, at.height, null)
                    dispose()
                }
                it.noise(12, Random(7))
                it.shade()
            }
            .jpeg(0.85f)

    private fun mm(value: Double) = (value * 11.81).toInt()

    private fun Graphics2D.sentence(random: Random, width: Int): String =
        generateSequence(WORDS.random(random)) { "$it ${WORDS.random(random)}" }
            .takeWhile { fontMetrics.stringWidth(it) <= width }
            .last()

    private fun price(random: Random) = "%d,%02d".format(random.nextInt(0, 30), random.nextInt(0, 100))

    private fun gray(level: Int) = Color(level, level, level)

    private fun canvas(width: Int, height: Int, background: Int): BufferedImage =
        BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY).also {
            it.pen().apply {
                color = gray(background)
                fillRect(0, 0, width, height)
                dispose()
            }
        }

    private fun BufferedImage.pen(): Graphics2D =
        createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        }

    private fun Rectangle.rotated(angle: Double, around: Rectangle = this): Rectangle =
        AffineTransform.getRotateInstance(angle, around.centerX, around.centerY).createTransformedShape(this).bounds

    private fun BufferedImage.noise(amount: Int, random: Random) {
        val data = (raster.dataBuffer as DataBufferByte).data
        for (i in data.indices) {
            data[i] = ((data[i].toInt() and 0xFF) + random.nextInt(-amount, amount + 1)).coerceIn(0, 255).toByte()
        }
    }

    private fun BufferedImage.shade() {
        val data = (raster.dataBuffer as DataBufferByte).data
        for (i in data.indices) {
            val x = i % width.toDouble() / width
            val y = i / width / height.toDouble()
            val spot = exp(-((x - 0.65) / 0.3).pow(2) - ((y - 0.35) / 0.25).pow(2))
            data[i] = ((data[i].toInt() and 0xFF) * (1 - 0.1 * (x + y) - 0.25 * spot)).toInt().toByte()
        }
    }

    private fun BufferedImage.mapped(transform: (Int) -> Int): BufferedImage {
        val source = toRaster().gray
        val copy = BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY)
        val data = (copy.raster.dataBuffer as DataBufferByte).data
        for (i in source.indices) data[i] = transform(source[i].toInt() and 0xFF).coerceIn(0, 255).toByte()
        return copy
    }

    private fun BufferedImage.jpeg(quality: Float): BufferedImage {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            val settings =
                writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality
                }
            writer.write(null, IIOImage(this, null, null), settings)
        }
        writer.dispose()
        return ImageIO.read(out.toByteArray().inputStream())
    }

    private fun BufferedImage.toRaster(): Raster =
        Raster(width, height, raster.getDataElements(0, 0, width, height, null) as ByteArray)

    private companion object {
        const val SAME_PAGE = 7
        val STORES = listOf("Markt am Ring", "Bäckerei Sonnenschein", "Drogerie Mitte", "Hofladen Wiese")
        val ITEMS =
            listOf(
                "Milch 1,5% 1L",
                "Vollkornbrot",
                "Bananen lose",
                "Butter 250g",
                "Kaffee Crema",
                "Äpfel Elstar",
                "Joghurt Natur",
                "Spülmittel",
                "Eier Freiland",
                "Mineralwasser",
            )
        val WORDS =
            listOf(
                "die",
                "Abrechnung",
                "für",
                "den",
                "Zeitraum",
                "vom",
                "Januar",
                "bis",
                "Dezember",
                "ergibt",
                "einen",
                "Verbrauch",
                "von",
                "Kilowattstunden",
                "und",
                "damit",
                "ein",
                "Guthaben",
                "Ihre",
                "neuen",
                "Abschläge",
                "betragen",
                "monatlich",
                "Euro",
                "wir",
                "bitten",
                "Sie",
                "um",
                "Überweisung",
                "auf",
                "unser",
                "Konto",
            )
        val FOOTER =
            listOf(
                listOf("Stadtwerke Musterstadt GmbH", "Hafenstraße 1", "12345 Musterstadt", "www.example.de"),
                listOf(
                    "Geschäftsführung: Petra Beispiel",
                    "Amtsgericht Musterstadt",
                    "HRB 1234",
                    "USt-IdNr. DE123456789",
                ),
                listOf("Sparkasse Musterstadt", "IBAN DE89 3704 0044 0532 0130 00", "BIC COBADEFFXXX", "Gläubiger-ID"),
            )
    }
}
