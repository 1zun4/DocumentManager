package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** @agent claude-opus-5-6 */
class PeriodTest {
    private val before = LocalDate.of(2025, 12, 12)

    private fun next(title: String, after: LocalDate, subject: String? = null): String? =
        Period.of(title)?.later(title, before, after, subject)

    @Test
    fun keepsTheWayAPeriodIsWritten() {
        val nextYear = LocalDate.of(2026, 12, 11)
        assertEquals("Stromrechnung 2025-2026", next("Stromrechnung 2024-2025", nextYear))
        assertEquals("Gas 2025/26", next("Gas 2024/25", nextYear))
        assertEquals("Beitrag 2027", next("Beitrag 2026", nextYear))
        val nextMonth = LocalDate.of(2026, 1, 9)
        assertEquals("Rechnung 01-2026", next("Rechnung 12-2025", nextMonth))
        assertEquals("Rechnung 2026-01", next("Rechnung 2025-12", nextMonth))
        assertEquals("Rechnung Januar 2026", next("Rechnung Dezember 2025", nextMonth))
        assertEquals("Invoice Jan 2026", next("Invoice Dec 2025", nextMonth))
        assertEquals("Umsatzsteuer Q1 2026", next("Umsatzsteuer Q4 2025", LocalDate.of(2026, 3, 10)))
    }

    @Test
    fun theLettersOwnPeriodWins() {
        val after = LocalDate.of(2026, 12, 11)
        val subject = "Stromrechnung für die Zeit vom 01.01.2026 bis 11.11.2026"
        assertEquals("Stromrechnung 2026", next("Stromrechnung 2024-2025", after, subject))
        assertNull(next("Betriebskosten 2024", after, "Betriebskosten 2023"))
    }

    @Test
    fun aDateOrANumberIsNoPeriod() {
        assertNull(Period.of("Mieterhöhung zum 01.02.2026"))
        assertNull(Period.of("Rechnung 10398"))
    }
}
