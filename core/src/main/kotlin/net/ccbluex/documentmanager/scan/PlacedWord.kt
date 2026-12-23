package net.ccbluex.documentmanager.scan

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

/** @agent claude-opus-5-6 */
@Serializable
public data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    public val width: Float
        get() = right - left

    public val height: Float
        get() = bottom - top

    internal val middle: Float
        get() = (top + bottom) / 2

    public infix fun union(other: Area): Area =
        Area(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))

    internal fun across(other: Area): Float = min(right, other.right) - max(left, other.left)

    internal fun down(other: Area): Float = min(bottom, other.bottom) - max(top, other.top)

    internal fun isBeside(other: Area): Boolean = down(other) >= min(height, other.height) / 2

    internal fun covers(word: Area): Boolean = down(word) >= word.height / 2 && across(word) >= word.width / 5

    internal fun offLine(y: Float): Float = max(0f, abs(y - middle) - height / 2)

    internal fun offColumn(x: Float): Float = max(0f, max(left - x, x - right))
}

/** @agent claude-opus-5-6 */
public data class PlacedWord(val text: String, val area: Area)

/** @agent claude-opus-5-6 */
public data class Stroke(val startX: Float, val startY: Float, val endX: Float, val endY: Float) {
    internal val area: Area
        get() = Area(min(startX, endX), min(startY, endY), max(startX, endX), max(startY, endY))
}

/** @agent claude-opus-5-6 */
public fun List<PlacedWord>.box(stroke: Stroke, reach: Float): Area {
    val drawn = stroke.area
    val near = map { it.area }.filter { it.across(drawn) > -reach }
    val start = near.line(stroke.startX, stroke.startY, reach)
    val end = near.line(stroke.endX, stroke.endY, reach)
    val row = start?.let(near::row).orEmpty()
    val isLevel = abs(stroke.endY - stroke.startY) <= reach * 0.7f
    return when {
        start == null && end == null -> drawn.atLeast(reach)
        start != null && (isLevel || end in row) -> row.along(stroke, start, reach)
        else -> near.around(drawn, listOfNotNull(start, end), reach)
    }
}

/** @agent claude-opus-5-6 */
private fun List<Area>.line(x: Float, y: Float, reach: Float): Area? = filter {
    it.offLine(y) <= reach
}
    .minWithOrNull(compareBy({ it.offLine(y) }, { it.offColumn(x) }, { it.height }))

/** @agent claude-opus-5-6 */
private fun List<Area>.row(start: Area): List<Area> {
    val words = filter { it.height <= start.height * 2 }.sortedBy { it.left }
    val at = words.indexOf(start)
    fun follow(words: List<Area>) =
        words.fold(listOf(start)) { row, word -> if (word.isBeside(row.last())) row + word else row }
    return follow(words.drop(at + 1)) + follow(words.take(at).reversed()).drop(1)
}

/** @agent claude-opus-5-6 */
private fun List<Area>.along(stroke: Stroke, line: Area, reach: Float): Area {
    val drawn = stroke.area
    val passed = filter { word ->
        val isStart = stroke.startX in word.left..word.right
        val across = word.across(drawn)
        across > 0 && (isStart || across >= min(word.width / 2, reach))
    }
    if (passed.isEmpty()) return Area(drawn.left, line.top, drawn.right, line.bottom)
    fun edge(finger: Float, word: Float): Float {
        val slack = if (finger == stroke.startX) reach * 2 else reach
        return if (abs(word - finger) <= slack) word else finger
    }
    return Area(
        edge(drawn.left, passed.minOf { it.left }),
        passed.minOf { it.top },
        edge(drawn.right, passed.maxOf { it.right }),
        passed.maxOf { it.bottom },
    )
}

/** @agent claude-opus-5-6 */
private fun List<Area>.around(drawn: Area, lines: List<Area>, reach: Float): Area {
    val top = lines.filter { it.offLine(drawn.top) <= it.height / 3 }.minOfOrNull { it.top } ?: drawn.top
    val bottom = lines.filter { it.offLine(drawn.bottom) <= it.height / 3 }.maxOfOrNull { it.bottom } ?: drawn.bottom
    return filter { word ->
            val passed = word.across(drawn)
            word.middle in top..bottom && passed > 0 && passed >= min(word.width / 2, word.width - reach)
        }
        .fold(Area(drawn.left, min(top, drawn.top), drawn.right, max(bottom, drawn.bottom)).atLeast(reach), Area::union)
}

/** @agent claude-opus-5-6 */
private fun Area.atLeast(size: Float): Area {
    val wider = max(0f, size - width) / 2
    val taller = max(0f, size - height) / 2
    return Area(left - wider, top - taller, right + wider, bottom + taller)
}
