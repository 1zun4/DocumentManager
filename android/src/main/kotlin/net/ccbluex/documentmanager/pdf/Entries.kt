package net.ccbluex.documentmanager.pdf

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Typeface
import android.icu.text.BreakIterator
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.util.Matrix
import java.text.Bidi
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.scan.Area

/** @agent claude-opus-5-6 */
@Serializable
sealed interface Entry {
    /** @agent claude-opus-5-6 */
    @Serializable
    @SerialName("text")
    data class Text(val text: String, val left: Float, val baseline: Float, val size: Float, val right: Float) : Entry

    /** @agent claude-opus-5-6 */
    @Serializable @SerialName("cross") data class Cross(val area: Area) : Entry

    /** @agent claude-opus-5-6 */
    @Serializable @SerialName("signature") data class Signature(val area: Area) : Entry
}

/** @agent claude-opus-5-6 */
@Serializable
data class Ink(val strokes: List<List<Float>>, val height: Float, val pen: Float) {
    fun points(stroke: List<Float>, area: Area): List<PointF> =
        stroke.chunked(2) { (x, y) -> PointF(area.left + x * area.width, area.top + y * area.width) }

    companion object {
        fun of(strokes: List<List<PointF>>, pen: Float): Ink {
            val points = strokes.flatten()
            val left = points.minOf { it.x } - pen / 2
            val top = points.minOf { it.y } - pen / 2
            val width = max(points.maxOf { it.x } + pen / 2 - left, pen * 4)
            return Ink(
                strokes.map { stroke -> stroke.flatMap { listOf((it.x - left) / width, (it.y - top) / width) } },
                (points.maxOf { it.y } + pen / 2 - top) / width,
                pen / width,
            )
        }
    }
}

internal val PEN: Int = Color.rgb(24, 44, 120)

/** @agent claude-opus-5-6 */
class Letters(context: Context) {
    private val typeface = Typeface.createFromAsset(context.assets, FONT)
    private val measure = paint(1000f)

    fun paint(size: Float): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).also {
            it.typeface = typeface
            it.color = PEN
            it.textSize = size
        }

    fun width(text: String): Float = measure.measureText(text) / 1000

    fun lines(entry: Entry.Text): List<String> {
        val room = max(entry.right - entry.left, entry.size) / entry.size
        val lines = mutableListOf("")
        entry.text
            .split(' ')
            .flatMap { pieces(it, room) }
            .forEach { word ->
                val longer = if (lines.last().isEmpty()) word else "${lines.last()} $word"
                if (width(longer) <= room) lines[lines.lastIndex] = longer else lines += word
            }
        return lines
    }

    private fun pieces(word: String, room: Float): List<String> {
        val pieces = mutableListOf("")
        word.forEach { letter ->
            if (width(pieces.last() + letter) > room) pieces += ""
            pieces[pieces.lastIndex] += letter
        }
        return pieces
    }

    fun area(entry: Entry): Area =
        when (entry) {
            is Entry.Cross -> entry.area
            is Entry.Signature -> entry.area
            is Entry.Text -> {
                val lines = lines(entry)
                Area(
                    left = entry.left,
                    top = entry.baseline - entry.size * 0.75f,
                    right = entry.left + max(lines.maxOf(::width), 0.3f) * entry.size,
                    bottom = entry.baseline + entry.size * (0.22f + (lines.size - 1) * PITCH),
                )
            }
        }

    fun writable(text: String): String {
        val clusters = BreakIterator.getCharacterInstance().apply { setText(text) }
        return generateSequence(0) { clusters.next().takeIf { it != BreakIterator.DONE } }
            .zipWithNext { start, end -> text.substring(start, end) }
            .joinToString("") { if (it.isBlank()) " " else if (canWrite(it)) it else "" }
    }

    private fun canWrite(cluster: String): Boolean =
        !outline(cluster).isEmpty &&
            cluster.codePoints().allMatch {
                Character.getType(it) == Character.FORMAT.toInt() || measure.hasGlyph(String(Character.toChars(it)))
            }

    internal fun outline(text: String): Path = Path().also { measure.getTextPath(text, 0, text.length, 0f, 0f, it) }

    companion object {
        const val PITCH: Float = 1.2f
    }
}

/** @agent claude-opus-5-6 */
suspend fun Pdf.fillIn(pdf: ByteArray, entries: Map<Int, List<Entry>>, ink: Ink?): ByteArray {
    val letters = Letters(context)
    return edit(pdf) {
        val isOnField = entries.any { (index, written) -> getPage(index).hasField(written.map(letters::area)) }
        if (isOnField) flattenForm()
        val font = if (entries.values.flatten().any { it is Entry.Text }) font() else null
        entries.forEach { (index, written) ->
            getPage(index).stamp(this) { size ->
                val color = floatArrayOf(Color.red(PEN) / 255f, Color.green(PEN) / 255f, Color.blue(PEN) / 255f)
                setNonStrokingColor(color[0], color[1], color[2])
                setStrokingColor(color[0], color[1], color[2])
                setLineCapStyle(1)
                setLineJoinStyle(1)
                written.forEach { entry ->
                    when (entry) {
                        is Entry.Cross -> cross(entry.area, size.height)
                        is Entry.Signature -> ink?.let { sign(it, entry.area, size.height) }
                        is Entry.Text ->
                            letters.lines(entry).forEachIndexed { line, text ->
                                val y = size.height - entry.baseline - line * Letters.PITCH * entry.size
                                write(text, PointF(entry.left, y), entry.size, checkNotNull(font), letters)
                            }
                    }
                }
            }
        }
    }
}

/** @agent claude-opus-5-6 */
internal val Area.pen: Float
    get() = min(width, height) * 0.11f

/** @agent claude-opus-5-6 */
private fun PDPageContentStream.cross(area: Area, height: Float) {
    val edge = area.pen / 2
    val (left, right) = area.left + edge to area.right - edge
    val (top, bottom) = height - area.top - edge to height - area.bottom + edge
    setLineWidth(area.pen)
    moveTo(left, top)
    lineTo(right, bottom)
    moveTo(right, top)
    lineTo(left, bottom)
    stroke()
}

/** @agent claude-opus-5-6 */
private fun PDPageContentStream.sign(ink: Ink, area: Area, height: Float) {
    setLineWidth(ink.pen * area.width)
    ink.strokes.forEach { stroke -> stroke(ink.points(stroke, area).map { PointF(it.x, height - it.y) }) }
}

/** @agent claude-opus-5-6 */
private fun PDPageContentStream.write(text: String, at: PointF, size: Float, font: PDFont, letters: Letters) {
    if (text.isEmpty()) return
    if (font.printable(text) == text && !Bidi.requiresBidi(text.toCharArray(), 0, text.length)) {
        beginText()
        setFont(font, size)
        newLineAtOffset(at.x, at.y)
        showText(text)
        endText()
        return
    }
    val spoken = COSDictionary().apply { setString(COSName.getPDFName("ActualText"), text) }
    beginMarkedContent(COSName.getPDFName("Span"), PDPropertyList.create(spoken))
    saveGraphicsState()
    beginText()
    setFont(font, size)
    setRenderingMode(RenderingMode.NEITHER)
    setHorizontalScaling(letters.width(text) * 100_000 / font.spaceWidth)
    newLineAtOffset(at.x, at.y)
    showText(" ")
    endText()
    transform(Matrix(size / 1000, 0f, 0f, -size / 1000, at.x, at.y))
    fill(letters.outline(text))
    restoreGraphicsState()
    endMarkedContent()
}

/** @agent claude-opus-5-6 */
private fun PDPageContentStream.fill(path: Path) {
    var before = -1f
    path.approximate(0.5f).asSequence().chunked(3).forEach { (at, x, y) ->
        if (at == before || before < 0) moveTo(x, y) else lineTo(x, y)
        before = at
    }
    fill()
}

/** @agent claude-opus-5-6 */
private fun PDPage.hasField(areas: List<Area>): Boolean {
    val height = shown.height
    val toShown = userToShown()
    return annotations.filterIsInstance<PDAnnotationWidget>().any { widget ->
        val box = widget.rectangle ?: return@any false
        val corners =
            listOf(
                toShown.transformPoint(box.lowerLeftX, box.lowerLeftY),
                toShown.transformPoint(box.upperRightX, box.upperRightY),
            )
        val across = corners.minOf { it.x }..corners.maxOf { it.x }
        val down = height - corners.maxOf { it.y }..height - corners.minOf { it.y }
        areas.any {
            it.left < across.endInclusive &&
                it.right > across.start &&
                it.top < down.endInclusive &&
                it.bottom > down.start
        }
    }
}
