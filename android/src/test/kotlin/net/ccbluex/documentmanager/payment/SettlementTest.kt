package net.ccbluex.documentmanager.payment

import java.time.LocalDate
import kotlin.test.assertEquals
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import org.junit.jupiter.api.Test

/** @agent claude-opus-5-6 */
class SettlementTest {
    private val may = LocalDate.of(2027, 5, 3)
    private val june = LocalDate.of(2027, 6, 1)
    private val bill = Details(title = "Strom", payment = Payment("Stadtwerke", null))

    private fun settlement(day: LocalDate?, isCorrection: Boolean = false) =
        Settlement("home", "Strom", "Strom", day?.toEpochDay(), isCorrection)

    @Test
    fun `keeps the day another phone already stored`() {
        assertEquals(may, settlement(june).applied(bill.paid(may)).paidOn)
        assertEquals(june, settlement(june).applied(bill).paidOn)
    }

    @Test
    fun `changes the day or the mark when asked to`() {
        assertEquals(june, settlement(june, isCorrection = true).applied(bill.paid(may)).paidOn)
        assertEquals(bill, settlement(null, isCorrection = true).applied(bill.paid(may)))
    }

    @Test
    fun `shows a bill as paid while it waits for the connection`() {
        val contents =
            Contents(listOf(Document("Strom", "a.pdf", details = bill), Document("Gas", "b.pdf", details = bill)))
        val waiting = contents.settled(listOf(settlement(may)))
        assertEquals(listOf("Gas"), waiting.unpaid.map { it.id })
        assertEquals(may, waiting.document("Strom")?.details?.paidOn)
    }

    @Test
    fun `answers whether a bill from before the app is paid`() {
        val read = bill.copy(isPaid = true, isAssumed = true)
        assertEquals(bill, settlement(null).applied(read))
        assertEquals(bill.copy(isPaid = true), settlement(null).copy(isPaid = true).applied(read))
        assertEquals(bill.paid(may), settlement(may).applied(read))
    }

    @Test
    fun `survives being handed to the worker`() {
        assertEquals(settlement(may), Settlement.parse(settlement(may).text))
    }
}
