package net.ccbluex.documentmanager.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.ccbluex.documentmanager.pdf.open
import net.ccbluex.documentmanager.pdf.sample
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class LettersTest {
    private fun find(text: String): List<Area> =
        open(sample()) { document -> (0 until document.numberOfPages).flatMap { Letters(document, it).find(text) } }

    @Test
    fun findsTextWhereItStands() {
        assertEquals(listOf(0, 1, 2), find("LAZY dog").map { it.page })
        assertEquals(emptyList(), find("Page 4"))
        val match = find("page 2").single()
        val place = match.bounds.single()
        assertEquals(1, match.page)
        assertEquals(72f, place.left, 1f)
        assertTrue(place.top in 66f..73f && place.bottom in 82f..88f, "$place holds the line at 82")
    }

    @Test
    fun findsTextThatRunsOverTwoLines() {
        val lines = find("Page 3 The quick").single().bounds
        assertEquals(2, lines.size)
        assertTrue(lines[0].bottom < lines[1].centerY())
    }
}
