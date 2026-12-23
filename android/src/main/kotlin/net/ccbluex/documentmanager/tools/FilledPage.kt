package net.ccbluex.documentmanager.tools

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.magnifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import kotlin.math.min
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.Entry
import net.ccbluex.documentmanager.pdf.Ink
import net.ccbluex.documentmanager.pdf.Letters
import net.ccbluex.documentmanager.pdf.PEN
import net.ccbluex.documentmanager.pdf.pen
import net.ccbluex.documentmanager.scan.Area

/** @agent claude-opus-5-6 */
private class View(
    private val filling: Filling,
    private val letters: Letters,
    private val zoom: Zoom,
    private val textHeight: Float,
    page: State<PagePicture>,
    closeness: State<Float>,
) {
    private val closeness by closeness
    val page by page
    var room by mutableStateOf(Size.Zero)
    var finger by mutableStateOf(Offset.Unspecified)

    val place: Rect
        get() {
            val entry = filling.selected?.let(filling.entries::getOrNull) ?: filling.entries.lastOrNull()
            val free = zoom.place(room, page.size, entry?.let(letters::area))
            val line = filling.line?.takeIf { closeness > 0f } ?: return free
            return lerp(free, zoom.close(room, page.size, line, textHeight), closeness)
        }

    val scale: Float
        get() = place.width / page.size.width

    fun hold() {
        if (closeness == 0f) zoom.show(room, page.size, place)
    }

    fun change(event: PointerEvent) {
        if (filling.isFollowing) zoom.show(room, page.size, place)
        filling.isFollowing = false
        event.zoom { center, pan, by -> zoom.change(room, page.size, center, pan, by) }
    }
}

/** @agent claude-opus-5-6 */
@Composable
internal fun FilledPage(
    page: PagePicture,
    filling: Filling,
    letters: Letters,
    zoom: Zoom,
    canChange: Boolean,
    modifier: Modifier = Modifier,
) {
    val textHeight = with(LocalDensity.current) { 18.dp.toPx() }
    val shown = rememberUpdatedState(page)
    val closeness = animateFloatAsState(if (filling.isFollowing) 1f else 0f)
    val view = remember(filling, zoom, textHeight) { View(filling, letters, zoom, textHeight, shown, closeness) }
    val primary = MaterialTheme.colorScheme.primary
    Box(
        modifier
            .windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal))
            .clipToBounds()
            .onSizeChanged { view.room = it.toSize() }
    ) {
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = page.description }
                .magnifier(
                    sourceCenter = { view.finger },
                    zoom = 2f,
                    size = DpSize(200.dp, 80.dp),
                    cornerRadius = 12.dp,
                )
                .pointerInput(filling, view, canChange) { if (canChange) touches(filling, view) }
        ) {
            val place = view.place
            val scale = view.scale
            draw(page, place)
            filling.typed?.line?.let { underline(it, place.topLeft, scale, primary) }
            filling.shown.forEach { draw(it, filling.filled.ink, place.topLeft, scale, letters) }
            filling.selected?.let(filling.shown::getOrNull)?.let {
                frame(letters.area(it), place.topLeft, scale, primary)
            }
        }
        filling.entries.forEachIndexed { index, entry ->
            Found(entry, letters.area(entry), view.place.topLeft, view.scale) { filling.select(index) }
        }
    }
}

/** @agent claude-opus-5-6 */
private suspend fun PointerInputScope.touches(filling: Filling, view: View) = awaitEachGesture {
    val down = awaitFirstDown().position
    view.hold()
    val page = view.page
    val scale = view.scale
    val at = (down - view.place.topLeft) / scale
    val reach = 24.dp.toPx() / scale
    val grab = filling.grab(at, reach)
    var isStroke = false
    var isZoom = false
    do {
        val event = awaitPointerEvent()
        val finger = event.changes.first().position
        isZoom = isZoom || event.changes.count { it.pressed } > 1
        isStroke = isStroke || isZoom || (finger - down).getDistance() > viewConfiguration.touchSlop
        val isDrag = isStroke && !isZoom && grab != null
        view.finger = if (isDrag) finger else Offset.Unspecified
        if (isDrag) filling.drag(grab, (finger - down) / scale, page) else if (isStroke) view.change(event)
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
    view.finger = Offset.Unspecified
    filling.drop(isKept = !isZoom)
    if (!isStroke) filling.tap(page, at, reach)
}

/** @agent claude-opus-5-6 */
@Composable
private fun Found(entry: Entry, area: Area, origin: Offset, scale: Float, onSelect: () -> Unit) {
    val name =
        when (entry) {
            is Entry.Text -> stringResource(R.string.tools_fill_found_text, entry.text)
            is Entry.Cross -> stringResource(R.string.tools_fill_cross)
            is Entry.Signature -> stringResource(R.string.tools_fill_signature)
        }
    val size = with(LocalDensity.current) { DpSize((area.width * scale).toDp(), (area.height * scale).toDp()) }
    Box(
        Modifier.offset { (origin + Offset(area.left, area.top) * scale).round() }
            .size(size)
            .semantics {
                contentDescription = name
                onClick {
                    onSelect()
                    true
                }
            }
    )
}

/** @agent claude-opus-5-6 */
private fun DrawScope.underline(line: Line, origin: Offset, scale: Float, color: Color) {
    val y = line.baseline + line.size * 0.25f
    val end = min(line.right, line.left + line.size * 14)
    drawLine(color, origin + Offset(line.left, y) * scale, origin + Offset(end, y) * scale, 2.dp.toPx())
}

/** @agent claude-opus-5-6 */
private fun DrawScope.frame(area: Area, origin: Offset, scale: Float, color: Color) {
    val around = 6.dp.toPx()
    val topLeft = origin + Offset(area.left, area.top) * scale - Offset(around, around)
    val size = Size(area.width * scale + around * 2, area.height * scale + around * 2)
    drawRect(color, topLeft, size, style = Stroke(2.dp.toPx()))
    val corner = topLeft + Offset(size.width, size.height)
    drawCircle(Color.White, 10.dp.toPx(), corner)
    drawCircle(color, 8.dp.toPx(), corner)
}

/** @agent claude-opus-5-6 */
private fun DrawScope.draw(entry: Entry, ink: Ink?, origin: Offset, scale: Float, letters: Letters) {
    fun at(x: Float, y: Float) = origin + Offset(x, y) * scale
    val color = Color(PEN)
    when (entry) {
        is Entry.Cross -> {
            val pen = entry.area.pen
            val (left, top, right, bottom) = entry.area
            val edge = pen / 2
            drawLine(color, at(left + edge, top + edge), at(right - edge, bottom - edge), pen * scale, StrokeCap.Round)
            drawLine(color, at(right - edge, top + edge), at(left + edge, bottom - edge), pen * scale, StrokeCap.Round)
        }
        is Entry.Signature ->
            ink?.strokes?.forEach { stroke ->
                val points = ink.points(stroke, entry.area).map { at(it.x, it.y) }
                draw(points, color, ink.pen * entry.area.width * scale)
            }
        is Entry.Text ->
            drawIntoCanvas { canvas ->
                val paint = letters.paint(entry.size * scale)
                letters.lines(entry).forEachIndexed { index, line ->
                    val start = at(entry.left, entry.baseline + index * Letters.PITCH * entry.size)
                    canvas.nativeCanvas.drawText(line, start.x, start.y, paint)
                }
            }
    }
}

/** @agent claude-opus-5-6 */
internal fun DrawScope.draw(points: List<Offset>, color: Color, width: Float) {
    val first = points.firstOrNull() ?: return
    val path =
        Path().apply {
            moveTo(first.x, first.y)
            for (index in 1 until points.size - 1) {
                val control = points[index]
                val end = (control + points[index + 1]) / 2f
                quadraticTo(control.x, control.y, end.x, end.y)
            }
            lineTo(points.last().x + if (points.size == 1) 0.01f else 0f, points.last().y)
        }
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
