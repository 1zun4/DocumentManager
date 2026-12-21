package net.ccbluex.documentmanager.scan

import kotlin.math.max
import kotlin.math.min

private const val INK = 24

/** @agent claude-opus-5-5 */
public class Raster(public val width: Int, public val height: Int, public val gray: ByteArray) {
    init {
        require(width > 0 && height > 0 && gray.size == width * height) { "A raster needs width times height pixels" }
    }

    internal fun level(index: Int): Int = gray[index].toInt() and 0xFF
}

/** @agent claude-opus-5-5 */
public data class Region(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    public val width: Int
        get() = right - left

    public val height: Int
        get() = bottom - top

    internal infix fun union(other: Region): Region =
        Region(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))

    internal fun across(other: Region): Int = min(right, other.right) - max(left, other.left)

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

/** @agent claude-opus-5-5 */
public fun Raster.regions(): List<Region> {
    val factor = (max(width, height) + 999) / 1000
    val small = shrink(factor)
    val found = small.papers() ?: attach(small.documents(), small.width * small.height)
    return readingOrder(found.ifEmpty { listOf(Region(0, 0, small.width, small.height)) }).map {
        Region(it.left * factor, it.top * factor, min(width, it.right * factor), min(height, it.bottom * factor))
    }
}

/** @agent claude-opus-5-5 */
private fun attach(regions: List<Region>, area: Int): List<Region> {
    val (large, pieces) = regions.partition { it.width * it.height * 20 >= area }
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

/** @agent claude-opus-5-5 */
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
    val image = Region(0, 0, width, height)
    return Mask(width, BooleanArray(gray.size) { level(it) > threshold })
        .blobs()
        .filter { it.pixels * 250 >= gray.size }
        .map { it.box.grow(1, image) }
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
private fun percentile(histogram: IntArray, fraction: Double): Int {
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

/** @agent claude-opus-5-5 */
private class Blob(val box: Region, val pixels: Int)

/** @agent claude-opus-5-5 */
private class Mask(val width: Int, val bits: BooleanArray) {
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

    private fun transposed(): Mask = Mask(height, BooleanArray(bits.size) { bits[it % height * width + it / height] })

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
