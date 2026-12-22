package net.ccbluex.documentmanager.scan

import kotlin.math.abs
import kotlin.math.exp

/** @agent claude-opus-5-6 */
public class PlacedLine(
    public val text: String,
    public val left: Float,
    public val leftY: Float,
    public val right: Float,
    public val rightY: Float,
    public val height: Float,
) {
    internal val width: Float
        get() = (right - left).coerceAtLeast(1f)

    internal val y: Float
        get() = (leftY + rightY) / 2
}

/** @agent claude-opus-5-6 */
public fun rows(lines: List<PlacedLine>): String {
    if (lines.isEmpty()) return ""
    val reach = (lines.maxOf { it.y } - lines.minOf { it.y }).coerceAtLeast(1f) / 10
    val slopes = lines.associateWith { slope(it, lines, reach) }
    val rows = mutableListOf<MutableList<PlacedLine>>()
    lines
        .sortedBy { it.left }
        .forEach { line ->
            val slope = slopes.getValue(line)
            val row =
                rows
                    .filter { it.last().right <= line.left + line.height }
                    .minByOrNull { offset(it.last(), line, slope) }
                    ?.takeIf { offset(it.last(), line, slope) < minOf(it.last().height, line.height) * 0.55f }
            if (row == null) rows += mutableListOf(line) else row += line
        }
    val middle = lines.map { it.left }.average().toFloat()
    return rows
        .sortedBy { row ->
            val line = row.maxBy { it.width }
            line.y + slopes.getValue(line) * (middle - (line.left + line.right) / 2)
        }
        .joinToString("\n") { row -> row.joinToString("   ") { it.text } }
}

/** @agent claude-opus-5-6 */
private fun offset(last: PlacedLine, next: PlacedLine, slope: Float): Float =
    abs(last.rightY + slope * (next.left - last.right) - next.leftY)

/** @agent claude-opus-5-6 */
private fun slope(line: PlacedLine, lines: List<PlacedLine>, reach: Float): Float {
    var sum = 0f
    var weights = 0f
    lines.forEach { other ->
        val distance = (other.y - line.y) / reach
        val weight = other.width * other.width * exp(-distance * distance)
        sum += weight * (other.rightY - other.leftY) / other.width
        weights += weight
    }
    return sum / weights
}
