package net.ccbluex.documentmanager.payment

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** @agent claude-opus-5-5 */
class IbanTest {
    @Test
    fun `accepts a valid iban written with spaces and lowercase`() {
        val iban = Iban.parse("de89 3704 0044 0532 0130 00")
        assertEquals("DE89370400440532013000", iban?.value)
        assertEquals("DE89 3704 0044 0532 0130 00", iban?.grouped)
    }

    @Test
    fun `rejects a misread digit`() {
        assertNull(Iban.parse("DE89 3704 0044 0532 0130 01"))
    }

    @Test
    fun `rejects text that is not an iban`() {
        assertNull(Iban.parse("Kundennummer 123456"))
    }
}
