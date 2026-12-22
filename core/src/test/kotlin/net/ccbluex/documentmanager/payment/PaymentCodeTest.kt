package net.ccbluex.documentmanager.payment

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** @agent claude-opus-5-5 */
class PaymentCodeTest {
    private val code =
        listOf(
                "BCD",
                "002",
                "1",
                "SCT",
                "COBADEFFXXX",
                "Telekom Deutschland GmbH",
                "DE89370400440532013000",
                "EUR54.95",
                "",
                "",
                "Kd-Nr 123456 RG 9988",
            )
            .joinToString("\r\n")

    @Test
    fun `reads an epc qr code`() {
        val payment = PaymentCode.parse(code)
        assertEquals("Telekom Deutschland GmbH", payment?.recipient)
        assertEquals("DE89370400440532013000", payment?.iban?.value)
        assertEquals("COBADEFFXXX", payment?.bic)
        assertEquals(Amount(5495), payment?.amount)
        assertEquals("Kd-Nr 123456 RG 9988", payment?.reference)
    }

    @Test
    fun `reads a bezahlcode`() {
        val payment =
            PaymentCode.parse(
                "bank://singlepaymentsepa?name=Telekom%20Deutschland%20GmbH&iban=DE89370400440532013000" +
                    "&bic=COBADEFFXXX&amount=42,10&reason=4711081500"
            )
        assertEquals("Telekom Deutschland GmbH", payment?.recipient)
        assertEquals("DE89370400440532013000", payment?.iban?.value)
        assertEquals("COBADEFFXXX", payment?.bic)
        assertEquals(Amount(4210), payment?.amount)
        assertEquals("4711081500", payment?.reference)
    }

    @Test
    fun `ignores other qr codes`() {
        assertNull(PaymentCode.parse("https://example.com"))
    }

    @Test
    fun `reads a BezahlCode with a bare percent sign`() {
        val payment =
            PaymentCode.parse(
                "bank://singlepaymentsepa?name=Meier&iban=DE89370400440532013000&amount=12,50&reason=Rabatt 5%"
            )
        assertEquals(Amount(1250), payment?.amount)
        assertEquals("Rabatt 5%", payment?.reference)
    }

    @Test
    fun `writes what it reads`() {
        val payment =
            Payment(
                recipient = "Telekom Deutschland GmbH",
                iban = Iban.parse("DE89370400440532013000"),
                bic = "COBADEFFXXX",
                amount = Amount(5495),
                reference = "Kd-Nr 123456 RG 9988",
                due = LocalDate.of(2027, 1, 15),
            )
        assertEquals(payment.copy(due = null), PaymentCode.encode(payment)?.let(PaymentCode::parse))
        assertEquals(code.replace("\r\n", "\n"), PaymentCode.encode(payment))
    }

    @Test
    fun `writes no code for other currencies`() {
        val payment = Payment("Swiss Post", Iban.parse("DE89370400440532013000"), amount = Amount(12000, "CHF"))
        assertNull(PaymentCode.encode(payment))
        assertEquals("SCT", PaymentCode.encode(payment.copy(amount = null))?.lines()?.get(3))
    }

    @Test
    fun `puts a creditor reference into the structured field`() {
        val payment = Payment("Stadtwerke", Iban.parse("DE89370400440532013000"), reference = "RF18539007547034")
        assertEquals("RF18539007547034", PaymentCode.encode(payment)?.lines()?.get(9))
    }
}
