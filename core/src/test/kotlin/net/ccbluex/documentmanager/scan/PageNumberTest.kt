package net.ccbluex.documentmanager.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** @agent claude-opus-5-5 */
class PageNumberTest {
    @Test
    fun `finds printed page numbers`() {
        assertEquals(PageNumber(2, 3), PageNumber.find("Kundennummer 1\nSeite 2 von 3"))
        assertEquals(PageNumber(1, 2), PageNumber.find("Page 1 of 2"))
        assertEquals(PageNumber(2, 2), PageNumber.find("Blatt: 2/2"))
        assertEquals(PageNumber(4, null), PageNumber.find("seite 4"))
    }

    @Test
    fun `prefers a number with a total and ignores impossible ones`() {
        assertEquals(PageNumber(3, 4), PageNumber.find("siehe Seite 7\nSeite 3 von 4"))
        assertNull(PageNumber.find("Seite 5 von 2"))
        assertNull(PageNumber.find("Rechnung 2026/12"))
    }
}
