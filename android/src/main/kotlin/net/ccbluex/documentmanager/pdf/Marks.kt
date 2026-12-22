package net.ccbluex.documentmanager.pdf

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.util.Matrix
import java.io.IOException
import java.util.Calendar
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** @agent claude-opus-5-5 */
enum class Position(internal val across: Float, internal val isTop: Boolean) {
    TOP_LEFT(0f, true),
    TOP_CENTER(0.5f, true),
    TOP_RIGHT(1f, true),
    BOTTOM_LEFT(0f, false),
    BOTTOM_CENTER(0.5f, false),
    BOTTOM_RIGHT(1f, false),
}

/** @agent claude-opus-5-5 */
enum class Markup(internal val subtype: String, internal val color: Int) {
    HIGHLIGHT(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT, Color.rgb(255, 214, 0)),
    UNDERLINE(PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE, Color.rgb(0, 102, 204)),
    STRIKE(PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT, Color.rgb(204, 32, 32)),
}

/** @agent claude-opus-5-5 */
data class Quad(val topLeft: PointF, val topRight: PointF, val bottomLeft: PointF, val bottomRight: PointF) {
    constructor(
        rect: RectF
    ) : this(
        PointF(rect.left, rect.top),
        PointF(rect.right, rect.top),
        PointF(rect.left, rect.bottom),
        PointF(rect.right, rect.bottom),
    )
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.numberPages(
    pdf: ByteArray,
    position: Position,
    label: (number: Int, total: Int) -> String,
): ByteArray =
    edit(pdf) {
        val font = font()
        val total = numberOfPages
        pages.forEachIndexed { index, page ->
            val text = font.printable(label(index + 1, total)).trim()
            if (text.isEmpty()) return@forEachIndexed
            page.stamp(this) { size ->
                val margin = 28f
                val width = font.getStringWidth(text) / 1000 * 10f
                val x = margin + (size.width - 2 * margin - width) * position.across
                val y = if (position.isTop) size.height - margin - 7f else margin
                beginText()
                setFont(font, 10f)
                setNonStrokingColor(0.25f)
                newLineAtOffset(x, y)
                showText(text)
                endText()
            }
        }
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.watermark(pdf: ByteArray, text: String, opacity: Float): ByteArray =
    edit(pdf) {
        val font = font()
        val words = font.printable(text).trim()
        require(words.isNotEmpty()) { "No printable text" }
        val unit = font.getStringWidth(words) / 1000
        val state = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = opacity.coerceIn(0.05f, 1f) }
        pages.forEach { page ->
            page.stamp(this) { size ->
                val fontSize = min(hypot(size.width, size.height) * 0.7f / unit, min(size.width, size.height) / 3)
                val placement =
                    Matrix.getRotateInstance(atan2(size.height, size.width).toDouble(), size.width / 2, size.height / 2)
                placement.translate(-unit * fontSize / 2, -fontSize * 0.35f)
                setGraphicsStateParameters(state)
                setNonStrokingColor(0.45f)
                beginText()
                setFont(font, fontSize)
                setTextMatrix(placement)
                showText(words)
                endText()
            }
        }
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.sign(
    pdf: ByteArray,
    page: Int,
    box: RectF,
    strokes: List<List<PointF>>,
    width: Float,
    color: Int = Color.BLACK,
): ByteArray {
    val points = strokes.flatten()
    require(points.isNotEmpty() && width > 0 && box.width() > 0 && box.height() > 0) { "Nothing to sign with" }
    val left = points.minOf { it.x } - width / 2
    val top = points.minOf { it.y } - width / 2
    val inkWidth = points.maxOf { it.x } + width / 2 - left
    val inkHeight = points.maxOf { it.y } + width / 2 - top
    return edit(pdf) {
        val form = PDFormXObject(this)
        form.resources = PDResources()
        form.bBox = PDRectangle(inkWidth, inkHeight)
        PDPageContentStream(this, form, form.contentStream.createOutputStream(COSName.FLATE_DECODE)).use { ink ->
            ink.setStrokingColor(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f)
            ink.setLineWidth(width)
            ink.setLineCapStyle(1)
            ink.setLineJoinStyle(1)
            strokes
                .filter { it.isNotEmpty() }
                .forEach { ink.stroke(it.map { p -> PointF(p.x - left, inkHeight - (p.y - top)) }) }
        }
        val target = getPage(page)
        target.stamp(this) { size ->
            val scale = min(box.width() / inkWidth, box.height() / inkHeight)
            val x = box.left + (box.width() - inkWidth * scale) / 2
            val y = size.height - box.bottom + (box.height() - inkHeight * scale) / 2
            transform(Matrix(scale, 0f, 0f, scale, x, y))
            drawForm(form)
        }
    }
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.mark(
    pdf: ByteArray,
    page: Int,
    markup: Markup,
    quads: List<Quad>,
    color: Int = markup.color,
): ByteArray {
    require(quads.isNotEmpty()) { "Nothing to mark" }
    return edit(pdf) {
        val target = getPage(page)
        val points =
            quads
                .flatMap { listOf(it.topLeft, it.topRight, it.bottomLeft, it.bottomRight) }
                .map { target.userPoint(it.x, it.y) }
        val annotation =
            PDAnnotationTextMarkup(markup.subtype).apply {
                rectangle = points.bounds()
                quadPoints = points.flatMap { listOf(it.x, it.y) }.toFloatArray()
                this.color = color.pdColor()
                constantOpacity = if (markup == Markup.HIGHLIGHT) 0.5f else 1f
                isPrinted = true
                creationDate = Calendar.getInstance()
                setModifiedDate(Calendar.getInstance())
            }
        target.add(this, annotation)
    }
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.note(pdf: ByteArray, page: Int, at: PointF, text: String): ByteArray =
    edit(pdf) {
        val target = getPage(page)
        val center = target.userPoint(at.x, at.y)
        val note =
            PDAnnotationText().apply {
                name = PDAnnotationText.NAME_NOTE
                contents = text
                rectangle = PDRectangle(center.x - 12f, center.y - 12f, 24f, 24f)
                color = Color.rgb(255, 214, 0).pdColor()
                isPrinted = true
                isNoZoom = true
                isNoRotate = true
                creationDate = Calendar.getInstance()
                setModifiedDate(Calendar.getInstance())
            }
        target.add(this, note)
    }

/** @agent claude-opus-5-5 */
suspend fun Pdf.flatten(pdf: ByteArray): ByteArray =
    edit(pdf) {
        documentCatalog.acroForm?.let { form ->
            form.xfa = null
            try {
                if (form.needAppearances) form.refreshAppearances()
            } catch (_: IOException) {
                form.needAppearances = false
            }
            form.flatten()
        }
        burnMarks()
    }

/** @agent claude-opus-5-6 */
internal fun PDDocument.burnMarks(): Boolean {
    var isMarked = false
    pages.forEach { page ->
        val (links, marks) = page.annotations.partition { it is PDAnnotationLink }
        if (marks.isEmpty()) return@forEach
        PDPageContentStream(this, page, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
            marks.forEach { content.burn(it) }
        }
        page.annotations = links
        isMarked = true
    }
    return isMarked
}

/** @agent claude-opus-5-5 */
suspend fun Pdf.removeAnnotations(pdf: ByteArray): ByteArray = edit(pdf) { pages.forEach { it.removeMarkup() } }

/** @agent claude-opus-5-5 */
internal fun PDPage.removeMarkup() {
    annotations = annotations.filter { it is PDAnnotationLink || it is PDAnnotationWidget }
}

/** @agent claude-opus-5-5 */
private fun PDPage.add(document: PDDocument, annotation: PDAnnotation) {
    annotation.page = this
    annotations = annotations + annotation
    annotation.constructAppearances(document)
}

/** @agent claude-opus-5-5 */
private fun List<PointF>.bounds(): PDRectangle {
    val left = minOf { it.x }
    val bottom = minOf { it.y }
    return PDRectangle(left, bottom, max(maxOf { it.x } - left, 1f), max(maxOf { it.y } - bottom, 1f))
}

/** @agent claude-opus-5-5 */
private fun Int.pdColor(): PDColor =
    PDColor(
        floatArrayOf(Color.red(this) / 255f, Color.green(this) / 255f, Color.blue(this) / 255f),
        PDDeviceRGB.INSTANCE,
    )

/** @agent claude-opus-5-5 */
private fun PDPageContentStream.stroke(points: List<PointF>) {
    var start = points.first()
    moveTo(start.x, start.y)
    for (at in 1 until points.size - 1) {
        val control = points[at]
        val end = PointF((control.x + points[at + 1].x) / 2, (control.y + points[at + 1].y) / 2)
        curveTo(
            start.x + (control.x - start.x) * 2 / 3,
            start.y + (control.y - start.y) * 2 / 3,
            end.x + (control.x - end.x) * 2 / 3,
            end.y + (control.y - end.y) * 2 / 3,
            end.x,
            end.y,
        )
        start = end
    }
    points.last().let { lineTo(it.x, it.y) }
    stroke()
}

/** @agent claude-opus-5-5 */
internal fun PDPageContentStream.burn(annotation: PDAnnotation) {
    if (annotation.isHidden || annotation.isNoView || annotation.isInvisible) return
    val appearance = annotation.normalAppearanceStream ?: return
    val rect = annotation.rectangle ?: return
    val box = appearance.bBox ?: return
    val drawn = RectF().also { box.transform(appearance.matrix).computeBounds(it, true) }
    if (drawn.width() <= 0f || drawn.height() <= 0f) return
    val scaleX = rect.width / drawn.width()
    val scaleY = rect.height / drawn.height()
    saveGraphicsState()
    transform(
        Matrix(scaleX, 0f, 0f, scaleY, rect.lowerLeftX - drawn.left * scaleX, rect.lowerLeftY - drawn.top * scaleY)
    )
    drawForm(appearance)
    restoreGraphicsState()
}
