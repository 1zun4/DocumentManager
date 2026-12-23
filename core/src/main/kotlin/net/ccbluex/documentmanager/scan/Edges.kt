package net.ccbluex.documentmanager.scan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** @agent claude-opus-5-6 */
internal class Line(val a: Double, val b: Double, private val c: Double) {
    fun away(point: Point): Double = away(point.x, point.y)

    fun away(x: Double, y: Double): Double = a * x + b * y - c

    fun along(point: Point): Double = a * point.y - b * point.x

    fun point(along: Double, away: Double = 0.0): Point = Point(a * (c + away) - b * along, b * (c + away) + a * along)

    fun moved(by: Double): Line = Line(a, b, c + by)

    fun flipped(): Line = Line(-a, -b, -c)

    fun cross(other: Line): Point? {
        if (abs(a * other.a + b * other.b) >= 0.5) return null
        val turn = a * other.b - other.a * b
        return Point((c * other.b - other.c * b) / turn, (a * other.c - other.a * c) / turn)
    }
}

/** @agent claude-opus-5-6 */
internal class Edges(private val colors: List<Raster>) {
    private val width = colors.first().width
    private val height = colors.first().height
    private val strength = FloatArray(width * height)
    private val across = FloatArray(width * height)
    private val down = FloatArray(width * height)
    private val pixels: IntArray
    private val isLoose = BooleanArray(width * height)
    val lines: List<Line>
    val marks: List<Region>

    init {
        colors.forEach(::add)
        val peaks = mutableListOf<Int>()
        for (pixel in strength.indices) if (isPeak(pixel)) peaks += pixel
        pixels = peaks.toIntArray()
        val votes = Votes()
        for (pixel in pixels) {
            isLoose[pixel] = true
            level(pixel)
            votes.add(pixel, 1)
        }
        lines = generateSequence { next(votes) }.take(80).toList()
        val print = Mask(width, BooleanArray(isLoose.size) { isLoose[it] && strength[it] >= 45 })
        marks = print.blobs().map { it.box }.filter { max(it.width, it.height) in 4..30 }
    }

    private fun add(color: Raster) {
        for (y in 2 until height - 2) {
            for (x in 2 until width - 2) {
                val i = y * width + x
                val falling = color.level(i + width + 1) - color.level(i - width - 1)
                val rising = color.level(i - width + 1) - color.level(i + width - 1)
                val dx = (falling + rising + 2 * (color.level(i + 1) - color.level(i - 1))) / 4f
                val dy = (falling - rising + 2 * (color.level(i + width) - color.level(i - width))) / 4f
                val size = sqrt(dx * dx + dy * dy)
                if (size <= strength[i]) continue
                strength[i] = size
                across[i] = dx / size
                down[i] = dy / size
            }
        }
    }

    private fun isPeak(pixel: Int): Boolean {
        if (strength[pixel] < 9) return false
        val ahead = down[pixel].roundToInt() * width + across[pixel].roundToInt()
        return strength[pixel] >= strength[pixel + ahead] && strength[pixel] > strength[pixel - ahead]
    }

    private fun level(pixel: Int) {
        if (pixel % width !in 5 until width - 5 || pixel / width !in 5 until height - 5) return
        var steepest = 0f
        for (color in colors) {
            var dx = 0f
            var dy = 0f
            for (v in -5..5) {
                for (u in -5..5) {
                    if (u * u + v * v > 27) continue
                    val level = color.level(pixel + v * width + u)
                    dx += u * level
                    dy += v * level
                }
            }
            val size = sqrt(dx * dx + dy * dy)
            if (size <= steepest) continue
            steepest = size
            across[pixel] = dx / size
            down[pixel] = dy / size
        }
    }

    fun rims(gray: Raster, paper: Int, ground: Int): List<Point> =
        pixels
            .filter {
                val step = (down[it] * 3).roundToInt() * width + (across[it] * 3).roundToInt()
                val bright = gray.level((it + step).coerceIn(strength.indices))
                val dark = gray.level((it - step).coerceIn(strength.indices))
                max(bright, dark) * 2 > paper + ground && abs(bright - dark) * 2 >= paper - ground
            }
            .map(::point)

    private fun next(votes: Votes): Line? {
        val line =
            listOf(3.0, 2.5).fold(votes.top() ?: return null) { line, reach ->
                fit(line, pixels.filter { isLoose[it] && isOn(line, it, reach) }) ?: line
            }
        for (pixel in pixels) {
            if (!isLoose[pixel] || !isOn(line, pixel, 2.5)) continue
            isLoose[pixel] = false
            votes.add(pixel, -1)
        }
        return line
    }

    fun near(line: Line): List<Int> =
        pixels
            .filter { isOn(line, it, 6.0) }
            .groupBy { floor(line.along(point(it)) / 2) }
            .toSortedMap()
            .values
            .map { pixels -> pixels.maxBy { strength[it] } }

    fun fit(line: Line, near: List<Int>, from: Point, to: Point): Line? {
        val (start, end) = listOf(line.along(from), line.along(to)).sorted()
        val side = near.filter { line.along(point(it)) in start..end }
        val fitted =
            listOf(3.0, 1.5).fold(line) { fitted, reach ->
                fit(fitted, side.filter { abs(fitted.away(point(it))) <= reach }) ?: return null
            }
        val bend = side.map { fitted.away(point(it)) }.filter { abs(it) <= 6 }.windowed(5) { it.sorted()[2] }
        return fitted.moved(max(0.0, bend.max()))
    }

    private fun fit(line: Line, pixels: List<Int>): Line? {
        if (pixels.size < 12) return null
        val points = pixels.map(::point)
        val middle = Point(points.sumOf { it.x } / points.size, points.sumOf { it.y } / points.size)
        val twist = points.sumOf { (it.x - middle.x) * (it.y - middle.y) }
        val stretch = points.sumOf { (it.x - middle.x) * (it.x - middle.x) - (it.y - middle.y) * (it.y - middle.y) }
        val angle = atan2(2 * twist, stretch) / 2
        val fitted = Line(-sin(angle), cos(angle), cos(angle) * middle.y - sin(angle) * middle.x)
        return if (fitted.a * line.a + fitted.b * line.b < 0) fitted.flipped() else fitted
    }

    private fun isOn(line: Line, pixel: Int, reach: Double): Boolean =
        abs(line.away((pixel % width).toDouble(), (pixel / width).toDouble())) <= reach &&
            abs(line.a * across[pixel] + line.b * down[pixel]) > 0.9

    private fun point(pixel: Int): Point = Point((pixel % width).toDouble(), (pixel / width).toDouble())

    /** @agent claude-opus-5-6 */
    private inner class Votes {
        private val turns = 360
        private val a = DoubleArray(turns) { cos(it * PI / turns) }
        private val b = DoubleArray(turns) { sin(it * PI / turns) }
        private val reach = hypot(width / 2.0, height / 2.0) + 4
        private val bins = reach.toInt() + 2
        private val counts = IntArray(turns * bins)

        fun add(pixel: Int, vote: Int) {
            val middle = (atan2(down[pixel].toDouble(), across[pixel].toDouble()) / PI * turns).roundToInt()
            val x = pixel % width - width / 2.0
            val y = pixel / width - height / 2.0
            for (turn in middle - 6..middle + 6) {
                val t = turn.mod(turns)
                counts[t * bins + ((x * a[t] + y * b[t] + reach) / 2).toInt()] += vote
            }
        }

        fun top(): Line? {
            var top = 0
            for (i in 1 until counts.lastIndex) {
                if (counts[i] + counts[i + 1] > counts[top] + counts[top + 1]) top = i
            }
            if (counts[top] + counts[top + 1] < 60) return null
            val t = top / bins
            return Line(a[t], b[t], (top % bins + 1) * 2 - reach + a[t] * width / 2.0 + b[t] * height / 2.0)
        }
    }
}
