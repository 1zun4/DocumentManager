package net.ccbluex.documentmanager.reader

import android.graphics.PointF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.ccbluex.documentmanager.R

/** @agent claude-opus-5-5 */
internal class Signature(val strokes: List<List<PointF>>, val width: Float) {
    fun fit(center: PointF, pageWidth: Float, pageHeight: Float): Signature {
        val points = strokes.flatten()
        val left = points.minOf { it.x }
        val right = points.maxOf { it.x }
        val top = points.minOf { it.y }
        val bottom = points.maxOf { it.y }
        val scale = minOf(pageWidth * 0.35f, 180f) / maxOf(right - left, bottom - top, 1f)
        val halfWidth = (right - left) * scale / 2
        val halfHeight = (bottom - top) * scale / 2
        val x = center.x.coerceIn(halfWidth, maxOf(halfWidth, pageWidth - halfWidth))
        val y = center.y.coerceIn(halfHeight, maxOf(halfHeight, pageHeight - halfHeight))
        val placed = strokes.map { stroke ->
            stroke.map {
                PointF(x + (it.x - (left + right) / 2) * scale, y + (it.y - (top + bottom) / 2) * scale)
            }
        }
        return Signature(placed, (width * scale).coerceIn(0.8f, 3f))
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SignaturePad(
    strokes: SnapshotStateList<List<Offset>>,
    onDismiss: () -> Unit,
    onDone: (Signature) -> Unit,
) {
    var current by remember { mutableStateOf(emptyList<Offset>()) }
    val width = with(LocalDensity.current) { 3.dp.toPx() }
    val ink = MaterialTheme.colorScheme.onSurface
    ModalBottomSheet(onDismissRequest = onDismiss, sheetGesturesEnabled = false) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.reader_sign_title), style = MaterialTheme.typography.titleMedium)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Canvas(
                    Modifier.fillMaxWidth().height(220.dp).pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            current = listOf(down.position)
                            do {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                if (change != null && change.positionChanged()) {
                                    current = current + change.position
                                    change.consume()
                                }
                            } while (change?.pressed == true)
                            strokes += current
                            current = emptyList()
                        }
                    }
                ) {
                    (strokes + listOf(current)).forEach {
                        drawPath(path(it), ink, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { strokes.clear() }, enabled = strokes.isNotEmpty()) {
                    Text(stringResource(R.string.reader_clear))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(
                    onClick = { onDone(Signature(strokes.map { stroke -> stroke.map { PointF(it.x, it.y) } }, width)) },
                    enabled = strokes.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.done))
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
private fun path(points: List<Offset>): Path =
    Path().apply {
        if (points.isEmpty()) return@apply
        moveTo(points.first().x, points.first().y)
        for (index in 1 until points.size - 1) {
            val control = points[index]
            val next = points[index + 1]
            quadraticTo(control.x, control.y, (control.x + next.x) / 2, (control.y + next.y) / 2)
        }
        lineTo(points.last().x + if (points.size == 1) 0.01f else 0f, points.last().y)
    }
