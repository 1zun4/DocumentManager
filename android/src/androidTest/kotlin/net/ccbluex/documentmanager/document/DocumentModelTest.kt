package net.ccbluex.documentmanager.document

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Backlog
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Directory
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.FolderArchive
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.edit.EditModel
import net.ccbluex.documentmanager.edit.Form
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.pdf.invoice
import net.ccbluex.documentmanager.pdf.jpeg
import net.ccbluex.documentmanager.pdf.scan
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class DocumentModelTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val id = UUID.randomUUID().toString()
    private val folder = File(app.cacheDir, "test-$id").apply { mkdirs() }
    private val archive = FolderArchive(Directory(folder.toPath()))
    private val library = Library(id, "Haushalt", Location.WebDav("http://localhost:1/", "", ""))
    private lateinit var shelf: Shelf

    @Before
    fun setUp() = runBlocking {
        app.settings.updateData { it.copy(libraries = it.libraries + library) }
        shelf = app.shelves().first { it.library.id == id }
        shelf.connect(library, archive)
    }

    @After
    fun tearDown() = runBlocking {
        app.remove(library)
        folder.deleteRecursively()
        Unit
    }

    private fun day(offset: Long): String =
        LocalDate.now().plusDays(offset).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))

    private suspend fun letter(vararg lines: String): Document {
        val address = listOf("Musterwerk GmbH, Am Deich 4, 43711 Musterau", "Frau", "Erika Muster", "Teichweg 2")
        val head = address + "43712 Musterau" + "Datum: ${day(-4)}"
        return read("Scan_0070.jpg", scan(head + lines).jpeg())
    }

    private suspend fun read(name: String, bytes: ByteArray): Document {
        File(folder, name).writeBytes(bytes)
        assertTrue(Backlog(app) { listOf(shelf) }.work(id))
        return withTimeout(10_000) { shelf.contents.mapNotNull { it?.documents?.singleOrNull { it.isRead } }.first() }
    }

    @Test
    fun aBillThatIsNoneStaysThatWay() = runBlocking {
        val bill = read("Scan_0070.pdf", invoice(LocalDate.now().plusDays(3)))
        val payment = assertNotNull(bill.details.payment)
        val model = DocumentModel(app, id, bill.id)

        model.dropPayment()
        withTimeout(10_000) { while (model.message == null) delay(20) }
        val stored = archive.load().documents.single().details
        assertNull(stored.payment)
        assertEquals(bill.title to "Musterwerk", stored.title to stored.correspondent)

        model.message?.action?.invoke()
        withTimeout(10_000) { shelf.contents.first { it?.document(bill.id)?.details?.payment == payment } }
        assertTrue(archive.load().documents.single().details.isBare)
    }

    @Test
    fun theFormShowsThePaymentAndOnlySavingKeepsIt() = runBlocking {
        val request = arrayOf("Rechnungsbetrag 119,00 EUR", "Bitte zahlen Sie bis zum ${day(9)}")
        val bill = letter("Rechnung 4711", "Hallo Frau Muster,", *request, "IBAN DE89 3704 0044 0532 0130 00")
        assertNull(bill.details.payment)
        val model = EditModel(app, id, bill.id)
        val form = Form.of(assertNotNull(model.document))
        assertEquals("Musterwerk" to Amount(11900), form.correspondent to form.transfer?.payment()?.amount)
        assertTrue(archive.load().documents.single().details.isBare)

        model.save(form)
        withTimeout(10_000) { shelf.contents.first { it?.document(bill.id)?.isUnpaid == true } }
        assertEquals(LocalDate.now().plusDays(9), archive.load().documents.single().details.payment?.due)
    }

    @Test
    fun aScannedBillGetsItsPaymentBack() = runBlocking {
        val payment = Payment("Musterwerk", Iban.parse("DE89370400440532013000"), amount = Amount(11900))
        val pdf = File(app.cacheDir, "$id.pdf").apply { writeText("a") }
        val bill = shelf.save(emptyList(), Details("Gas", payment = payment), pdf, id)
        pdf.delete()
        val model = DocumentModel(app, id, bill.id)
        model.dropPayment()
        withTimeout(10_000) { while (model.message == null) delay(20) }
        assertNull(archive.load().documents.single().details.payment)
        model.message?.action?.invoke()
        withTimeout(10_000) { shelf.contents.first { it?.document(bill.id)?.details?.payment == payment } }
        assertEquals("Gas", archive.load().documents.single().details.title)
    }

    @Test
    fun anOldBillIsPaidWithoutADay() = runBlocking {
        val bill = read("Scan_0070.pdf", invoice(LocalDate.now().minusDays(200)))
        assertNull(bill.isPaid)
        DocumentModel(app, id, bill.id).markPaid(LocalDate.now())
        val paid =
            withTimeout(20_000) {
                shelf.contents.mapNotNull { it?.document(bill.id)?.takeIf { it.isPaid == true } }.first()
            }
        assertNull(paid.details.paidOn)
        assertEquals(bill.date, paid.countsOn)
    }

    @Test
    fun offersADateUntilItIsAnswered() = runBlocking {
        val sentence = "Bitte antworten Sie uns bis zum ${day(9)}."
        val letter = letter("Ihre Anfrage", "Guten Tag Frau Muster,", sentence)
        assertEquals(LocalDate.now().plusDays(9), letter.deadline(LocalDate.now())?.last)
        assertNull(letter.details.reminder)

        DocumentModel(app, id, letter.id).remind(null)
        val answered =
            withTimeout(10_000) { shelf.contents.mapNotNull { it?.document(letter.id)?.takeIf { !it.isRead } }.first() }
        assertEquals(Reminder(null), answered.details.reminder)
        assertNull(answered.deadline(LocalDate.now()))
        assertEquals("Musterwerk", archive.load().documents.single().details.correspondent)
    }
}
