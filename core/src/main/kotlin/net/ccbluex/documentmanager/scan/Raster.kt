package net.ccbluex.documentmanager.scan

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val INK = 24

/** @agent claude-opus-5-5 */
public class Raster(public val width: Int, public val height: Int, public val gray: ByteArray) {
    init {
        require(width > 0 && height > 0 && gray.size == width * height) { "A raster needs width times height pixels" }
    }

    internal fun level(index: Int): Int = gray[index].toInt() and 0xFF

    internal fun level(x: Double, y: Double): Double {
        val left = x.coerceIn(0.0, width - 1.001)
        val top = y.coerceIn(0.0, height - 1.001)
        val i = top.toInt() * width + left.toInt()
        val right = left - left.toInt()
        val down = top - top.toInt()
        val above = level(i) * (1 - right) + level(i + 1) * right
        val below = level(i + width) * (1 - right) + level(i + width + 1) * right
        return above * (1 - down) + below * down
    }
}

/** @agent claude-opus-5-5 */
public data class Region(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    public val width: Int
        get() = right - left

    public val height: Int
        get() = bottom - top

    internal val area: Int
        get() = width * height

    internal infix fun union(other: Region): Region =
        Region(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))

    internal fun across(other: Region): Int = min(right, other.right) - max(left, other.left)

    internal fun down(other: Region): Int = min(bottom, other.bottom) - max(top, other.top)

    internal fun grow(margin: Int, limit: Region): Region =
        Region(
            max(limit.left, left - margin),
            max(limit.top, top - margin),
            min(limit.right, right + margin),
            min(limit.bottom, bottom + margin),
        )
}

/** @agent claude-opus-5-5 */
public fun Raster.fingerprint(): Long {
    val small = shrink((max(width, height) + 999) / 1000)
    val background = small.background()
    val ink = small.ink(background)
    val page =
        small.papers()?.singleOrNull()?.let { it.grow(-max(it.width, it.height) / 50, it) }
            ?: Region(0, 0, small.width, small.height)
    val weights =
        IntArray(ink.bits.size) {
            val inside =
                it % small.width in page.left until page.right && it / small.width in page.top until page.bottom
            if (ink.bits[it] && inside) background[it] - small.level(it) - INK else 0
        }
    val columns = LongArray(small.width)
    val rows = LongArray(small.height)
    weights.forEachIndexed { i, weight ->
        columns[i % small.width] += weight.toLong()
        rows[i / small.width] += weight.toLong()
    }
    val across = columns.core()
    val down = rows.core()
    val sums = LongArray(72)
    val counts = LongArray(72)
    for (y in down) {
        val row = (y - down.first) * 9 / (down.last - down.first + 1) * 8
        for (x in across) {
            val cell = row + (x - across.first) * 8 / (across.last - across.first + 1)
            sums[cell] += weights[y * small.width + x].toLong()
            counts[cell]++
        }
    }
    return (0 until 64).fold(0L) { hash, cell ->
        if (sums[cell] * counts[cell + 8] > sums[cell + 8] * counts[cell]) hash or (1L shl cell) else hash
    }
}

/** @agent claude-opus-5-5 */
public fun distance(a: Long, b: Long): Int = (a xor b).countOneBits()

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public fun Raster.regions(): List<Region> {
    val factor = (max(width, height) + 999) / 1000
    val small = shrink(factor)
    val found = small.papers() ?: attach(small.documents(), small.width * small.height / 20)
    return readingOrder(found.ifEmpty { listOf(Region(0, 0, small.width, small.height)) }).map {
        Region(it.left * factor, it.top * factor, min(width, it.right * factor), min(height, it.bottom * factor))
    }
}

/** @agent claude-opus-5-6 */
public fun Raster.aroundInk(box: Region): Region {
    val letters = letters() ?: return box
    fun isBlank(columns: IntRange, rows: IntRange) = rows.none { y -> columns.any { letters.bits[y * width + it] } }
    var grown = box
    repeat(2) {
        val rows = grown.top until grown.bottom
        val left = (grown.left downTo 1).firstOrNull { isBlank(it - 1..it - 1, rows) } ?: grown.left
        val right = (grown.right until width).firstOrNull { isBlank(it..it, rows) } ?: grown.right
        val columns = left until right
        val top = (grown.top downTo 1).firstOrNull { isBlank(columns, it - 1..it - 1) } ?: grown.top
        val bottom = (grown.bottom until height).firstOrNull { isBlank(columns, it..it) } ?: grown.bottom
        grown = Region(left, top, right, bottom)
    }
    return Region(
        if (grown.left < box.left) grown.left - 1 else box.left,
        if (grown.top < box.top) grown.top - 1 else box.top,
        if (grown.right > box.right) grown.right + 1 else box.right,
        if (grown.bottom > box.bottom) grown.bottom + 1 else box.bottom,
    )
}

/** @agent claude-opus-5-6 */
private fun Raster.letters(): Mask? =
    marks()?.withoutLines(height * 3)?.transposed()?.withoutLines(height * 9 / 10)?.transposed()

/** @agent claude-opus-5-6 */
internal fun Raster.marks(): Mask? {
    val levels = IntArray(256)
    for (i in gray.indices) levels[level(i)]++
    val paper = levels.indices.maxBy { levels[it] }
    val distances = IntArray(256)
    levels.forEachIndexed { level, count -> distances[abs(level - paper)] += count }
    val contrast = percentile(distances, 0.999)
    return if (contrast < 32) null else Mask(width, BooleanArray(gray.size) { abs(level(it) - paper) * 4 > contrast })
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun attach(regions: List<Region>, smallest: Int): List<Region> {
    val (large, pieces) = regions.partition { it.area >= smallest }
    if (large.isEmpty()) return listOfNotNull(regions.reduceOrNull(Region::union))
    val grown = large.toMutableList()
    pieces.forEach { piece ->
        val nearest = grown.indices.minBy { gap(grown[it], piece) }
        grown[nearest] = grown[nearest] union piece
    }
    return grown
}

/** @agent claude-opus-5-5 */
private fun gap(a: Region, b: Region): Int =
    max(0, max(a.left, b.left) - min(a.right, b.right)) + max(0, max(a.top, b.top) - min(a.bottom, b.bottom))

/** @agent claude-opus-5-5 */
private fun Raster.shrink(factor: Int): Raster {
    if (factor == 1) return this
    val w = (width + factor - 1) / factor
    val h = (height + factor - 1) / factor
    val sums = IntArray(w * h)
    val counts = IntArray(w * h)
    val columns = IntArray(width) { it / factor }
    for (y in 0 until height) {
        val row = y / factor * w
        for (x in 0 until width) {
            sums[row + columns[x]] += level(y * width + x)
            counts[row + columns[x]]++
        }
    }
    return Raster(w, h, ByteArray(w * h) { (sums[it] / counts[it]).toByte() })
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun Raster.papers(): List<Region>? {
    val band = max(2, min(width, height) / 30)
    val levels = IntArray(256)
    val edge = IntArray(256)
    for (i in gray.indices) {
        val x = i % width
        val y = i / width
        levels[level(i)]++
        if (x < band || y < band || x >= width - band || y >= height - band) edge[level(i)]++
    }
    val paper = percentile(levels, 0.99)
    val table = percentile(edge, 0.5)
    if (paper - table < 48) return null
    val threshold = table + (paper - table) * 0.35
    return Sheets(this, Mask(width, BooleanArray(gray.size) { level(it) > threshold }).dilate(2)).boxes()
}

/** @agent claude-opus-5-5 */
private fun Raster.documents(): List<Region> {
    val ink = ink(background())
    val pitch = ink.pitch()?.coerceIn(4, max(width, height) / 25) ?: return emptyList()
    val pieces = ink.labels()
    val thin =
        ink.blobs(pieces).map {
            val length = max(it.box.width, it.box.height)
            length >= pitch * 3 && it.pixels < length * 2
        }
    val groups =
        Mask(width, BooleanArray(gray.size) { ink.bits[it] && !thin[pieces[it] - 1] }).dilate(pitch * 5 / 2).labels()
    val touched = IntArray(thin.size + 1)
    for (i in gray.indices) {
        val piece = pieces[i]
        if (piece == 0 || !thin[piece - 1] || groups[i] == 0) continue
        touched[piece] = if (touched[piece] == 0 || touched[piece] == groups[i]) groups[i] else -1
    }
    val labels =
        IntArray(gray.size) {
            val piece = pieces[it]
            when {
                piece == 0 -> 0
                thin[piece - 1] -> max(0, touched[piece])
                else -> groups[it]
            }
        }
    val image = Region(0, 0, width, height)
    return pages(ink.blobs(labels).filter { it.pixels > 0 }.map { it.box }, width).map { it.grow(pitch, image) }
}

/** @agent claude-opus-5-5 */
private fun Raster.ink(background: IntArray): Mask =
    Mask(width, BooleanArray(gray.size) { background[it] - level(it) > INK }).cleaned(gray.size / 50_000 + 4)

/** @agent claude-opus-5-5 */
private fun Raster.background(): IntArray {
    val tile = max(4, max(width, height) / 48)
    val columns = (width + tile - 1) / tile
    val rows = (height + tile - 1) / tile
    val brightest = IntArray(columns * rows)
    for (i in gray.indices) {
        val t = i / width / tile * columns + i % width / tile
        brightest[t] = max(brightest[t], level(i))
    }
    val spread =
        IntArray(columns * rows) { t ->
            (max(0, t / columns - 2)..min(rows - 1, t / columns + 2)).maxOf { row ->
                (max(0, t % columns - 2)..min(columns - 1, t % columns + 2)).maxOf { brightest[row * columns + it] }
            }
        }
    return IntArray(gray.size) { spread[it / width / tile * columns + it % width / tile] }
}

/** @agent claude-opus-5-5 */
private fun pages(groups: List<Region>, width: Int): List<Region> {
    val pages = groups.filter { it.width * 20 >= width * 11 }
    if (pages.isEmpty()) return groups
    val (stacked, beside) = groups.partition { group -> pages.any { it.across(group) * 2 >= group.width } }
    return listOf(stacked.reduce(Region::union)) + beside
}

/** @agent claude-opus-5-5 */
private fun readingOrder(regions: List<Region>): List<Region> =
    bands(regions, Region::top, Region::bottom).flatMap { row ->
        bands(row, Region::left, Region::right).flatMap { column -> column.sortedBy { it.top } }
    }

/** @agent claude-opus-5-5 */
private fun bands(regions: List<Region>, start: (Region) -> Int, end: (Region) -> Int): List<List<Region>> {
    val left = regions.sortedBy(start).toMutableList()
    val bands = mutableListOf<List<Region>>()
    while (left.isNotEmpty()) {
        val first = left.first()
        val band = left.filter {
            val shared = min(end(first), end(it)) - max(start(first), start(it))
            shared * 2 >= min(end(first) - start(first), end(it) - start(it))
        }
        left.removeAll(band.toSet())
        bands += band
    }
    return bands
}

/** @agent claude-opus-5-5 */
internal fun percentile(histogram: IntArray, fraction: Double): Int {
    val target = histogram.sum() * fraction
    var seen = 0
    return histogram.indices.firstOrNull {
        seen += histogram[it]
        seen >= target
    } ?: histogram.lastIndex
}

/** @agent claude-opus-5-5 */
private fun LongArray.core(): IntRange {
    val total = sum()
    if (total == 0L) return indices
    var seen = 0L
    val first = indexOfFirst {
        seen += it
        seen * 200 > total
    }
    seen = 0L
    val last = indexOfLast {
        seen += it
        seen * 200 > total
    }
    return first..last
}

/** @agent claude-opus-5-6 */
private class Sheets(private val raster: Raster, mask: Mask) {
    private val labels = mask.labels()
    private val bright =
        mask
            .blobs(labels)
            .mapIndexed { index, blob -> index + 1 to blob }
            .filter { (_, blob) -> blob.pixels * 250 >= raster.gray.size }
            .associate { (label, blob) -> label to blob.box.grow(1, Region(0, 0, raster.width, raster.height)) }
    private val smallest = (bright.values.maxOfOrNull { it.area } ?: 0) / 8
    private val sheets = bright.filterValues { it.area >= smallest }.toMutableMap()

    fun boxes(): List<Region> {
        val pieces = bright.values.filter { it.area < smallest }
        generateSequence(::parts).forEach(::join)
        return attach(sheets.values + pieces, smallest)
    }

    private fun parts(): Pair<Int, Int>? =
        sheets.keys.firstNotNullOfOrNull { a ->
            sheets.keys.firstOrNull { b -> b > a && isOneSheet(a, b) }?.let { b -> a to b }
        }

    private fun join(parts: Pair<Int, Int>) {
        val (kept, gone) = parts
        for (i in labels.indices) if (labels[i] == gone) labels[i] = kept
        sheets[kept] = sheets.getValue(kept) union checkNotNull(sheets.remove(gone))
    }

    private fun isOneSheet(a: Int, b: Int): Boolean {
        val first = sheets.getValue(a)
        val second = sheets.getValue(b)
        val across = first.across(second)
        val down = first.down(second)
        return when {
            across > 0 && down > 0 && across * down * 3 >= min(first.area, second.area) -> true
            isAligned(first.width, second.width, across) -> isPrinted(Gap(a, b, first union second, isStacked = true))
            isAligned(first.height, second.height, down) -> isPrinted(Gap(a, b, first union second, isStacked = false))
            else -> false
        }
    }

    private fun isAligned(first: Int, second: Int, shared: Int): Boolean =
        min(first, second) * 5 >= max(first, second) * 4 && shared * 10 >= min(first, second) * 9

    private fun isPrinted(gap: Gap): Boolean {
        if (gap.inside.any { labels[it] in sheets }) return false
        val (printed, table) = listOf(gap.inside, gap.beside).map { pixels -> pixels.filter { labels[it] == 0 } }
        if (printed.isEmpty() || table.isEmpty()) return false
        return abs(printed.map(raster::level).average() - table.map(raster::level).average()) >= INK
    }

    /** @agent claude-opus-5-6 */
    private inner class Gap(private val a: Int, private val b: Int, both: Region, private val isStacked: Boolean) {
        private val lines = if (isStacked) both.left until both.right else both.top until both.bottom
        private val places = if (isStacked) both.top until both.bottom else both.left until both.right
        private val gaps = lines.mapNotNull { line -> gap(line)?.let { line to it } }

        val inside: List<Int> = gaps.flatMap { (line, gap) -> pixels(line, gap) }

        val beside: List<Int> =
            listOfNotNull(
                    gaps.firstOrNull()?.let { (_, gap) -> pixels(lines.first - 6, gap) },
                    gaps.lastOrNull()?.let { (_, gap) -> pixels(lines.last + 6, gap) },
                )
                .flatten()

        private fun gap(line: Int): IntRange? {
            val own = places.filter { labels[index(line, it)] == a }
            val other = places.filter { labels[index(line, it)] == b }
            if (own.isEmpty() || other.isEmpty()) return null
            val (first, second) = if (own.last() < other.first()) own to other else other to own
            return (first.last() + 1 until second.first()).takeUnless { it.isEmpty() }
        }

        private fun pixels(line: Int, gap: IntRange): List<Int> {
            val size = if (isStacked) raster.width else raster.height
            if (line !in 0 until size) return emptyList()
            return gap.map { index(line, it) }
        }

        private fun index(line: Int, place: Int): Int =
            if (isStacked) place * raster.width + line else line * raster.width + place
    }
}

/** @agent claude-opus-5-5 */
internal class Blob(val box: Region, val pixels: Int)

/** @agent claude-opus-5-5 */
internal class Mask(val width: Int, val bits: BooleanArray) {
    val height: Int = bits.size / width

    fun labels(): IntArray {
        val labels = IntArray(bits.size)
        val stack = IntArray(bits.size)
        var count = 0
        for (start in bits.indices) {
            if (!bits[start] || labels[start] != 0) continue
            labels[start] = ++count
            stack[0] = start
            var size = 1
            while (size > 0) size = flood(stack, size, labels)
        }
        return labels
    }

    private fun flood(stack: IntArray, size: Int, labels: IntArray): Int {
        var next = size - 1
        val i = stack[next]
        val x = i % width
        val y = i / width
        for (ny in max(0, y - 1)..min(height - 1, y + 1)) {
            for (nx in max(0, x - 1)..min(width - 1, x + 1)) {
                val j = ny * width + nx
                if (bits[j] && labels[j] == 0) {
                    labels[j] = labels[i]
                    stack[next++] = j
                }
            }
        }
        return next
    }

    fun blobs(labels: IntArray = labels()): List<Blob> {
        val count = labels.max()
        val left = IntArray(count + 1) { width }
        val top = IntArray(count + 1) { height }
        val right = IntArray(count + 1)
        val bottom = IntArray(count + 1)
        val pixels = IntArray(count + 1)
        for (i in bits.indices) {
            val label = labels[i]
            if (!bits[i] || label == 0) continue
            left[label] = min(left[label], i % width)
            top[label] = min(top[label], i / width)
            right[label] = max(right[label], i % width + 1)
            bottom[label] = max(bottom[label], i / width + 1)
            pixels[label]++
        }
        return (1..count).map { Blob(Region(left[it], top[it], right[it], bottom[it]), pixels[it]) }
    }

    fun cleaned(minimum: Int): Mask {
        val labels = labels()
        val blobs = blobs(labels)
        val band = max(2, min(width, height) / 30)
        val rim = IntArray(blobs.size + 1)
        for (i in bits.indices) {
            val x = i % width
            val y = i / width
            if (bits[i] && (x < band || y < band || x >= width - band || y >= height - band)) rim[labels[i]]++
        }
        val kept = blobs.mapIndexed { index, blob ->
            val box = blob.box
            val edge = box.left == 0 || box.top == 0 || box.right == width || box.bottom == height
            val background = blob.pixels * 2 >= box.width * box.height || rim[index + 1] * 2 >= blob.pixels
            blob.pixels >= minimum && !(edge && background)
        }
        return Mask(width, BooleanArray(bits.size) { bits[it] && kept[labels[it] - 1] })
    }

    fun dilate(radius: Int): Mask = across(radius).transposed().across(radius).transposed()

    private fun across(radius: Int): Mask {
        val out = BooleanArray(bits.size)
        for (row in 0 until height) spread(row * width, radius, out)
        return Mask(width, out)
    }

    private fun spread(offset: Int, radius: Int, out: BooleanArray) {
        var last = -radius - 1
        for (x in 0 until width) {
            if (bits[offset + x]) last = x
            if (x - last <= radius) out[offset + x] = true
        }
        last = width + radius
        for (x in width - 1 downTo 0) {
            if (bits[offset + x]) last = x
            if (last - x <= radius) out[offset + x] = true
        }
    }

    fun withoutLines(length: Int): Mask {
        val kept = bits.copyOf()
        for (row in 0 until height) {
            var start = row * width
            for (i in start..start + width) {
                if (i < (row + 1) * width && bits[i]) continue
                if (i - start > length) kept.fill(false, start, i)
                start = i + 1
            }
        }
        return Mask(width, kept)
    }

    fun transposed(): Mask = Mask(height, BooleanArray(bits.size) { bits[it % height * width + it / height] })

    fun pitch(): Int? {
        val columns = transposed()
        val runs = IntArray(height + 1)
        val gaps = IntArray(height + 1)
        for (column in 0 until columns.height) {
            val offset = column * columns.width
            var end = -1
            var y = 0
            while (y < columns.width) {
                if (!columns.bits[offset + y]) {
                    y++
                    continue
                }
                val start = y
                while (y < columns.width && columns.bits[offset + y]) y++
                runs[y - start]++
                if (end >= 0) gaps[start - end]++
                end = y
            }
        }
        if (runs.sum() < 50 || gaps.sum() < 50) return null
        return percentile(runs, 0.5) + percentile(gaps, 0.5)
    }
}
