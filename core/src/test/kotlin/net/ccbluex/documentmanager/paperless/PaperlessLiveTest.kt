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
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document as Item
import net.ccbluex.documentmanager.archive.DocumentGoneException
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.scan.writePdf
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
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

    private val run = UUID.randomUUID().toString().take(8)

    private suspend fun signedIn(): Paperless {
        assumeTrue(address != null, "PAPERLESS_TEST_URL is not set")
        val client = OkHttpClient()
        val user = System.getenv("PAPERLESS_TEST_USERNAME").orEmpty()
        val password = System.getenv("PAPERLESS_TEST_PASSWORD").orEmpty()
        val key = token ?: Paperless.signIn(checkNotNull(address), user, password, client).also { token = it }
        return Paperless(checkNotNull(address), key, client)
    }

    @Test
    fun `uploads a scan with its details and reads it back`() =
        runBlocking<Unit> {
            val paperless = signedIn()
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
            assertEquals(true, state?.isSuccess, "task ended with ${state?.result}")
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
            assertEquals("%PDF", paperless.file(id).bytes.copyOf(4).decodeToString())
        }

    @Test
    fun `a changed PDF costs no tag, field, note or number`() =
        runBlocking<Unit> {
            val paperless = signedIn()
            val archive = PaperlessArchive(paperless, "Paperless")
            val details = Details("Vertrag $run", LocalDate.of(2026, 12, 3), "Telekom $run", "Vertrag $run")
            val saved = archive.filed(listOf("Business $run", "Telekom $run"), details, pdf(listOf("First $run")))
            val second = paperless.createTag("Steuer $run", null)
            val own = paperless.createCustomField("Contract $run", "string")
            val empty = paperless.createCustomField("Empty $run", "date")
            val before = paperless.document(saved.id.toInt())
            val number = (System.currentTimeMillis() / 10) % 1_000_000_000
            paperless.update(
                before.id,
                buildJsonObject {
                    put("tags", JsonArray((before.tags + second.id).map(::JsonPrimitive)))
                    put("archive_serial_number", number)
                    val fields = mapOf(own.id to JsonPrimitive("K-4711"), empty.id to JsonNull)
                    put("custom_fields", paperless.fields(emptyList(), fields))
                },
            )
            paperless.addNote(before.id, "first note")
            paperless.addNote(before.id, "second note")
            val old = paperless.document(before.id)
            val signed = File.createTempFile("signed", ".pdf").apply { writeBytes(pdf(listOf("Signed $run"))) }
            val updated = settled { archive.replace(saved, signed, "signed $run") }
            assertEquals(updated, archive.replace(saved, signed, "signed $run"))
            signed.delete()
            val paid = archive.update(updated) { it.copy(payment = Payment("Telekom", null), isPaid = true) }
            val new = paperless.document(updated.id.toInt())

            assertEquals(old.title to old.created, new.title to new.created)
            assertEquals(old.correspondent to old.documentType, new.correspondent to new.documentType)
            assertEquals(old.tags.toSet(), new.tags.toSet())
            assertEquals(number, new.archiveNumber)
            assertEquals(old.notes.map { it.note }.toSet(), new.notes.map { it.note }.toSet())
            assertEquals(old.owner to old.permissions, new.owner to new.permissions)
            assertTrue(old.customFields.all { it in new.customFields }, "${old.customFields} ${new.customFields}")
            assertTrue(paid.details.isPaid)
            assertTrue("Signed $run".filterNot { it == ' ' } in new.content.filterNot { it == ' ' }, new.content)
            if (new.id != old.id) assertTrue(archive.trash().any { it.id == saved.id })
        }

    private fun file(bytes: ByteArray): File =
        File.createTempFile("paperless", ".pdf").apply {
            deleteOnExit()
            writeBytes(bytes)
        }

    @Test
    fun `undo brings the earlier file back and keeps what changed since`() =
        runBlocking<Unit> {
            val paperless = signedIn()
            val archive = PaperlessArchive(paperless, "Paperless")
            val payment = Payment("Schule", null, amount = Amount(1200))
            val reminder = Reminder(LocalDate.of(2027, 1, 10), "Abgeben")
            val details = Details("Zettel $run", payment = payment, reminder = reminder)
            val saved = archive.filed(listOf("Schule $run"), details, pdf(listOf("Clean $run")))
            paperless.addNote(saved.id.toInt(), "keep me")
            val clean = file(archive.read(saved))
            val signed = file(pdf(listOf("Signed $run")))
            val changed = settled { archive.replace(saved, signed, "signed $run") }
            val paid = archive.update(changed) { it.copy(title = "Schwimmen $run", isPaid = true) }
            val earlier = archive.earlier(paid).single()
            assertEquals(paid.id, earlier.earlierOf)
            assertContentEquals(clean.readBytes(), archive.read(earlier))

            val back = settled { archive.revert(paid, clean, "undo $run") }
            assertContentEquals(clean.readBytes(), archive.read(back))
            assertEquals(saved.id, back.id)
            assertEquals(listOf("Schule $run"), back.project)
            val kept =
                back.details.run { copy(added = null) to paperless.document(back.id.toInt()).notes.map { it.note } }
            assertEquals(
                details.copy(title = "Schwimmen $run", isPaid = true, created = kept.first.created),
                kept.first,
            )
            assertEquals(listOf("keep me"), kept.second)
            listOf(saved, changed).forEach { assertEquals(back.id, archive.current(it).id) }

            val undone = archive.trash().single { it.earlierOf == back.id }
            assertEquals("Schwimmen $run", undone.title)
            val again = settled { archive.revert(back, file(archive.read(undone)), "again $run") }
            assertTrue("Signed" in paperless.document(again.id.toInt()).content)
            assertEquals(payment to reminder, again.details.payment to again.details.reminder)
            assertTrue(archive.earlier(again).isNotEmpty())
        }

    @Test
    fun `a version can be filed as a document of its own`() =
        runBlocking<Unit> {
            val paperless = signedIn()
            val archive = PaperlessArchive(paperless, "Paperless")
            val saved = archive.filed(emptyList(), Details("Form $run"), pdf(listOf("Blank $run")))
            val filled = settled { archive.replace(saved, file(pdf(listOf("Filled $run"))), "filled $run") }
            val version = archive.earlier(filled).single()
            val copy = archive.restore(version)
            assertTrue(copy.id != filled.id && copy.deleted == null)
            assertEquals(copy.id, archive.update(copy) { it.copy(title = "Blank form $run") }.id)
            assertEquals("Form $run", archive.current(filled).title)
            val texts = listOf(copy, filled).map { paperless.document(it.id.toInt()).content }
            assertTrue("Blank" in texts[0] && "Filled" in texts[1], "$texts")
        }

    @Test
    fun `changes made elsewhere stay and deleted documents go`() =
        runBlocking<Unit> {
            val paperless = signedIn()
            val journal = File.createTempFile("paperless", ".json").apply { delete() }
            val archive = PaperlessArchive(paperless, "Paperless", journal)
            val first = archive.filed(emptyList(), Details("One $run"), pdf(listOf("One $run")))
            val second = archive.filed(emptyList(), Details("Two $run"), pdf(listOf("Two $run")))
            assertTrue(archive.load().documents.map { it.id }.containsAll(listOf(first.id, second.id)))
            paperless.update(first.id.toInt(), JsonObject(mapOf("title" to JsonPrimitive("Web $run"))))
            val updated = archive.update(first) { it.copy(type = "Rechnung $run") }
            assertEquals("Web $run" to "Rechnung $run", updated.details.title to updated.details.type)

            paperless.delete(second.id.toInt())
            val contents = PaperlessArchive(signedIn(), "Paperless", journal).load()
            assertEquals("Web $run", contents.document(first.id)?.title)
            assertEquals(null, contents.document(second.id))
            val gone = archive.trash().single { it.id == second.id }
            assertTrue(gone.deleted != null && gone.title == "Two $run")
            assertEquals(null, archive.restore(gone).deleted)
            val again = PaperlessArchive(signedIn(), "Paperless", journal).load()
            assertEquals("Two $run", again.document(second.id)?.title)
            journal.delete()
        }

    @Test
    fun `recognises a repeated delivery and tells a refusal`() =
        runBlocking<Unit> {
            val archive = PaperlessArchive(signedIn(), "Paperless")
            val bytes = pdf(listOf("Repeated $run"))
            val saved = archive.filed(emptyList(), Details("Repeated $run"), bytes, "key")
            assertEquals(saved.id, archive.save(emptyList(), Details("Repeated $run"), bytes, "key").id)
            val broken = "%PDF-1.4 $run".toByteArray()
            val failure = assertFailsWith<ServiceException> { archive.filed(emptyList(), Details("Broken"), broken) }
            assertEquals(Refusal.OTHER, failure.refusal)
            assertFailsWith<DocumentGoneException> { archive.read(Item("999999", "x.pdf")) }
        }

    @Test
    fun `opens a photo as PDF and hands out the photo`() =
        runBlocking<Unit> {
            val paperless = signedIn()
            val archive = PaperlessArchive(paperless, "Paperless")
            val upload = Upload("Photo $run", null, null, null, emptyList(), emptyMap())
            val photo = page(listOf("Photo $run"))
            val id = finished(paperless, paperless.upload(photo, "photo $run.jpg", upload))?.documents?.single()
            val document = archive.load().documents.single { it.id == "$id" }

            assertTrue(document.isPdf, document.name)
            assertEquals("%PDF", archive.read(document).copyOf(4).decodeToString())
            val original = archive.original(document)
            assertContentEquals(photo, original.bytes)
            assertTrue(original.name.endsWith(".jpg"), original.name)
        }

    @Test
    fun `keeps a due date without a payee and a long reference`() =
        runBlocking<Unit> {
            val archive = PaperlessArchive(signedIn(), "Paperless")
            val due = Payment("", null, due = LocalDate.of(2027, 1, 15))
            val saved = archive.filed(emptyList(), Details("Due $run", payment = due), pdf(listOf("Due $run")))
            assertEquals(due, saved.details.payment)
            val long = due.copy(reference = "RG 4711 ".repeat(18).take(140).trim())
            val updated = archive.update(saved) { it.copy(payment = long) }
            assertEquals(long, updated.details.payment)
            assertEquals(due, archive.update(updated) { it.copy(payment = due) }.details.payment)
        }

    private suspend fun PaperlessArchive.filed(
        project: List<String>,
        details: Details,
        pdf: ByteArray,
        key: String = UUID.randomUUID().toString(),
    ): Item = settled { save(project, details, pdf, key) }

    private suspend fun <T> settled(ask: suspend () -> T): T {
        repeat(90) {
            try {
                return ask()
            } catch (_: StillWorkingException) {
                delay(2000)
            }
        }
        return ask()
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

    private companion object {
        var token: String? = null
    }
}
