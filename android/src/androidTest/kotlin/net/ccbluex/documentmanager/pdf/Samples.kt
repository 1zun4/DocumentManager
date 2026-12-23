package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.set
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionJavaScript
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.payment.PaymentCode

/** @agent claude-opus-5-5 */
val engine: Pdf by lazy { Pdf(InstrumentationRegistry.getInstrumentation().targetContext) }

/** @agent claude-opus-5-5 */
const val FILLER = "The quick brown fox jumps over the lazy dog while the invoice waits on the desk."

/** @agent claude-opus-5-5 */
fun sample(
    pages: Int = 3,
    rotation: Int = 0,
    image: Bitmap? = null,
    extras: PDDocument.() -> Unit = {},
): ByteArray {
    engine
    return PDDocument().use { document ->
        repeat(pages) { index ->
            val page = PDPage(PDRectangle.A4).apply { this.rotation = rotation }
            document.addPage(page)
            PDPageContentStream(document, page).use { content ->
                content.setNonStrokingColor(0.8f, 0.1f, 0.1f)
                content.addRect(400f, 700f, 100f, 60f)
                content.fill()
                content.beginText()
                content.setFont(PDType1Font.HELVETICA, 14f)
                content.setNonStrokingColor(0f, 0f, 0f)
                content.newLineAtOffset(72f, 760f)
                content.showText("Page ${index + 1}")
                content.newLineAtOffset(0f, -20f)
                content.showText(FILLER)
                content.endText()
                image?.let {
                    content.drawImage(
                        JPEGFactory.createFromImage(document, it, 0.95f),
                        72f,
                        300f,
                        300f,
                        300f * it.height / it.width,
                    )
                }
            }
        }
        document.extras()
        ByteArrayOutputStream().also { document.save(it) }.toByteArray()
    }
}

/** @agent claude-opus-5-6 */
fun invoice(due: LocalDate): ByteArray {
    val xml =
        """
        <Invoice xmlns="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2">
          <ID>RE-42</ID><IssueDate>${due.minusDays(14)}</IssueDate><DueDate>$due</DueDate>
          <AccountingSupplierParty><Party><PartyLegalEntity>
            <RegistrationName>Musterwerk GmbH</RegistrationName>
          </PartyLegalEntity></Party></AccountingSupplierParty>
          <PaymentMeans><PayeeFinancialAccount><ID>DE89370400440532013000</ID></PayeeFinancialAccount></PaymentMeans>
          <LegalMonetaryTotal><PayableAmount currencyID="EUR">42.10</PayableAmount></LegalMonetaryTotal>
        </Invoice>
        """
            .trimIndent()
    return sample(pages = 1) { addAttachment("xrechnung.xml", xml.toByteArray()) }
}

/** @agent claude-opus-5-5 */
fun picture(width: Int = 1200, height: Int = 900, color: Int = Color.rgb(30, 120, 220)): Bitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        canvas.drawColor(color)
        val paint = Paint().apply { this.color = Color.rgb(250, 200, 40) }
        for (x in 0 until width step 37) for (y in 0 until height step 41) {
            paint.alpha = (x * 7 + y * 13) % 255
            canvas.drawCircle(x.toFloat(), y.toFloat(), 9f, paint)
        }
    }

/** @agent claude-opus-5-5 */
fun scan(lines: List<String>): Bitmap =
    Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        canvas.drawColor(Color.WHITE)
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 48f
            }
        lines.forEachIndexed { index, line -> canvas.drawText(line, 100f, 200f + index * 90f, paint) }
    }

/** @agent claude-opus-5-6 */
fun Payment.code(size: Int = 320): Bitmap {
    val matrix = QRCodeWriter().encode(checkNotNull(PaymentCode.encode(this)), BarcodeFormat.QR_CODE, size, size)
    val bitmap = createBitmap(size, size)
    for (x in 0 until size) for (y in 0 until size) bitmap[x, y] = if (matrix[x, y]) Color.BLACK else Color.WHITE
    return bitmap
}

/** @agent claude-opus-5-5 */
fun Bitmap.jpeg(): ByteArray =
    ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()

/** @agent claude-opus-5-5 */
fun Bitmap.png(): ByteArray =
    ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

/** @agent claude-opus-5-5 */
fun <T> open(pdf: ByteArray, password: String = "", block: (PDDocument) -> T): T {
    engine
    return PDDocument.load(pdf, password).use(block)
}

/** @agent claude-opus-5-5 */
fun PDDocument.addOutline() {
    val outline = PDDocumentOutline()
    val first =
        PDOutlineItem().apply {
            title = "Invoice"
            setDestination(getPage(0))
        }
    first.addLast(
        PDOutlineItem().apply {
            title = "Items"
            setDestination(getPage(1))
        }
    )
    outline.addLast(first)
    outline.addLast(
        PDOutlineItem().apply {
            title = "Terms"
            setDestination(getPage(2))
        }
    )
    documentCatalog.documentOutline = outline
}

/** @agent claude-opus-5-5 */
fun PDDocument.addAttachment(name: String, bytes: ByteArray) {
    val file =
        PDEmbeddedFile(this, ByteArrayInputStream(bytes)).apply {
            subtype = "text/xml"
            size = bytes.size
        }
    val specification =
        PDComplexFileSpecification().apply {
            this.file = name
            fileUnicode = name
            embeddedFile = file
            embeddedFileUnicode = file
        }
    val tree = PDEmbeddedFilesNameTreeNode().apply { names = mapOf(name to specification) }
    documentCatalog.names = PDDocumentNameDictionary(documentCatalog).apply { embeddedFiles = tree }
}

/** @agent claude-opus-5-5 */
fun PDDocument.addLinkAndScript() {
    val link =
        PDAnnotationLink().apply {
            rectangle = PDRectangle(72f, 100f, 100f, 20f)
            action = PDActionURI().apply { uri = "https://example.com" }
        }
    getPage(0).annotations = getPage(0).annotations + link
    documentCatalog.openAction = PDActionJavaScript("app.alert('hello')")
}

/** @agent claude-opus-5-5 */
fun PDDocument.addTextField(value: String) {
    val form = PDAcroForm(this)
    documentCatalog.acroForm = form
    form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
    form.defaultAppearance = "/Helv 0 Tf 0 g"
    val field =
        PDTextField(form).apply {
            partialName = "name"
            defaultAppearance = "/Helv 12 Tf 0 g"
        }
    form.fields = listOf(field)
    val widget =
        field.widgets.first().apply {
            rectangle = PDRectangle(72f, 600f, 240f, 24f)
            page = getPage(0)
        }
    getPage(0).annotations = getPage(0).annotations + widget
    field.value = value
}

/** @agent claude-opus-5-5 */
fun String.squeezed(): String = filterNot { it.isWhitespace() }
