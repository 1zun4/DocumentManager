package net.ccbluex.documentmanager.paperless

import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.scan.writePdf
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assumptions.assumeTrue

/** @agent claude-opus-5-5 */
class PaperlessLiveTest {
    private val address = System.getenv("PAPERLESS_TEST_URL")

    private fun page(lines: List<String>): ByteArray {
        val image = BufferedImage(1240, 1754, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.color = Color.WHITE
        graphics.fillRect(0, 0, image.width, image.height)
        graphics.color = Color.BLACK
        graphics.font = Font(Font.SANS_SERIF, Font.PLAIN, 36)
        lines.forEachIndexed { index, line -> graphics.drawString(line, 120, 200 + index * 60) }
        graphics.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
    }

    @Test
    fun `uploads a scan with its details and reads it back`() =
        runBlocking<Unit> {
            assumeTrue(address != null, "PAPERLESS_TEST_URL is not set")
            val client = OkHttpClient()
            val token =
                Paperless.signIn(
                    checkNotNull(address),
                    System.getenv("PAPERLESS_TEST_USERNAME").orEmpty(),
                    System.getenv("PAPERLESS_TEST_PASSWORD").orEmpty(),
                    client,
                )
            val paperless = Paperless(address, token, client)
            val run = UUID.randomUUID().toString().take(8)
            val header = paperless.createTag("Business $run", null)
            val project = paperless.createTag("Telekom $run", header.id)
            val correspondent = paperless.createCorrespondent("Telekom $run")
            val fields = Fields.of(paperless)
            val payment =
                Payment(
                    recipient = "Telekom Deutschland GmbH",
                    iban = Iban.parse("DE89370400440532013000"),
                    amount = Amount(5495),
                    reference = "RG $run",
                    due = LocalDate.of(2027, 1, 15),
                )
            val pdf = pdf(listOf("Telekom Deutschland GmbH", "Rechnung $run", "Betrag 54,95 EUR"))
            val task =
                paperless.upload(
                    pdf,
                    "scan-$run.pdf",
                    Upload(
                        title = "Rechnung $run",
                        created = "2026-12-03",
                        correspondent = correspondent.id,
                        documentType = null,
                        tags = listOf(project.id),
                        customFields = fields.ids(Field.of(payment, Contact("Telekom", "+49 800 3301000"))),
                    ),
                )
            val state = finished(paperless, task)
            assertEquals("success", state?.status, "task ended with ${state?.result}")
            val id = state?.documents?.single() ?: error("no document id")

            val document = paperless.document(id)
            assertEquals("Rechnung $run", document.title)
            assertEquals("2026-12-03", document.created)
            assertEquals(correspondent.id, document.correspondent)
            assertTrue(header.id in document.tags && project.id in document.tags, "tags ${document.tags}")
            assertEquals(payment, fields.payment(document))
            assertEquals(Contact("Telekom", "+49 800 3301000"), fields.contact(document))
            assertTrue(paperless.documents(project.id).any { it.id == id })
            paperless.suggestions(id)
            val download = File.createTempFile("paperless", ".pdf")
            paperless.download(id, download)
            assertEquals("%PDF", download.readBytes().copyOf(4).decodeToString())
            download.delete()
        }

    private suspend fun finished(paperless: Paperless, task: String): Task? {
        repeat(90) {
            val state = paperless.task(task)
            if (state?.isDone == true) return state
            delay(2000)
        }
        return paperless.task(task)
    }

    private fun pdf(lines: List<String>): ByteArray =
        ByteArrayOutputStream().also { writePdf(listOf(page(lines)), it) }.toByteArray()
}
