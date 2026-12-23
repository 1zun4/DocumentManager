package net.ccbluex.documentmanager.reader

import android.graphics.PointF
import android.graphics.RectF
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import java.util.Calendar

/** @agent claude-opus-5-5 */
internal enum class Mark(val subtype: String, val color: FloatArray) {
    HIGHLIGHT(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT, floatArrayOf(1f, 0.86f, 0.3f)),
    UNDERLINE(PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE, floatArrayOf(0.14f, 0.36f, 0.31f)),
}

/** @agent claude-opus-5-5 */
internal data class StickyNote(val page: Int, val index: Int, val area: RectF, val text: String)

/** @agent claude-opus-5-5 */
internal data class Area(val page: Int, val bounds: List<RectF>)

/** @agent claude-opus-5-5 */
internal fun PDDocument.mark(page: Int, areas: List<RectF>, mark: Mark, text: String) {
    val target = getPage(page)
    val corners = areas.flatMap { area ->
        listOf(
            target.toUserSpace(area.left, area.top),
            target.toUserSpace(area.right, area.top),
            target.toUserSpace(area.left, area.bottom),
            target.toUserSpace(area.right, area.bottom),
        )
    }
    val annotation =
        PDAnnotationTextMarkup(mark.subtype).apply {
            rectangle = corners.bounds()
            quadPoints = corners.flatMap { listOf(it.x, it.y) }.toFloatArray()
            color = PDColor(mark.color, PDDeviceRGB.INSTANCE)
            contents = text
            isPrinted = true
            creationDate = Calendar.getInstance()
            constructAppearances(this@mark)
        }
    target.annotations = target.annotations + annotation
}

/** @agent claude-opus-5-5 */
internal fun PDDocument.addNote(page: Int, x: Float, y: Float, text: String) {
    val target = getPage(page)
    val center = target.toUserSpace(x, y)
    val note =
        PDAnnotationText().apply {
            rectangle = PDRectangle(center.x - 12f, center.y - 12f, 24f, 24f)
            contents = text
            name = PDAnnotationText.NAME_NOTE
            color = PDColor(floatArrayOf(1f, 0.82f, 0.25f), PDDeviceRGB.INSTANCE)
            isPrinted = true
            creationDate = Calendar.getInstance()
            constructAppearances(this@addNote)
        }
    target.annotations = target.annotations + note
}

/** @agent claude-opus-5-5 */
internal fun PDDocument.changeNote(note: StickyNote, text: String?) {
    val target = getPage(note.page)
    val existing = target.annotations.filterIsInstance<PDAnnotationText>().getOrNull(note.index) ?: return
    if (text == null) {
        target.annotations = target.annotations - existing
        return
    }
    existing.contents = text
    existing.setModifiedDate(Calendar.getInstance())
    existing.constructAppearances(this)
}

/** @agent claude-opus-5-5 */
internal fun PDDocument.stickyNotes(): List<StickyNote> = pages.flatMapIndexed { page, target ->
    target.annotations.filterIsInstance<PDAnnotationText>().mapIndexedNotNull { index, note ->
        val box = note.rectangle ?: return@mapIndexedNotNull null
        val first = target.fromUserSpace(box.lowerLeftX, box.lowerLeftY)
        val second = target.fromUserSpace(box.upperRightX, box.upperRightY)
        val area =
            RectF(
                minOf(first.x, second.x),
                minOf(first.y, second.y),
                maxOf(first.x, second.x),
                maxOf(first.y, second.y),
            )
        StickyNote(page, index, area, note.contents.orEmpty())
    }
}

/** @agent claude-opus-5-5 */
internal fun PDDocument.underlines(): List<Area> = pages.flatMapIndexed { page, target ->
    target.annotations
        .filterIsInstance<PDAnnotationTextMarkup>()
        .filter { it.subtype == Mark.UNDERLINE.subtype }
        .map { markup ->
            val lines =
                (markup.quadPoints ?: FloatArray(0))
                    .toList()
                    .chunked(8)
                    .filter { it.size == 8 }
                    .map { quad ->
                        val start = target.fromUserSpace(quad[4], quad[5])
                        val end = target.fromUserSpace(quad[6], quad[7])
                        val y = maxOf(start.y, end.y)
                        RectF(minOf(start.x, end.x), y - 0.4f, maxOf(start.x, end.x), y + 0.8f)
                    }
            Area(page, lines)
        }
}

/** @agent claude-opus-5-5 */
private fun List<PointF>.bounds(): PDRectangle {
    val left = minOf { it.x }
    val bottom = minOf { it.y }
    return PDRectangle(left, bottom, maxOf { it.x } - left, maxOf { it.y } - bottom)
}

/** @agent claude-opus-5-5 */
internal fun PDPage.toUserSpace(x: Float, y: Float): PointF {
    val box = cropBox
    return when (turn) {
        90 -> PointF(box.lowerLeftX + y, box.lowerLeftY + x)
        180 -> PointF(box.upperRightX - x, box.lowerLeftY + y)
        270 -> PointF(box.upperRightX - y, box.upperRightY - x)
        else -> PointF(box.lowerLeftX + x, box.upperRightY - y)
    }
}

/** @agent claude-opus-5-5 */
internal fun PDPage.fromUserSpace(x: Float, y: Float): PointF {
    val box = cropBox
    return when (turn) {
        90 -> PointF(y - box.lowerLeftY, x - box.lowerLeftX)
        180 -> PointF(box.upperRightX - x, y - box.lowerLeftY)
        270 -> PointF(box.upperRightY - y, box.upperRightX - x)
        else -> PointF(x - box.lowerLeftX, box.upperRightY - y)
    }
}

/** @agent claude-opus-5-5 */
private val PDPage.turn: Int
    get() = (rotation % 360 + 360) % 360
