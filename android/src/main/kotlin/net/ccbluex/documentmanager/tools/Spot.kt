package net.ccbluex.documentmanager.tools

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.pdf.Entry
import net.ccbluex.documentmanager.pdf.Ink
import net.ccbluex.documentmanager.pdf.Letters
import net.ccbluex.documentmanager.scan.Area
import net.ccbluex.documentmanager.scan.Blank
import net.ccbluex.documentmanager.scan.Raster
import net.ccbluex.documentmanager.scan.baseline
import net.ccbluex.documentmanager.scan.blank
import net.ccbluex.documentmanager.scan.printSize
import net.ccbluex.documentmanager.scan.raster
import net.ccbluex.documentmanager.scan.tickBox

/** @agent claude-opus-5-6 */
@Serializable
data class Line(val left: Float, val right: Float, val baseline: Float, val size: Float, val edge: Float) {
    fun entry(text: String, letters: Letters): Entry.Text {
        val fitting = (right - left) / letters.width(text).coerceAtLeast(0.1f)
        return Entry.Text(text, left, baseline, if (right < edge) fitting.coerceIn(size * 0.7f, size) else size, edge)
    }
}

/** @agent claude-opus-5-6 */
internal class Spot(private val page: PagePicture, private val at: Offset, private val written: List<Area>) {
    private val scale = page.image.width / page.size.width
    private val paper = max(page.size.width, page.size.height).let { if (it > 1200) it / 842 else 1f }
    private val size = (page.words.printSize(at.x, at.y) ?: (10.5f * paper)).coerceIn(9 * paper, 14 * paper)
    private val edge = page.size.width - size

    private val blank: Blank? by lazy {
        look(Area(0f, at.y - size * 4, page.size.width, at.y + size * 4)) { x, y, corner ->
            blank(x, y, size * scale)?.let {
                Blank(
                    corner.x + it.left / scale,
                    corner.x + it.right / scale,
                    corner.y + it.baseline / scale,
                )
            }
        }
    }

    val line: Line by lazy {
        val baseline = blank?.baseline ?: page.words.baseline(at.x, at.y) ?: (at.y + size * 0.35f)
        val beside = written.filter { it.top < baseline && it.bottom > baseline - size * 0.6f }
        val before = beside.filter { it.right <= at.x + size }.maxOfOrNull { it.right + size * 0.5f }
        val after = beside.filter { it.left >= at.x }.minOfOrNull { it.left - size * 0.5f }
        val left = max(blank?.left ?: at.x, before ?: 0f)
        val right = min(blank?.right ?: edge, after ?: edge)
        if (right - left > size * 2) Line(left, right, baseline, size, edge) else Line(at.x, edge, baseline, size, edge)
    }

    fun cross(reach: Float): Entry.Cross {
        val around = reach + size * 3
        val box =
            look(Area(at.x - around, at.y - around, at.x + around, at.y + around)) { x, y, corner ->
                tickBox(x, y, size * scale, reach * scale)?.let {
                    Area(
                        corner.x + it.left / scale,
                        corner.y + it.top / scale,
                        corner.x + it.right / scale,
                        corner.y + it.bottom / scale,
                    )
                }
            }
        val half = size * 0.45f
        return Entry.Cross(box ?: Area(at.x - half, at.y - half, at.x + half, at.y + half))
    }

    fun signature(ink: Ink): Entry.Signature {
        val start = if (blank == null) size else line.left
        val end = if (blank == null) edge else line.right
        val width = minOf(size * 12, size * 2.8f / ink.height, end - start)
        val height = width * ink.height
        val left = (at.x - width / 2).coerceIn(start, max(start, end - width))
        val bottom = line.baseline + height * 0.2f
        return Entry.Signature(Area(left, bottom - height, left + width, bottom))
    }

    private fun <T> look(window: Area, find: Raster.(x: Float, y: Float, corner: Offset) -> T?): T? {
        val image = page.image.asAndroidBitmap()
        val left = (window.left * scale).toInt().coerceIn(0, image.width - 1)
        val top = (window.top * scale).toInt().coerceIn(0, image.height - 1)
        val width = (window.right * scale).toInt().coerceAtMost(image.width) - left
        val height = (window.bottom * scale).toInt().coerceAtMost(image.height) - top
        if (width < 8 || height < 8) return null
        val part = Bitmap.createBitmap(image, left, top, width, height)
        val corner = Offset(left / scale, top / scale)
        return raster(part).find(at.x * scale - left, at.y * scale - top, corner)
    }
}
