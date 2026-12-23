package net.ccbluex.documentmanager.tools

import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.document.handOut
import net.ccbluex.documentmanager.document.share
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.pdf.engine
import net.ccbluex.documentmanager.pdf.leaks
import net.ccbluex.documentmanager.pdf.words
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class CopyForOthersTest {
    private val source =
        Details(
            title = "Gehaltsabrechnung Hollerbach 11-2026",
            created = LocalDate.of(2026, 11, 27),
            correspondent = "Tischlerei Vossberg",
            type = "Payslip",
            payment = Payment("Henning Hollerbach", Iban.parse("DE89370400440532013000")),
            contact = Contact("Henning Hollerbach", "030 23125000"),
            text = "Henning Hollerbach DE89 3704 0044 0532 0130 00",
        )

    private fun payslip(): ByteArray =
        PDDocument().use { document ->
            engine
            val page = PDPage(PDRectangle.A4)
            document.addPage(page)
            document.documentInformation.title = source.title
            document.documentInformation.author = "Tischlerei Vossberg"
            PDPageContentStream(document, page).use { content ->
                val lines =
                    listOf(
                        "Tischlerei Vossberg, den 27.11.2026",
                        "Entgeltabrechnung November 2026 von Henning Hollerbach",
                        "Auszahlung an Tischlerei Vossberg vom 27.11.2026",
                    )
                lines.forEachIndexed { row, line ->
                    content.beginText()
                    content.setFont(PDType1Font.HELVETICA, 14f)
                    content.newLineAtOffset(72f, 740f - row * 40)
                    content.showText(line)
                    content.endText()
                }
            }
            ByteArrayOutputStream().also { document.save(it) }.toByteArray()
        }

    private fun copy(vararg covered: String): TitledPdf = runBlocking {
        val pdf = payslip()
        val words = engine.words(pdf, listOf(0)).toList().toMap()
        val boxes = mapOf(0 to words.getValue(0).filter { it.text.trim(',') in covered }.map { it.area })
        engine.blackOut(TitledPdf(source.title, pdf), words, boxes)
    }

    @Test
    fun aBlackedOutNameIsInNoDetailOfTheNewDocument() {
        val made = copy("Henning", "Hollerbach")
        assertEquals("Gehaltsabrechnung 11-2026", made.title)
        val details = made.details(source)
        assertEquals("Gehaltsabrechnung 11-2026", details.title)
        assertEquals("Tischlerei Vossberg", details.correspondent)
        assertEquals(source.created, details.created)
        assertNull(details.payment)
        assertNull(details.contact)
        assertNull(details.text)
        assertFalse("Hollerbach" in Json.encodeToString(details))
        assertFalse("Hollerbach" in details.fileName(LocalDate.of(2026, 12, 23)))
    }

    @Test
    fun aBlackedOutSenderAndDateAreInNoDetailEither() {
        val details = copy("Tischlerei", "Vossberg", "27.11.2026").details(source)
        assertEquals("Gehaltsabrechnung Hollerbach", details.title)
        assertNull(details.correspondent)
        assertNull(details.created)
        assertFalse("Vossberg" in Json.encodeToString(details))
        assertEquals("2026-12-23 Gehaltsabrechnung Hollerbach.pdf", details.fileName(LocalDate.of(2026, 12, 23)))
    }

    @Test
    fun theShareSheetGetsTheCopyAndNothingElse() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val made = copy("Henning", "Hollerbach")
        val name = fileName("${made.title} (blacked out)", "pdf")
        var started: Intent? = null
        val context =
            object : ContextWrapper(app) {
                override fun startActivity(intent: Intent) {
                    started = intent
                }
            }
        share(context, listOf(handOut(app, name) { it.writeBytes(made.pdf) }))

        val chooser = assertNotNull(started)
        assertEquals(setOf(Intent.EXTRA_INTENT), chooser.keys())
        val sent = assertNotNull(IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(setOf(Intent.EXTRA_STREAM), sent.keys())
        assertEquals("application/pdf", sent.type)
        assertNull(sent.data)
        val clip = assertNotNull(sent.clipData)
        assertEquals(1, clip.itemCount)
        assertNull(clip.description.label)
        assertNull(clip.getItemAt(0).text)

        val file = assertNotNull(IntentCompat.getParcelableExtra(sent, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(file, clip.getItemAt(0).uri)
        assertFalse("Hollerbach" in Uri.decode(file.toString()))
        assertNull(app.contentResolver.getStreamTypes(file, "image/*"))
        val shown =
            app.contentResolver.query(file, null, null, null, null)?.use { cursor ->
                cursor.moveToFirst()
                cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            }
        assertEquals("Gehaltsabrechnung 11-2026 (blacked out).pdf", shown)
        val bytes = assertNotNull(app.contentResolver.openInputStream(file)).use { it.readBytes() }
        assertContentEquals(made.pdf, bytes)
        assertEquals(setOf("Hollerbach"), leaks(payslip(), listOf("Hollerbach")))
        assertTrue(leaks(bytes, listOf("Hollerbach", "Henning")).isEmpty())
    }

    private fun Intent.keys(): Set<String> = extras?.keySet().orEmpty()
}
