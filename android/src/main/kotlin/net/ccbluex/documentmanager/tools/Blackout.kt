package net.ccbluex.documentmanager.tools

import android.util.SizeF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.lock.LocalIsClosed
import net.ccbluex.documentmanager.pdf.Pdf
import net.ccbluex.documentmanager.pdf.blackOut
import net.ccbluex.documentmanager.pdf.render
import net.ccbluex.documentmanager.pdf.text
import net.ccbluex.documentmanager.scan.Area
import net.ccbluex.documentmanager.scan.PlacedWord
import net.ccbluex.documentmanager.scan.Recurrence
import net.ccbluex.documentmanager.scan.hidden
import net.ccbluex.documentmanager.scan.recurrences
import net.ccbluex.documentmanager.sorting.Secrets

/** @agent claude-opus-5-6 */
private fun boxSaver(size: Int): Saver<List<Map<Int, List<Area>>>, String> =
    Saver(
        save = { steps -> "$size ${Json.encodeToString(steps.takeLast(20))}" },
        restore = { saved ->
            saved.takeIf { it.substringBefore(' ') == "$size" }?.let { Json.decodeFromString(it.substringAfter(' ')) }
        },
    )

/** @agent claude-opus-5-6 */
@Composable
fun BlackoutTool(model: ToolsModel, frame: Frame) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var steps by rememberSaveable(stateSaver = boxSaver(model.document.size)) { mutableStateOf(listOf(emptyMap())) }
    val boxes = steps.last()
    val outcome = (model.work as? Work.Done)?.outcome
    val copy = (outcome as? Outcome.Document)?.pdf
    val start = blackOut(model)
    var isLeaving by rememberSaveable { mutableStateOf(false) }
    var isShared by rememberSaveable { mutableStateOf(false) }
    val isUnsaved = (boxes.isNotEmpty() || model.isGoingOn) && !isShared
    val back = {
        when {
            model.work != Work.Idle -> model.stop()
            isUnsaved -> isLeaving = true
            else -> frame.onBack()
        }
    }
    LaunchedEffect(model.sizes, page) { model.read(page) }
    LaunchedEffect(steps) { isShared = false }
    BackHandler(enabled = model.work != Work.Idle || isUnsaved, onBack = back)

    val action = Action(stringResource(R.string.tools_blackout), boxes.isNotEmpty()) { start(boxes, false) }
    val share = { result: ToolResult ->
        isShared = true
        frame.onResult(result)
    }
    ToolPage(model, Frame(frame.title, back, share), action) {
        Column(Modifier.fillMaxSize()) {
            if (copy == null) {
                Guide(canUndo = steps.size > 1 && model.work == Work.Idle) { steps = steps.dropLast(1) }
            }
            PageSwitcher(page, model.sizes.size) { page = it }
            val drawn =
                Boxes(boxes[page].orEmpty(), canChange = model.work == Work.Idle) { changed ->
                    steps = steps + (boxes + (page to changed)).filterValues { it.isNotEmpty() }
                }
            CurrentPage(model, copy, page, drawn, Modifier.weight(1f).fillMaxWidth())
        }
    }
    if (isLeaving) LeaveDialog(onLeave = frame.onBack, onStay = { isLeaving = false })
    val again = (outcome as? Outcome.Recurrences)?.takeUnless { LocalIsClosed.current }
    if (again != null) {
        RecurrenceDialog(
            found = again.found,
            onCover = { picked ->
                val all = boxes.with(picked)
                steps = steps + all
                start(all, true)
            },
            onLeave = { start(boxes, true) },
            onDismiss = model::reset,
        )
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Guide(canUndo: Boolean, onUndo: () -> Unit) {
    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Hint(stringResource(R.string.tools_blackout_hint)) }
        TextButton(onClick = onUndo, enabled = canUndo) { Text(stringResource(R.string.undo)) }
    }
}

/** @agent claude-opus-5-6 */
private fun Map<Int, List<Area>>.with(picked: List<Recurrence>): Map<Int, List<Area>> =
    picked
        .flatMap { it.places.entries }
        .fold(this) { all, (page, areas) -> all + (page to all[page].orEmpty() + areas) }

/** @agent claude-opus-5-6 */
@Composable
private fun blackOut(model: ToolsModel): (boxes: Map<Int, List<Area>>, isAsked: Boolean) -> Unit {
    val untitled = stringResource(R.string.untitled)
    val newTitle = stringResource(R.string.tools_title_blackout)
    val done = stringResource(R.string.tools_blackout_done)
    val open = stringResource(R.string.tools_copy_open)
    return { boxes, isAsked ->
        model.run(relock = false) { progress ->
            val words = model.awaitWords(progress)
            val found = if (isAsked) emptyList() else withContext(Dispatchers.Default) { recurrences(words, boxes) }
            if (found.isNotEmpty()) return@run Outcome.Recurrences(found)
            val made = blackOut(TitledPdf(model.title, model.document), words, boxes, progress)
            Outcome.Document(
                made.pdf,
                newTitle = newTitle.format(made.title.ifBlank { untitled }),
                summary = if (model.password == null) done else "$done $open",
                secrets = made.secrets,
            )
        }
    }
}

/** @agent claude-opus-5-6 */
internal suspend fun Pdf.blackOut(
    source: TitledPdf,
    words: Map<Int, List<PlacedWord>>,
    boxes: Map<Int, List<Area>>,
    onProgress: (Float) -> Unit = {},
): TitledPdf {
    val copy = blackOut(source.pdf, boxes, onProgress)
    return withContext(Dispatchers.Default) {
        val isUnreadable = boxes.keys.any { words[it].isNullOrEmpty() }
        val covered = hidden(words, boxes).map { it.text } + if (isUnreadable) listOf(source.title) else emptyList()
        val secrets = Secrets(covered.joinToString(" "), text(copy).joinToString("\n"))
        TitledPdf(secrets.without(source.title), copy, secrets)
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun CurrentPage(model: ToolsModel, copy: ByteArray?, page: Int, drawn: Boxes, modifier: Modifier) {
    val size = model.sizes.getOrNull(page)
    val image = picture(model, copy ?: model.document, page, size)
    if (image == null || size == null) {
        Box(modifier, Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val boxes = if (copy == null) drawn else Boxes.Done
    val count = boxes.areas.size
    val description = pluralStringResource(R.plurals.tools_blackout_boxes, count, page + 1, count)
    BoxedPage(PagePicture(image, size, model.words[page].orEmpty(), description), boxes, modifier)
}

/** @agent claude-opus-5-6 */
@Composable
private fun picture(model: ToolsModel, pdf: ByteArray, page: Int, size: SizeF?): ImageBitmap? {
    val image by
        produceState<ImageBitmap?>(null, pdf, page, size) {
            value = null
            if (size == null) return@produceState
            val width = (3000 * size.width / max(size.width, size.height)).roundToInt()
            value =
                try {
                    model.pdf.render(pdf, page, width).asImageBitmap()
                } catch (_: IOException) {
                    null
                }
        }
    return image
}

/** @agent claude-opus-5-6 */
@Composable
private fun LeaveDialog(onLeave: () -> Unit, onStay: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text(stringResource(R.string.tools_blackout_discard)) },
        confirmButton = { TextButton(onClick = onLeave) { Text(stringResource(R.string.review_discard)) } },
        dismissButton = { TextButton(onClick = onStay) { Text(stringResource(R.string.review_keep)) } },
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun RecurrenceDialog(
    found: List<Recurrence>,
    onCover: (List<Recurrence>) -> Unit,
    onLeave: () -> Unit,
    onDismiss: () -> Unit,
) {
    var left by remember { mutableStateOf(emptySet<Recurrence>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_blackout_again)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.tools_blackout_again_text), Modifier.padding(bottom = 8.dp))
                found.forEach { recurrence ->
                    RecurrenceRow(recurrence, recurrence !in left) { isPicked ->
                        left = if (isPicked) left - recurrence else left + recurrence
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onCover(found - left) }, enabled = left.size < found.size) {
                Text(stringResource(R.string.tools_blackout_too))
            }
        },
        dismissButton = { TextButton(onClick = onLeave) { Text(stringResource(R.string.tools_blackout_leave)) } },
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun RecurrenceRow(recurrence: Recurrence, isPicked: Boolean, onPick: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = isPicked, onValueChange = onPick, role = Role.Checkbox)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = isPicked, onCheckedChange = null)
        Column(Modifier.padding(start = 16.dp)) {
            Text(
                recurrence.text,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val pages = recurrence.places.keys.joinToString(", ") { "${it + 1}" }
            Hint(pluralStringResource(R.plurals.tools_blackout_pages, recurrence.places.size, pages))
        }
    }
}
