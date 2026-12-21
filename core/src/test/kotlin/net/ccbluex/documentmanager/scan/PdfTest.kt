package net.ccbluex.documentmanager.scan

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject

/** @agent claude-opus-5-5 */
class PdfTest {
    private fun jpeg(width: Int, height: Int, type: Int = BufferedImage.TYPE_INT_RGB): ByteArray {
        val out = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(width, height, type), "jpg", out)
        return out.toByteArray()
    }

    @Test
    fun `writes one page per image, scaled so the long side matches a4`() {
        val out = ByteArrayOutputStream()
        writePdf(listOf(jpeg(1240, 1754), jpeg(600, 300, BufferedImage.TYPE_BYTE_GRAY)), out)
        Loader.loadPDF(out.toByteArray()).use { pdf ->
            assertEquals(2, pdf.numberOfPages)
            val portrait = pdf.getPage(0).mediaBox
            assertEquals(842f, portrait.height, 0.01f)
            assertEquals(1240 * 842f / 1754, portrait.width, 0.01f)
            assertEquals(842f, pdf.getPage(1).mediaBox.width, 0.01f)
            val image = pdf.getPage(1).resources.xObjectNames.single()
            assertEquals(600, (pdf.getPage(1).resources.getXObject(image) as PDImageXObject).width)
        }
    }

    @Test
    fun `refuses images that are not jpegs`() {
        assertFailsWith<IllegalArgumentException> {
            writePdf(listOf(byteArrayOf(1, 2, 3, 4, 5)), ByteArrayOutputStream())
        }
    }
}
