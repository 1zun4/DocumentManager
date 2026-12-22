package net.ccbluex.documentmanager.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.set
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.payment.PaymentCode
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class RecognizerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val payment =
        Payment(
            "Stadtwerke Beispiel GmbH",
            Iban.parse("DE89370400440532013000"),
            amount = Amount(4210),
            reference = "RG 1",
        )

    @Test
    fun readsTextAndPaymentCodeWithoutDownloads() = runBlocking {
        val reading = Recognizer().use { it.read(context, letter()) }
        assertContains(reading.page.text, "Rechnung Dezember 2026")
        assertEquals(payment, reading.page.code)
        val line = assertNotNull(reading.recognition).lines.first { "Rechnung" in it.text }
        assertEquals(1240, reading.recognition.width)
        assertEquals(listOf("Rechnung", "Dezember", "2026"), line.words.map { it.text })
        assertEquals(100f, line.words.first().start.x, 25f)
        assertEquals(line.words.first().start.y, line.words.last().end.y, 5f)
    }

    @Test
    fun keepsTheTextAPdfAlreadyHas() = runBlocking {
        val reading = Recognizer().use { it.read(context, letter(), known = "from the PDF") }
        assertEquals("from the PDF", reading.page.text)
        assertEquals(payment, reading.page.code)
        assertNull(reading.recognition)
    }

    private fun letter(): File {
        val page = createBitmap(1240, 1754)
        val canvas = Canvas(page)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 44f }
        canvas.drawText("Rechnung Dezember 2026", 100f, 200f, paint)
        canvas.drawText("Bitte bis zum 15.01.2027 zahlen", 100f, 300f, paint)
        canvas.drawBitmap(code(), 800f, 1300f, null)
        val file = File(context.cacheDir, "letter.jpg")
        file.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return file
    }

    private fun code(): Bitmap {
        val matrix = QRCodeWriter().encode(assertNotNull(PaymentCode.encode(payment)), BarcodeFormat.QR_CODE, 320, 320)
        val bitmap = createBitmap(320, 320)
        for (x in 0 until 320) for (y in 0 until 320) bitmap[x, y] = if (matrix[x, y]) Color.BLACK else Color.WHITE
        return bitmap
    }
}
