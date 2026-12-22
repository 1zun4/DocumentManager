package net.ccbluex.documentmanager.edit

import java.time.LocalDate
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.documentmanager.number
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Payment
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

/** @agent claude-opus-5-6 */
class TransferTest {
    private val locale = Locale.getDefault()

    @AfterEach fun restore() = Locale.setDefault(locale)

    @Test
    fun `keeps the currency of an amount nobody touched`() {
        val payment = Payment("Swiss Post", null, amount = Amount(12000, "CHF"))
        assertEquals(payment, Transfer.of(payment).payment())
    }

    @Test
    fun `keeps amounts in the notation of every phone`() {
        listOf("de-DE", "en-US", "de-CH", "fr-FR", "ar-EG", "hi-IN").forEach { tag ->
            Locale.setDefault(Locale.forLanguageTag(tag))
            listOf(5L, 123456789, -1999).forEach { cents ->
                val payment = Payment("Swiss Post", null, amount = Amount(cents, "CHF"))
                assertEquals(payment, Transfer.of(payment).payment(), tag)
            }
        }
    }

    @Test
    fun `writes numbers the way the phone does, without thousands separator`() {
        Locale.setDefault(Locale.GERMANY)
        assertEquals("1234,50", Amount(123450).number())
        Locale.setDefault(Locale.US)
        assertEquals("1234.50", Amount(123450).number())
    }

    @Test
    fun `keeps a due date or a reference entered on its own`() {
        val due = LocalDate.of(2027, 1, 15)
        assertEquals(due, Transfer(due = due).payment()?.due)
        assertEquals("RG 9988", Transfer(reference = " RG 9988 ").payment()?.reference)
        assertNull(Transfer(currency = "CHF").payment())
    }

    @Test
    fun `refuses what it would have to drop`() {
        assertFalse(Transfer(iban = "DE89 3704 0044 0532 0130 01").isValid)
        assertTrue(Transfer(iban = "DE89 3704 0044 0532 0130 00", amount = "1.234,50").isValid)
        assertFalse(Transfer(amount = "120 USD").isValid)
        assertFalse(Transfer(amount = "$120").isValid)
        assertFalse(Transfer(amount = ",").isValid)
        assertTrue(Transfer().isValid)
    }
}
