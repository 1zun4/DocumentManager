package net.ccbluex.documentmanager.tools

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlin.math.hypot
import kotlin.math.min
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.crop
import net.ccbluex.documentmanager.pdf.render

/** @agent claude-opus-5-5 */
private enum class Grip {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    WHOLE,
}

/** @agent claude-opus-5-5 */
private fun Rect.dragged(grip: Grip, by: Offset): Rect {
    val least = 0.05f
    return when (grip) {
        Grip.TOP_LEFT ->
            copy(left = (left + by.x).coerceIn(0f, right - least), top = (top + by.y).coerceIn(0f, bottom - least))
        Grip.TOP_RIGHT ->
            copy(right = (right + by.x).coerceIn(left + least, 1f), top = (top + by.y).coerceIn(0f, bottom - least))
        Grip.BOTTOM_LEFT ->
            copy(left = (left + by.x).coerceIn(0f, right - least), bottom = (bottom + by.y).coerceIn(top + least, 1f))
        Grip.BOTTOM_RIGHT ->
            copy(right = (right + by.x).coerceIn(left + least, 1f), bottom = (bottom + by.y).coerceIn(top + least, 1f))
        Grip.WHOLE -> translate(by.x.coerceIn(-left, 1f - right), by.y.coerceIn(-top, 1f - bottom))
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun CropTool(model: ToolsModel, frame: Frame) {
    val count = model.sizes.size
    var page by rememberSaveable { mutableIntStateOf(0) }
    var area by remember { mutableStateOf(Rect(0.05f, 0.05f, 0.95f, 0.95f)) }
    var isEveryPage by rememberSaveable { mutableStateOf(true) }
    val document = model.document
    val preview by
        produceState<ImageBitmap?>(null, page, document) {
            value =
                try {
                    model.pdf.render(document, page, 1080).asImageBitmap()
                } catch (_: IOException) {
                    null
                }
        }
    val action =
        Action(stringResource(R.string.tools_crop)) {
            val fraction = RectF(area.left, area.top, area.right, area.bottom)
            val pages = if (isEveryPage) null else setOf(page)
            model.run { Outcome.Document(crop(document, fraction, pages)) }
        }
    ToolPage(model, frame, action) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            PageSwitcher(page, count) { page = it }
            CropFrame(preview, area, { area = it }, Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp))
            if (count > 1) {
                Segments(
                    options =
                        listOf(
                            true to stringResource(R.string.tools_crop_all),
                            false to stringResource(R.string.tools_crop_one),
                        ),
                    selected = isEveryPage,
                    onSelect = { isEveryPage = it },
                )
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun CropFrame(preview: ImageBitmap?, area: Rect, onChange: (Rect) -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        if (preview == null) {
            CircularProgressIndicator()
            return@BoxWithConstraints
        }
        val aspect = preview.width.toFloat() / preview.height
        val width = min(maxWidth.value, maxHeight.value * aspect)
        Box(Modifier.size(width.dp, (width / aspect).dp)) {
            Image(preview, null, Modifier.fillMaxSize())
            CropOverlay(area, onChange)
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun CropOverlay(area: Rect, onChange: (Rect) -> Unit) {
    val current by rememberUpdatedState(area)
    val change by rememberUpdatedState(onChange)
    val reach = with(LocalDensity.current) { 40.dp.toPx() }
    val primary = MaterialTheme.colorScheme.primary
    var grip by remember { mutableStateOf<Grip?>(null) }
    Canvas(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { start ->
                    grip = gripAt(current, start, Size(size.width.toFloat(), size.height.toFloat()), reach)
                },
                onDrag = { pointer, amount ->
                    pointer.consume()
                    grip?.let { change(current.dragged(it, Offset(amount.x / size.width, amount.y / size.height))) }
                },
                onDragEnd = { grip = null },
            )
        }
    ) {
        val box =
            Rect(area.left * size.width, area.top * size.height, area.right * size.width, area.bottom * size.height)
        val shade = Color.Black.copy(alpha = 0.45f)
        drawRect(shade, Offset.Zero, Size(size.width, box.top))
        drawRect(shade, Offset(0f, box.bottom), Size(size.width, size.height - box.bottom))
        drawRect(shade, Offset(0f, box.top), Size(box.left, box.height))
        drawRect(shade, Offset(box.right, box.top), Size(size.width - box.right, box.height))
        drawRect(primary, box.topLeft, box.size, style = Stroke(2.dp.toPx()))
        listOf(box.topLeft, box.topRight, box.bottomLeft, box.bottomRight).forEach {
            drawCircle(primary, 8.dp.toPx(), it)
        }
    }
}

/** @agent claude-opus-5-5 */
private fun gripAt(area: Rect, at: Offset, size: Size, reach: Float): Grip? {
    val corners =
        mapOf(
            Grip.TOP_LEFT to Offset(area.left, area.top),
            Grip.TOP_RIGHT to Offset(area.right, area.top),
            Grip.BOTTOM_LEFT to Offset(area.left, area.bottom),
            Grip.BOTTOM_RIGHT to Offset(area.right, area.bottom),
        )
    val nearest = corners.minBy { (_, corner) -> hypot(corner.x * size.width - at.x, corner.y * size.height - at.y) }
    val distance = hypot(nearest.value.x * size.width - at.x, nearest.value.y * size.height - at.y)
    return when {
        distance <= reach -> nearest.key
        area.contains(Offset(at.x / size.width, at.y / size.height)) -> Grip.WHOLE
        else -> null
    }
}
