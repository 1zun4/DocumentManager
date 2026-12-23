package net.ccbluex.documentmanager.tools

import android.util.SizeF
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerEvent
import kotlin.math.max
import kotlin.math.min
import net.ccbluex.documentmanager.scan.Area

/** @agent claude-opus-5-6 */
internal class Zoom(private val isWhole: Boolean) {
    private var scale by mutableFloatStateOf(0f)
    private var offset by mutableStateOf(Offset.Zero)

    fun place(room: Size, page: SizeF, focus: Area? = null): Rect {
        val whole = whole(room, page)
        val width = if (scale > 0f) whole * scale else if (isWhole) whole else room.width
        val size = Size(width, width * page.height / page.width)
        val at = if (scale > 0f || focus == null) offset else room.center - focus.middle * (width / page.width)
        return Rect(Offset(edge(room.width, size.width, at.x), edge(room.height, size.height, at.y)), size)
    }

    fun change(room: Size, page: SizeF, center: Offset, pan: Offset, zoom: Float) {
        val before = place(room, page)
        val whole = whole(room, page)
        scale = (before.width / whole * zoom).coerceIn(1f, max(8f, room.width / whole * 3))
        offset = center + pan - (center - before.topLeft) * (whole * scale / before.width)
    }

    fun show(room: Size, page: SizeF, place: Rect) {
        scale = place.width / whole(room, page)
        offset = place.topLeft
    }

    fun close(room: Size, page: SizeF, line: Line, height: Float): Rect {
        val whole = place(room, page).width / page.width
        val magnification = max(whole, min(height / line.size, room.width / page.width * 2.5f))
        val size = Size(page.width, page.height) * magnification
        val margin = (room.width - (line.right - line.left) * magnification) / 2
        val left = max(room.width * 0.25f, margin)
        val at = Offset(left, room.height * 0.6f) - Offset(line.left, line.baseline) * magnification
        return Rect(Offset(edge(room.width, size.width, at.x), edge(room.height, size.height, at.y)), size)
    }

    private fun whole(room: Size, page: SizeF): Float = min(room.width, room.height * page.width / page.height)

    private fun edge(room: Float, size: Float, at: Float): Float =
        if (size <= room) (room - size) / 2 else at.coerceIn(room - size, 0f)
}

/** @agent claude-opus-5-6 */
internal val Area.middle: Offset
    get() = Offset((left + right) / 2, (top + bottom) / 2)

/** @agent claude-opus-5-6 */
internal fun PointerEvent.zoom(onZoom: (center: Offset, pan: Offset, by: Float) -> Unit) {
    val center = calculateCentroid(useCurrent = false)
    if (center.isSpecified) onZoom(center, calculatePan(), calculateZoom())
}
