package net.ccbluex.documentmanager.tools

import android.graphics.PointF
import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlin.math.min
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.render
import net.ccbluex.documentmanager.pdf.sign

/** @agent claude-opus-5-5 */
@Composable
fun SignTool(model: ToolsModel, frame: Frame) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var isPlacing by remember { mutableStateOf(false) }
    val width = with(LocalDensity.current) { 3.dp.toPx() }
    if (isPlacing) {
        Placement(model, Frame(frame.title, { isPlacing = false }, frame.onResult), strokes, width)
    } else {
        Pad(model, frame, strokes, width) { isPlacing = true }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Pad(
    model: ToolsModel,
    frame: Frame,
    strokes: SnapshotStateList<List<Offset>>,
    width: Float,
    onNext: () -> Unit,
) {
    ToolPage(model, frame, Action(stringResource(R.string.tools_sign_next), strokes.isNotEmpty(), onNext)) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Hint(stringResource(R.string.tools_sign_draw))
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().height(240.dp),
            ) {
                Canvas(
                    Modifier.fillMaxSize()
                        .pointerInput(strokes) {
                            detectDragGestures(
                                onDragStart = { strokes.add(listOf(it)) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    strokes[strokes.lastIndex] = strokes.last() + change.position
                                },
                            )
                        }
                        .pointerInput(strokes) { detectTapGestures { strokes.add(listOf(it)) } }
                ) {
                    strokes.forEach { ink(it, width) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { strokes.removeAt(strokes.lastIndex) }, enabled = strokes.isNotEmpty()) {
                    Text(stringResource(R.string.tools_sign_undo))
                }
                TextButton(onClick = strokes::clear, enabled = strokes.isNotEmpty()) {
                    Text(stringResource(R.string.tools_sign_clear))
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Placement(model: ToolsModel, frame: Frame, strokes: List<List<Offset>>, width: Float) {
    var page by remember { mutableIntStateOf(0) }
    var center by remember { mutableStateOf(Offset(0.7f, 0.85f)) }
    val share = rememberSliderState(value = 0.35f, trackRange = 0.15f..0.9f)
    val ink = remember(strokes) { bounds(strokes, width) }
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
        Action(stringResource(R.string.tools_sign), model.sizes.isNotEmpty()) {
            val size = model.sizes[page]
            val boxWidth = share.value * size.width
            val boxHeight = boxWidth * ink.height / ink.width
            val left = center.x * size.width - boxWidth / 2
            val top = center.y * size.height - boxHeight / 2
            val box = RectF(left, top, left + boxWidth, top + boxHeight)
            val lines = strokes.map { stroke -> stroke.map { PointF(it.x, it.y) } }
            model.run { Outcome.Document(sign(document, page, box, lines, width)) }
        }
    ToolPage(model, frame, action) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Hint(stringResource(R.string.tools_sign_place))
            PageSwitcher(page, model.sizes.size) { page = it }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val image = preview
                if (image == null) {
                    CircularProgressIndicator()
                } else {
                    val aspect = image.width.toFloat() / image.height
                    val shownWidth = min(maxWidth.value, maxHeight.value * aspect)
                    Box(Modifier.size(shownWidth.dp, (shownWidth / aspect).dp)) {
                        Image(image, null, Modifier.fillMaxSize())
                        Canvas(
                            Modifier.fillMaxSize().pointerInput(Unit) {
                                detectDragGestures { change, amount ->
                                    change.consume()
                                    center =
                                        Offset(
                                            (center.x + amount.x / size.width).coerceIn(0f, 1f),
                                            (center.y + amount.y / size.height).coerceIn(0f, 1f),
                                        )
                                }
                            }
                        ) {
                            val factor = share.value * size.width / ink.width
                            withTransform({
                                translate(
                                    center.x * size.width - ink.width * factor / 2,
                                    center.y * size.height - ink.height * factor / 2,
                                )
                                scale(factor, factor, Offset.Zero)
                            }) {
                                strokes.forEach { stroke -> ink(stroke.map { it - ink.topLeft }, width) }
                            }
                        }
                    }
                }
            }
            Text(stringResource(R.string.tools_sign_size), style = MaterialTheme.typography.labelLarge)
            Slider(state = share, onValueChange = { share.value = it })
        }
    }
}

/** @agent claude-opus-5-5 */
private fun bounds(strokes: List<List<Offset>>, width: Float): Rect {
    val points = strokes.flatten()
    return Rect(
        points.minOf { it.x } - width / 2,
        points.minOf { it.y } - width / 2,
        points.maxOf { it.x } + width / 2,
        points.maxOf { it.y } + width / 2,
    )
}

/** @agent claude-opus-5-5 */
private fun DrawScope.ink(points: List<Offset>, width: Float) {
    if (points.size == 1) {
        drawCircle(Color.Black, width / 2, points.first())
        return
    }
    val path =
        Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
    drawPath(path, Color.Black, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
