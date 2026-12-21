package net.ccbluex.documentmanager.payment

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** @agent claude-opus-5-5 */
class AmountTest {
    @Test
    fun `reads german and english number formats`() {
        assertEquals(5495, Amount.parse("54,95")?.cents)
        assertEquals(123456, Amount.parse("1.234,56 €")?.cents)
        assertEquals(123456, Amount.parse("1,234.56")?.cents)
        assertEquals(123400, Amount.parse("1.234")?.cents)
        assertEquals(5490, Amount.parse("54.9")?.cents)
        assertEquals(5400, Amount.parse("54")?.cents)
        assertEquals(-1999, Amount.parse("-19,99")?.cents)
        assertNull(Amount.parse("none"))
    }

    @Test
    fun `round trips the paperless monetary format`() {
        val amount = Amount(5495, "EUR")
        assertEquals("EUR54.95", amount.paperless)
        assertEquals(amount, Amount.paperless("EUR54.95"))
        assertEquals(Amount(705, "CHF"), Amount.paperless("CHF7.05"))
        assertEquals("EUR-0.50", Amount(-50).paperless)
    }
}
