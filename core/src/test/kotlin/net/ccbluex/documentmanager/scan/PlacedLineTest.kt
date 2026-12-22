package net.ccbluex.documentmanager.scan

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** @agent claude-opus-5-6 */
class PlacedLineTest {
    private val columns =
        listOf(
            line("Kunde", 1200, 100),
            line("Datum", 1200, 150),
            line("Erika Muster", 100, 100),
            line("Teichstraße 2", 100, 150),
            line("0871", 1500, 101),
            line("21.12.2026", 1500, 149),
            line("Wir berechnen Ihnen die Arbeiten im Flur und im Treppenhaus.", 100, 250),
        )

    @ParameterizedTest
    @ValueSource(doubles = [0.0, 5.0, -8.0])
    fun putsColumnsBackIntoRows(degrees: Double) {
        val rows =
            """
            Erika Muster   Kunde   0871
            Teichstraße 2   Datum   21.12.2026
            Wir berechnen Ihnen die Arbeiten im Flur und im Treppenhaus.
            """
                .trimIndent()
        assertEquals(rows, rows(columns.map { it.turned(Math.toRadians(degrees)) }))
    }

    @Test
    fun copesWithNothing() {
        assertEquals("", rows(emptyList()))
    }

    private fun line(text: String, x: Int, y: Int): PlacedLine =
        PlacedLine(text, x.toFloat(), y.toFloat(), x + text.length * 16f, y.toFloat(), 30f)

    private fun PlacedLine.turned(angle: Double): PlacedLine {
        fun x(x: Float, y: Float) = (x * cos(angle) - y * sin(angle)).toFloat()
        fun y(x: Float, y: Float) = (x * sin(angle) + y * cos(angle)).toFloat()
        return PlacedLine(text, x(left, leftY), y(left, leftY), x(right, rightY), y(right, rightY), height)
    }
}
