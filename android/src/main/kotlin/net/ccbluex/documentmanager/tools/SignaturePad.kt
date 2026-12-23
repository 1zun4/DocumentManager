package net.ccbluex.documentmanager.tools

import android.graphics.PointF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.Ink
import net.ccbluex.documentmanager.pdf.PEN

/** @agent claude-opus-5-6 */
private val strokeSaver =
    listSaver<List<List<Offset>>, FloatArray>(
        save = { strokes -> strokes.map { stroke -> stroke.flatMap { listOf(it.x, it.y) }.toFloatArray() } },
        restore = { saved -> saved.map { stroke -> stroke.toList().chunked(2) { (x, y) -> Offset(x, y) } } },
    )

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SignaturePad(onDismiss: () -> Unit, onDone: (Ink) -> Unit) {
    var strokes by rememberSaveable(stateSaver = strokeSaver) { mutableStateOf(emptyList()) }
    val pen = with(LocalDensity.current) { 3.dp.toPx() }
    BackHandler(onBack = onDismiss)
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.tools_sign_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.cancel)) }
                },
                actions = {
                    TextButton(onClick = { strokes = emptyList() }, enabled = strokes.isNotEmpty()) {
                        Text(stringResource(R.string.tools_sign_clear))
                    }
                    Button(
                        onClick = { onDone(Ink.of(strokes.map { stroke -> stroke.map { PointF(it.x, it.y) } }, pen)) },
                        enabled = strokes.isNotEmpty(),
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Text(stringResource(R.string.done))
                    }
                },
            )
        }
    ) { padding ->
        BoxWithConstraints(
            Modifier.padding(padding).padding(horizontal = 16.dp).padding(bottom = 16.dp).fillMaxSize()
        ) {
            val isUpright = maxHeight > maxWidth
            val height = if (isUpright) maxWidth * 0.7f else maxHeight
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Pad(strokes, pen, Modifier.height(height)) { strokes = strokes + listOf(it) }
                if (isUpright) Hint(stringResource(R.string.tools_sign_turn))
            }
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Pad(strokes: List<List<Offset>>, pen: Float, modifier: Modifier, onStroke: (List<Offset>) -> Unit) {
    var current by remember { mutableStateOf(emptyList<Offset>()) }
    val add by rememberUpdatedState(onStroke)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.White,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    current = listOf(down.position)
                    do {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        val passed = change?.run { historical.map { it.position } + position }.orEmpty()
                        passed.forEach { if ((it - current.last()).getDistance() > 2.dp.toPx()) current = current + it }
                        change?.consume()
                    } while (change?.pressed == true)
                    add(current)
                    current = emptyList()
                }
            }
        ) {
            val line = size.height * 0.72f
            drawLine(Color.LightGray, Offset(size.width * 0.05f, line), Offset(size.width * 0.95f, line), 1.dp.toPx())
            (strokes + listOf(current)).forEach { draw(it, Color(PEN), pen) }
        }
    }
}
