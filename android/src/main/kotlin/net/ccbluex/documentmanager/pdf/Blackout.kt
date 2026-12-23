package net.ccbluex.documentmanager.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.util.SizeF
import com.google.mlkit.vision.text.TextRecognizer
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import net.ccbluex.documentmanager.scan.Area
import net.ccbluex.documentmanager.scan.PlacedWord
import net.ccbluex.documentmanager.scan.Region
import net.ccbluex.documentmanager.scan.aroundInk
import net.ccbluex.documentmanager.scan.raster

/** @agent claude-opus-5-6 */
suspend fun Pdf.blackOut(
    pdf: ByteArray,
    boxes: Map<Int, List<Area>>,
    onProgress: (Float) -> Unit = {},
): ByteArray {
    val dpi = if (pageCount(pdf) > 20) 200 else 300
    var font: PDFont? = null
    return recognizer().use { recognizer ->
        redrawn(pdf, dpi, onProgress) { index, page ->
            val shared = font ?: font().also { font = it }
            page.bitmap.cover(boxes[index].orEmpty(), page.bitmap.width / page.size.width)
            addReadable(page.bitmap, page.size, recognizer, shared)
            page.bitmap.recycle()
        }
    }
}

/** @agent claude-opus-5-6 */
internal suspend fun PDDocument.addReadable(picture: Bitmap, size: SizeF, recognizer: TextRecognizer, font: PDFont) {
    val page = addPicture(picture, size)
    try {
        val text = recognizer.read(picture)
        page.writeText(this, font, text.lines, size.width / text.width)
    } catch (_: RecognitionUnavailableException) {}
}

/** @agent claude-opus-5-6 */
private fun Bitmap.cover(boxes: List<Area>, scale: Float) {
    val whole = boxes.map { aroundInk(it, scale) }
    val canvas = Canvas(this)
    val black = Paint().apply { color = Color.BLACK }
    whole.forEach { canvas.drawRect(pixels(it, scale), black) }
}

/** @agent claude-opus-5-6 */
internal fun Bitmap.aroundInk(box: Area, scale: Float, limit: Int = 4_000_000): Area {
    val inner = pixels(box, scale)
    if (!inner.intersect(0, 0, width, height)) return box
    val across = min(inner.height() * 0.6f, 8 * scale).toInt()
    val down = min(inner.height() * 0.3f, 4 * scale).toInt()
    val outer =
        Rect(
            max(inner.left - across, 0),
            max(inner.top - down, 0),
            min(inner.right + across, width),
            min(inner.bottom + down, height),
        )
    if (outer.width().toLong() * outer.height() > limit) return box
    val part = Bitmap.createBitmap(this, outer.left, outer.top, outer.width(), outer.height())
    val place = Rect(inner).apply { offset(-outer.left, -outer.top) }
    val whole = raster(part).aroundInk(Region(place.left, place.top, place.right, place.bottom))
    if (part !== this) part.recycle()
    return Area(
        min(box.left, (outer.left + whole.left) / scale),
        min(box.top, (outer.top + whole.top) / scale),
        max(box.right, (outer.left + whole.right) / scale),
        max(box.bottom, (outer.top + whole.bottom) / scale),
    )
}

/** @agent claude-opus-5-6 */
private fun pixels(box: Area, scale: Float) =
    Rect(
        floor(box.left * scale).toInt(),
        floor(box.top * scale).toInt(),
        ceil(box.right * scale).toInt(),
        ceil(box.bottom * scale).toInt(),
    )

/** @agent claude-opus-5-6 */
fun Pdf.words(pdf: ByteArray, order: List<Int>): Flow<Pair<Int, List<PlacedWord>>> = flow {
    val stripper = WordStripper()
    val (widths, printed) =
        read(withAnnotationsDrawn(pdf)) {
            pages.map { it.shown.width } to order.associateWith { stripper.words(this, it) }
        }
    val (scanned, written) =
        order.partition { page ->
            printed.getValue(page).joinToString("") { it.text }.isScanned
        }
    written.forEach { emit(it to printed.getValue(it)) }
    recognized(pdf, scanned).collect { (page, recognition) ->
        val read = recognition.placed(widths[page])
        emit(page to if (read.size >= printed.getValue(page).size) read else printed.getValue(page))
    }
}

/** @agent claude-opus-5-6 */
private fun Recognition.placed(pageWidth: Float): List<PlacedWord> {
    val scale = pageWidth / width
    return lines
        .flatMap { it.words }
        .filter { isStraight(it.end.x - it.start.x, it.end.y - it.start.y) }
        .map { word ->
            val across = PointF(word.end.x - word.start.x, word.end.y - word.start.y)
            val length = max(hypot(across.x, across.y), 1f)
            val up = PointF(across.y / length * word.height, -across.x / length * word.height)
            val corners = listOf(word.start, word.end).flatMap { listOf(it.plus(up, 1.1f), it.plus(up, -0.1f)) }
            PlacedWord(word.text, corners.map { PointF(it.x * scale, it.y * scale) }.area())
        }
}

/** @agent claude-opus-5-6 */
private class WordStripper : PDFTextStripper() {
    private val words = mutableListOf<PlacedWord>()
    private val glyphs = mutableListOf<TextPosition>()

    fun words(document: PDDocument, page: Int): List<PlacedWord> {
        words.clear()
        startPage = page + 1
        endPage = page + 1
        getText(document)
        finish()
        return words.toList()
    }

    override fun processTextPosition(text: TextPosition) {
        val last = glyphs.lastOrNull()
        if (text.unicode.isBlank() || last != null && !text.follows(last)) finish()
        if (text.unicode.isNotBlank()) glyphs += text
    }

    private fun TextPosition.follows(last: TextPosition): Boolean {
        val size = hypot(last.textMatrix.shearX, last.textMatrix.scaleY)
        val width = hypot(last.textMatrix.scaleX, last.textMatrix.shearY)
        if (size == 0f || width == 0f) return false
        val gap = PointF(textMatrix.translateX - last.endX, textMatrix.translateY - last.endY)
        val across = (gap.x * last.textMatrix.scaleX + gap.y * last.textMatrix.shearY) / width
        val up = (gap.x * last.textMatrix.shearX + gap.y * last.textMatrix.scaleY) / size
        return across in -0.6f * size..0.2f * size && abs(up) <= 0.6f * size
    }

    private fun finish() {
        glyphs.removeAll { !isStraight(it.textMatrix.scaleX, it.textMatrix.shearY) }
        if (glyphs.isEmpty()) return
        val toShown = currentPage.userToShown()
        val box = currentPage.cropBox
        val height = currentPage.shown.height
        val corners =
            glyphs.flatMap(::corners).map { corner ->
                val shown = toShown.transformPoint(corner.x + box.lowerLeftX, corner.y + box.lowerLeftY)
                PointF(shown.x, height - shown.y)
            }
        words += PlacedWord(glyphs.joinToString("") { it.unicode }, corners.area())
        glyphs.clear()
    }

    private fun corners(glyph: TextPosition): List<PointF> {
        val matrix = glyph.textMatrix
        val size = hypot(matrix.shearX, matrix.scaleY)
        val stretch = if (size > 0) max(1f, glyph.height * 1.4f / size) else 1f
        val up = PointF(matrix.shearX * stretch, matrix.scaleY * stretch)
        return listOf(PointF(matrix.translateX, matrix.translateY), PointF(glyph.endX, glyph.endY)).flatMap {
            listOf(it.plus(up, 1f), it.plus(up, -0.25f))
        }
    }
}

/** @agent claude-opus-5-6 */
private fun isStraight(across: Float, down: Float): Boolean =
    min(abs(across), abs(down)) <= max(abs(across), abs(down)) * 0.2f

/** @agent claude-opus-5-6 */
private fun PointF.plus(other: PointF, times: Float) = PointF(x + other.x * times, y + other.y * times)

/** @agent claude-opus-5-6 */
private fun List<PointF>.area() = Area(minOf { it.x }, minOf { it.y }, maxOf { it.x }, maxOf { it.y })
