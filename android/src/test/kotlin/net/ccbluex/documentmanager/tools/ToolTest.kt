package net.ccbluex.documentmanager.tools

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** @agent claude-opus-5-6 */
class ToolTest {
    private val endings = listOf(" (smaller)", " (black and white)", " (blacked out)")

    @Test
    fun `a copy says what it is, and a copy of a copy only the last`() {
        assertEquals("Strom (smaller)", renamed("Strom", " (smaller)", endings))
        assertEquals("Strom (black and white)", renamed("Strom (smaller)", " (black and white)", endings))
        assertEquals("Strom (smaller)", renamed("Strom (smaller)", " (smaller)", endings))
        assertEquals("Strom (Keller) (smaller)", renamed("Strom (Keller)", " (smaller)", endings))
    }
}
