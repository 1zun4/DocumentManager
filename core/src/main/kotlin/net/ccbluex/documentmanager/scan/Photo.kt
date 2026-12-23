package net.ccbluex.documentmanager.scan

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** @agent claude-opus-5-6 */
public data class Point(public val x: Double, public val y: Double)

/** @agent claude-opus-5-6 */
public data class Sheet(val corners: List<Point>, val width: Double, val height: Double)

/** @agent claude-opus-5-6 */
private fun Region.sheet(): Sheet =
    Sheet(
        listOf(left to top, right to top, right to bottom, left to bottom).map { (x, y) ->
            Point(x.toDouble(), y.toDouble())
        },
        width.toDouble(),
        height.toDouble(),
    )

/** @agent claude-opus-5-6 */
public class Photo(private val width: Int, private val height: Int, private val pixels: IntArray) {
    public val gray: Raster = raster {
        ((it shr 16 and 0xFF) * 299 + (it shr 8 and 0xFF) * 587 + (it and 0xFF) * 114) / 1000
    }
    private val colors by lazy { listOf(16, 8, 0).map { shift -> raster { it shr shift } } }
    private val edges by lazy { Edges(colors) }
    private val traces by lazy { edges.lines.map(::Trace) }
    private val outlines by lazy { outlines(traces) }

    private fun raster(level: (Int) -> Int): Raster =
        Raster(width, height, ByteArray(pixels.size) { level(pixels[it]).toByte() })

    public fun sheets(isStraight: Boolean): List<Sheet> {
        val regions = gray.regions()
        if (isStraight) return if (regions.size < 2) emptyList() else regions.map { it.sheet() }
        val whole = sheet(outlines.filter { regions.size < 2 || it.isUnbroken }, Region(0, 0, width, height))
        if (regions.size < 2 || whole != null) return listOfNotNull(whole)
        return regions.map { region -> sheet(outlines.filter { it.isIn(region) }, region) ?: region.sheet() }
    }

    private fun sheet(outlines: List<Outline>, region: Region): Sheet? {
        val likely =
            outlines.sortedByDescending { it.paper }.take(15) + outlines.sortedByDescending { it.size }.take(15)
        return likely
            .distinct()
            .mapNotNull(::fit)
            .sortedByDescending { it.worth }
            .firstOrNull { !leavesPrint(it.sides, region) && !leavesPaper(it, region) }
            ?.let { sheet(it.corners) }
    }

    private fun fit(outline: Outline): Fit? {
        val sides = outline.sides(edges) ?: return null
        val corners = sides.indices.map { sides[(it + 3) % 4].cross(sides[it]) ?: return null }
        if (corners.any { it.x < 1.5 || it.y < 1.5 || it.x > width - 2.5 || it.y > height - 2.5 }) return null
        val beyond = beyond(sides, corners)
        return if (beyond > 1.4) null else Fit(sides, corners, outline.paper - beyond)
    }

    private fun sheet(corners: List<Point>): Sheet {
        val middle = middle(corners)
        val (a, b, c, d) =
            corners
                .sortedBy { atan2(it.y - middle.y, it.x - middle.x) }
                .map { Point(it.x + 0.5 - width / 2.0, it.y + 0.5 - height / 2.0) }
        val turn = (b.x - c.x) * (d.y - c.y) - (d.x - c.x) * (b.y - c.y)
        val x = a.x - b.x + c.x - d.x
        val y = a.y - b.y + c.y - d.y
        val right = (x * (d.y - c.y) - (d.x - c.x) * y) / turn
        val down = ((b.x - c.x) * y - x * (b.y - c.y)) / turn
        val ratio = length(a, b, right) / length(a, d, down)
        val wide = max(distance(a, b), distance(d, c))
        val high = max(distance(a, d), distance(b, c))
        return Sheet(
            listOf(a, b, c, d).map { Point(it.x + width / 2.0, it.y + height / 2.0) },
            max(wide, high * ratio),
            max(high, wide / ratio),
        )
    }

    private fun length(from: Point, to: Point, tilt: Double): Double {
        val x = to.x - from.x + tilt * to.x
        val y = to.y - from.y + tilt * to.y
        val z = tilt * 0.75 * max(width, height)
        return sqrt(x * x + y * y + z * z)
    }

    private fun middle(corners: List<Point>): Point = Point(corners.sumOf { it.x } / 4, corners.sumOf { it.y } / 4)

    private fun distance(a: Point, b: Point): Double = hypot(b.x - a.x, b.y - a.y)

    private fun outlines(traces: List<Trace>): List<Outline> {
        val crossings = traces.map { a -> traces.map { b -> a.line.cross(b.line)?.takeIf(::holds) } }
        fun isSide(side: Int, from: Int, to: Int): Boolean {
            val start = crossings[side][from] ?: return false
            val end = crossings[side][to] ?: return false
            return distance(start, end) >= 60 && traces[side].clear(start, end) >= 0.8
        }
        val found = mutableListOf<Outline>()
        for (a in traces.indices) {
            val pairs =
                (a + 1..traces.lastIndex).flatMap { b ->
                    (b + 1..traces.lastIndex).filter { isSide(a, it, b) }.map { b to it }
                }
            for ((b, d) in pairs) {
                val opposite =
                    (a + 1..traces.lastIndex).filter { isSide(b, a, it) && isSide(d, it, a) && isSide(it, b, d) }
                for (c in opposite) {
                    val ring = listOf(a, b, c, d)
                    val corners = ring.indices.mapNotNull { crossings[ring[(it + 3) % 4]][ring[it]] }
                    found += Outline(ring.map(traces::get), corners)
                }
            }
        }
        return found.filter { it.isConvex }
    }

    private fun beyond(sides: List<Line>, corners: List<Point>): Double =
        corners.indices.maxOf {
            val next = (it + 1) % 4
            val last = (it + 3) % 4
            val ends =
                listOfNotNull(
                    beyond(sides[last], corners[last], corners[it]),
                    beyond(sides[next], corners[(it + 2) % 4], corners[next]),
                )
            if (ends.isEmpty()) 0.0 else ends.min() + 0.1 * ends.max()
        }

    private fun beyond(line: Line, from: Point, corner: Point): Double? {
        val place = line.along(corner)
        val isForward = place > line.along(from)
        fun sharpness(move: Int): Double? {
            val beside = line.moved(move.toDouble())
            return listOf(9, 28)
                .mapNotNull { places ->
                    val start = if (isForward) place + 3 else place - 3 - places
                    val rim =
                        listOf(start, start + places).flatMap { listOf(beside.point(it, -8.0), beside.point(it, 8.0)) }
                    if (rim.all(::holds)) abs(step(beside, start, places)) else null
                }
                .maxOrNull()
        }
        val here = sharpness(0) ?: return null
        val usual = listOf(-40, -30, -20, 20, 30, 40).mapNotNull(::sharpness).sorted()
        if (usual.size < 3) return null
        return here / (3 + (usual[(usual.size - 1) / 2] + usual[usual.size / 2]) / 2)
    }

    private fun step(line: Line, from: Double, places: Int): Double {
        val levels = DoubleArray(17)
        var strongest = 0.0
        for (color in colors) {
            for (i in levels.indices) {
                val start = line.point(from + 0.5, i - 8.0)
                levels[i] =
                    (0 until places).sumOf { color.level(start.x - line.b * it, start.y + line.a * it) } / places
            }
            for (i in 6..10) {
                val inner = levels[i - 3] + levels[i - 2]
                val outer = levels[i + 2] + levels[i + 3]
                val step = (inner - outer) / 2
                val slope = (levels[i - 6] + levels[i - 5] - inner + outer - levels[i + 5] - levels[i + 6]) * 5 / 12
                val sharp = (step - slope).coerceIn(min(step, 0.0), max(step, 0.0))
                if (abs(sharp) > abs(strongest)) strongest = sharp
            }
        }
        return strongest
    }

    private fun holds(point: Point): Boolean =
        point.x >= 0 && point.y >= 0 && point.x <= width - 1 && point.y <= height - 1

    private fun leavesPrint(sides: List<Line>, region: Region): Boolean =
        edges.marks.count { mark ->
            val middle = Point((mark.left + mark.right) / 2.0, (mark.top + mark.bottom) / 2.0)
            mark.across(region) > 0 && mark.down(region) > 0 && sides.any { it.away(middle) > 6 }
        } > 5

    private fun leavesPaper(fit: Fit, region: Region): Boolean {
        val (paper, ground) = levels(fit, region) ?: return true
        if (paper - ground < 24) return true
        val faintest = fit.rise() * 0.4
        return edges.rims(gray, paper, ground).count { fit.isOutside(it, region) } > 10 ||
            traces.any { trace ->
                trace.rises(fit.middle).count {
                    it.share >= faintest && it.before * 2 >= ground && fit.isOutside(it.point, region)
                } >= 5
            }
    }

    private fun levels(fit: Fit, region: Region): Pair<Int, Int>? {
        val inside = IntArray(256)
        val around = IntArray(256)
        val (a, b, c, d) = fit.sides
        for (row in region.top until region.bottom step 2) {
            for (column in region.left until region.right step 2) {
                val x = column.toDouble()
                val y = row.toDouble()
                val away = max(max(a.away(x, y), b.away(x, y)), max(c.away(x, y), d.away(x, y)))
                val level = gray.level(row * width + column)
                if (away < -6) inside[level]++
                if (away > 6 && away < 90) around[level]++
            }
        }
        return if (around.sum() == 0) null else percentile(inside, 0.9) to percentile(around, 0.5)
    }

    private fun surface(line: Line, point: Point, side: Int): Double =
        listOf(4, 7, 10).maxOf { gray.level(point.x + line.a * it * side, point.y + line.b * it * side) }

    /** @agent claude-opus-5-6 */
    private class Rise(val point: Point, val before: Double, val beyond: Double) {
        val share: Double = (beyond - before) / max(1.0, max(beyond, before))

        fun turned(): Rise = Rise(point, beyond, before)
    }

    /** @agent claude-opus-5-6 */
    private inner class Trace(val line: Line) {
        val near by lazy { edges.near(line) }
        private val first = -hypot(width.toDouble(), height.toDouble())
        private val blocks =
            List((first / -4).toInt()) {
                val start = first + it * 8
                val middle = line.point(start + 4)
                middle to if (holds(middle)) step(line, start, 8) else 0.0
            }
        private val steps = blocks.map { (_, step) -> if (step >= 11) 1 else if (step <= -11) -1 else 0 }
        private val rises: List<Rise> =
            blocks
                .filter { (_, step) -> abs(step) >= 11 }
                .map { (middle, _) -> Rise(middle, surface(line, middle, -1), surface(line, middle, 1)) }
        private val clear = steps.runningFold(0) { sum, step -> sum + abs(step) }
        private val drops = steps.runningFold(0, Int::plus)

        fun rises(from: Point): List<Rise> = if (line.away(from) > 0) rises.map { it.turned() } else rises

        fun clear(from: Point, to: Point): Double = share(clear, from, to)

        fun drops(from: Point, to: Point): Double = share(drops, from, to)

        private fun share(sums: List<Int>, from: Point, to: Point): Double {
            val start = ((line.along(from) - first) / 8).roundToInt()
            val end = ((line.along(to) - first) / 8).roundToInt()
            return (sums[end] - sums[start]).toDouble() / (end - start)
        }
    }

    /** @agent claude-opus-5-6 */
    private inner class Fit(val sides: List<Line>, val corners: List<Point>, val worth: Double) {
        val middle = middle(corners)

        fun isOutside(point: Point, region: Region): Boolean =
            point.x > max(10, region.left) &&
                point.y > max(10, region.top) &&
                point.x < min(width - 10, region.right) &&
                point.y < min(height - 10, region.bottom) &&
                sides.any { it.away(point) > 6 }

        fun rise(): Double {
            val rises =
                sides.indices.flatMap { side ->
                    val (from, to) = corners[side] to corners[(side + 1) % 4]
                    (1..9).map {
                        val point = Point(from.x + (to.x - from.x) * it / 10, from.y + (to.y - from.y) * it / 10)
                        Rise(point, surface(sides[side], point, 1), surface(sides[side], point, -1)).share
                    }
                }
            return rises.sorted()[rises.size / 2]
        }
    }

    /** @agent claude-opus-5-6 */
    private inner class Outline(private val traces: List<Trace>, private val corners: List<Point>) {
        private val middle = middle(corners)
        val paper: Double =
            traces.indices.sumOf {
                val drops = traces[it].drops(corners[it], next(it))
                if (traces[it].line.away(middle) < 0) drops else -drops
            }
        val size: Double = distance(corners[0], corners[2])
        val isConvex: Boolean = isOpposite(0) && isOpposite(1)
        val isUnbroken: Boolean = traces.indices.all { traces[it].clear(corners[it], next(it)) == 1.0 }

        fun sides(edges: Edges): List<Line>? = traces.mapIndexed { index, trace ->
            val outward = if (trace.line.away(middle) < 0) trace.line else trace.line.flipped()
            edges.fit(outward, trace.near, corners[index], next(index)) ?: return null
        }

        fun isIn(region: Region): Boolean = corners.all {
            it.x > region.left - 20 && it.y > region.top - 20 && it.x < region.right + 20 && it.y < region.bottom + 20
        }

        private fun isOpposite(side: Int): Boolean {
            val (a, b) = corners[side] to next(side)
            val (c, d) = corners[side + 2] to next(side + 2)
            return (b.x - a.x) * (d.x - c.x) + (b.y - a.y) * (d.y - c.y) < 0
        }

        private fun next(corner: Int): Point = corners[(corner + 1) % 4]
    }
}
