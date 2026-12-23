package net.ccbluex.documentmanager.scan

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** @agent claude-opus-5-6 */
public data class Blank(val left: Float, val right: Float, val baseline: Float) {
    public val width: Float
        get() = right - left
}

/** @agent claude-opus-5-6 */
public fun Raster.tickBox(x: Float, y: Float, printSize: Float, reach: Float): Region? {
    val ink = marks()?.dilate(1) ?: return null
    fun distance(box: Region) =
        max(max(box.left - x, x - box.right), max(box.top - y, y - box.bottom)).coerceAtLeast(0f)
    return Mask(width, BooleanArray(gray.size) { !ink.bits[it] })
        .blobs()
        .filter { it.isBox(printSize) }
        .map { it.box.grow(1, Region(0, 0, width, height)) }
        .filter { it.left > 1 && it.top > 1 && it.right < width - 1 && it.bottom < height - 1 }
        .minByOrNull(::distance)
        ?.takeIf { distance(it) <= reach }
}

/** @agent claude-opus-5-6 */
private fun Blob.isBox(printSize: Float): Boolean {
    val filled = pixels.toFloat() / box.area
    val smallest = printSize * if (filled >= 0.9f) 0.55f else 0.75f
    val sides = min(box.width, box.height)..max(box.width, box.height)
    return filled >= 0.7f &&
        sides.first >= smallest &&
        sides.last <= printSize * 2.6f &&
        sides.last * 3 <= sides.first * 5
}

/** @agent claude-opus-5-6 */
public fun Raster.blank(x: Float, y: Float, printSize: Float): Blank? {
    val ink = marks() ?: return null
    val column = x.toInt().coerceIn(0, width - 1)
    val rows = (y - printSize * 0.9f).toInt().coerceAtLeast(0)..(y + printSize * 2.6f).toInt().coerceAtMost(height - 1)
    return rows
        .mapNotNull { row -> ink.rule(column, row, printSize)?.let { row to it } }
        .filter { (row, rule) -> ink.isThin(row, printSize, rule) && ink.isUnder(y, row, printSize, rule) }
        .map { (row, rule) -> row to ink.stretch(column, row, printSize, rule) }
        .filter { (_, blank) -> blank.width >= printSize * 1.5f }
        .minByOrNull { (row, _) -> if (row >= y) row - y else (y - row) * 3 }
        ?.second
}

/** @agent claude-opus-5-6 */
private fun Mask.isInk(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height && bits[y * width + x]

/** @agent claude-opus-5-6 */
private fun Mask.rule(column: Int, row: Int, printSize: Float): IntRange? {
    val gap = (printSize * 0.5f).toInt().coerceAtLeast(2)
    val start = (column - gap..column + gap).filter { isInk(it, row) }.minByOrNull { abs(it - column) } ?: return null
    fun end(step: Int): Int {
        var last = start
        var x = start
        while (x in 0 until width && abs(x - last) <= gap) {
            if (isInk(x, row)) last = x
            x += step
        }
        return last
    }
    val rule = end(-1)..end(1)
    return rule.takeIf { it.last - it.first >= printSize * 2.5f && inked(it, row) > 1 / 6f }
}

/** @agent claude-opus-5-6 */
private fun Mask.inked(columns: IntRange, row: Int): Float =
    columns.count { isInk(it, row) }.toFloat() / (columns.last - columns.first + 1)

/** @agent claude-opus-5-6 */
private fun Mask.isThin(row: Int, printSize: Float, rule: IntRange): Boolean =
    listOf(0.2f, 0.35f).all { inked(rule, row + (printSize * it).toInt()) * 4 < inked(rule, row) }

/** @agent claude-opus-5-6 */
private fun Mask.isUnder(y: Float, row: Int, printSize: Float, rule: IntRange): Boolean {
    val isBottom = hasSides(row, -printSize, rule)
    val isTop = hasSides(row, printSize, rule)
    return if (isTop) isBottom && row >= y else isBottom || row - y <= printSize * 1.6f
}

/** @agent claude-opus-5-6 */
private fun Mask.hasSides(row: Int, way: Float, rule: IntRange): Boolean {
    val steps = List(20) { row + (way * (0.15f + it * 0.045f)).toInt() }
    val reach = (abs(way) * 0.3f).toInt()
    return listOf(rule.first, rule.last).all { end ->
        (end - reach..end + reach).any { x -> steps.count { isInk(x, it) || isInk(x + 1, it) } >= 18 }
    }
}

/** @agent claude-opus-5-6 */
private fun Mask.stretch(column: Int, row: Int, printSize: Float, rule: IntRange): Blank {
    val isDotted = inked(rule, row) < 0.7f
    val bottom = (row..row + (printSize * 0.2f).toInt()).last { inked(rule, it) > 0.1f }
    val rows = (row - printSize * 0.85f).toInt().coerceAtLeast(0)..(row - printSize * 0.15f).toInt()
    fun isInk(x: Int) = rows.any { isInk(x, it) }
    val before = (column downTo rule.first).firstOrNull(::isInk)
    val after = (column..rule.last).firstOrNull(::isInk)
    val margin = printSize * 0.3f
    return Blank(
        left = before?.let { it + margin } ?: (rule.first + margin / 3),
        right = after?.let { it - margin } ?: rule.last.toFloat(),
        baseline = if (isDotted) bottom - printSize * 0.05f else row - printSize * 0.18f,
    )
}

/** @agent claude-opus-5-6 */
public fun List<PlacedWord>.printSize(x: Float, y: Float): Float? {
    val near = filter {
        it.text.any(Char::isLetterOrDigit)
    }
        .map { it.area }
        .sortedBy { it.offLine(y) * 3 + it.offColumn(x) }
        .take(7)
        .map { it.height }
        .sorted()
    return near.getOrNull(near.size / 2)?.let { it / 1.27f }
}

/** @agent claude-opus-5-6 */
public fun List<PlacedWord>.baseline(x: Float, y: Float): Float? = map {
    it.area
}
    .filter { it.offLine(y) <= it.height * 0.25f && it.offColumn(x) <= it.height * 12 }
    .minByOrNull { it.offColumn(x) + it.offLine(y) * 4 }
    ?.let { it.bottom - it.height * 0.21f }
