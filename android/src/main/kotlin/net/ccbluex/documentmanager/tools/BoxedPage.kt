package net.ccbluex.documentmanager.tools

import android.util.SizeF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.magnifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke as Outline
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import net.ccbluex.documentmanager.pdf.aroundInk
import net.ccbluex.documentmanager.scan.Area
import net.ccbluex.documentmanager.scan.PlacedWord
import net.ccbluex.documentmanager.scan.Stroke
import net.ccbluex.documentmanager.scan.box

/** @agent claude-opus-5-6 */
class PagePicture(val image: ImageBitmap, val size: SizeF, val words: List<PlacedWord>, val description: String)

/** @agent claude-opus-5-6 */
class Boxes(val areas: List<Area>, val canChange: Boolean, val onChange: (List<Area>) -> Unit) {
    companion object {
        val Done: Boxes = Boxes(emptyList(), canChange = false) {}
    }
}

/** @agent claude-opus-5-6 */
@Composable
fun BoxedPage(page: PagePicture, boxes: Boxes, modifier: Modifier = Modifier) {
    val zoom = remember(boxes === Boxes.Done) { Zoom(isWhole = boxes === Boxes.Done) }
    val shown by rememberUpdatedState(page)
    val covered by rememberUpdatedState(boxes)
    var draft by remember { mutableStateOf<Area?>(null) }
    var finger by remember { mutableStateOf(Offset.Unspecified) }
    val primary = MaterialTheme.colorScheme.primary
    Canvas(
        modifier
            .windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal))
            .clipToBounds()
            .semantics { contentDescription = page.description }
            .magnifier(sourceCenter = { finger }, zoom = 2f, size = DpSize(200.dp, 80.dp), cornerRadius = 12.dp)
            .pointerInput(zoom) {
                fingers(
                    canDraw = { covered.canChange },
                    onZoom = { center, pan, by -> zoom.change(size.toSize(), shown.size, center, pan, by) },
                    onMove = { touch ->
                        val place = zoom.place(size.toSize(), shown.size)
                        draft = touch?.let { box(place, shown, it) }
                        finger = touch?.at ?: Offset.Unspecified
                    },
                    onUp = { touch ->
                        val drawn = draft
                        val place = zoom.place(size.toSize(), shown.size)
                        val scale = place.width / shown.size.width
                        val hit = covered.areas.nearest((touch.at - place.topLeft) / scale, 16.dp.toPx() / scale)
                        when {
                            drawn != null -> covered.onChange(covered.areas + drawn)
                            hit != null && !touch.isStroke && covered.canChange -> covered.onChange(covered.areas - hit)
                        }
                    },
                )
            }
    ) {
        val place = zoom.place(size, page.size)
        drawImage(
            image = page.image,
            dstOffset = IntOffset(place.left.roundToInt(), place.top.roundToInt()),
            dstSize = IntSize(place.width.roundToInt(), place.height.roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
        val scale = place.width / page.size.width
        boxes.areas.forEach { cover(it, place.topLeft, scale, Color.Black) }
        draft?.let {
            cover(it, place.topLeft, scale, Color.Black.copy(alpha = 0.5f))
            cover(it, place.topLeft, scale, primary, isOutline = true)
        }
    }
}

/** @agent claude-opus-5-6 */
private fun DrawScope.cover(area: Area, origin: Offset, scale: Float, color: Color, isOutline: Boolean = false) =
    drawRect(
        color = color,
        topLeft = origin + Offset(area.left, area.top) * scale,
        size = Size(area.width, area.height) * scale,
        style = if (isOutline) Outline(2.dp.toPx()) else Fill,
    )

/** @agent claude-opus-5-6 */
private class Zoom(private val isWhole: Boolean) {
    private var scale by mutableFloatStateOf(0f)
    private var offset by mutableStateOf(Offset.Zero)

    fun place(room: Size, page: SizeF): Rect {
        val whole = whole(room, page)
        val width = if (scale > 0f) whole * scale else if (isWhole) whole else room.width
        val size = Size(width, width * page.height / page.width)
        return Rect(Offset(edge(room.width, size.width, offset.x), edge(room.height, size.height, offset.y)), size)
    }

    fun change(room: Size, page: SizeF, center: Offset, pan: Offset, zoom: Float) {
        val before = place(room, page)
        val whole = whole(room, page)
        scale = (before.width / whole * zoom).coerceIn(1f, max(8f, room.width / whole * 3))
        offset = center + pan - (center - before.topLeft) * (whole * scale / before.width)
    }

    private fun whole(room: Size, page: SizeF): Float = min(room.width, room.height * page.width / page.height)

    private fun edge(room: Float, size: Float, at: Float): Float =
        if (size <= room) (room - size) / 2 else at.coerceIn(room - size, 0f)
}

/** @agent claude-opus-5-6 */
private class Touch(private val down: Offset, private val slop: Float) {
    private var isAiming = true

    var from: Offset = down
        private set

    var at: Offset = down
        private set

    var isStroke: Boolean = false
        private set

    fun move(to: Offset) {
        at = to
        val way = to - down
        isStroke = isStroke || way.getDistance() > slop
        isAiming = isAiming && abs(way.x) < slop
        if (!isAiming) return
        isAiming = abs(way.y) < slop * 3
        from = if (isAiming) Offset(down.x, to.y) else down
    }
}

/** @agent claude-opus-5-6 */
private suspend fun PointerInputScope.fingers(
    canDraw: () -> Boolean,
    onZoom: (center: Offset, pan: Offset, by: Float) -> Unit,
    onMove: (Touch?) -> Unit,
    onUp: (Touch) -> Unit,
) = awaitEachGesture {
    val touch = Touch(awaitFirstDown().position, viewConfiguration.touchSlop)
    var isZoom = !canDraw()
    do {
        val event = awaitPointerEvent()
        isZoom = isZoom || event.changes.count { it.pressed } > 1
        if (isZoom) event.zoom(onZoom) else touch.move(event.changes.first().position)
        onMove(touch.takeIf { it.isStroke && !isZoom })
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
    if (!isZoom) onUp(touch)
    onMove(null)
}

/** @agent claude-opus-5-6 */
private fun PointerEvent.zoom(onZoom: (center: Offset, pan: Offset, by: Float) -> Unit) {
    val center = calculateCentroid(useCurrent = false)
    if (center.isSpecified) onZoom(center, calculatePan(), calculateZoom())
}

/** @agent claude-opus-5-6 */
private fun PointerInputScope.box(place: Rect, page: PagePicture, touch: Touch): Area {
    val scale = place.width / page.size.width
    val start = (touch.from - place.topLeft) / scale
    val end = (touch.at - place.topLeft) / scale
    val drawn = page.words.box(Stroke(start.x, start.y, end.x, end.y), 12.dp.toPx() / scale)
    val box = page.image.asAndroidBitmap().aroundInk(drawn, page.image.width / page.size.width, limit = 400_000)
    return Area(
        box.left.coerceIn(0f, page.size.width),
        box.top.coerceIn(0f, page.size.height),
        box.right.coerceIn(0f, page.size.width),
        box.bottom.coerceIn(0f, page.size.height),
    )
}

/** @agent claude-opus-5-6 */
private fun List<Area>.nearest(point: Offset, reach: Float): Area? {
    fun distance(area: Area): Float {
        val across = max(0f, max(area.left - point.x, point.x - area.right))
        val down = max(0f, max(area.top - point.y, point.y - area.bottom))
        return max(across, down)
    }
    return reversed().minByOrNull(::distance)?.takeIf { distance(it) <= reach }
}
