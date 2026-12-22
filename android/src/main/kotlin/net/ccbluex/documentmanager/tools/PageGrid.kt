package net.ccbluex.documentmanager.tools

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.min
import kotlinx.coroutines.delay
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.Page
import net.ccbluex.documentmanager.pdf.arrange
import net.ccbluex.documentmanager.pdf.merge
import net.ccbluex.documentmanager.pdf.split

/** @agent claude-opus-5-5 */
@Composable
fun <T : Any> ReorderGrid(
    items: SnapshotStateList<T>,
    key: (T) -> Any,
    columns: GridCells,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
    content: @Composable (item: T, isDragged: Boolean) -> Unit,
) {
    val state = rememberLazyGridState()
    var dragged by remember { mutableStateOf<Any?>(null) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    val edge = with(LocalDensity.current) { 64.dp.toPx() }
    val padding = with(LocalDensity.current) { 12.dp.toPx() }
    val earlier = stringResource(R.string.tools_move_earlier)
    val later = stringResource(R.string.tools_move_later)

    fun at(position: Offset): LazyGridItemInfo? =
        state.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            position.x >= info.offset.x &&
                position.x < info.offset.x + info.size.width &&
                position.y >= info.offset.y &&
                position.y < info.offset.y + info.size.height
        }

    fun follow() {
        val current = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == dragged } ?: return
        val center =
            Offset(current.offset.x + current.size.width / 2f, current.offset.y + current.size.height / 2f) + offset
        val target = at(center)?.takeIf { it.key != dragged } ?: return
        items.add(target.index, items.removeAt(current.index))
        offset += Offset((current.offset.x - target.offset.x).toFloat(), (current.offset.y - target.offset.y).toFloat())
    }

    LaunchedEffect(dragged) {
        while (dragged != null) {
            val height = state.layoutInfo.viewportSize.height
            val step =
                when {
                    pointer.y < edge -> -12f
                    pointer.y > height - edge -> 12f
                    else -> 0f
                }
            if (step != 0f) offset += Offset(0f, state.scrollBy(step))
            delay(16)
        }
    }

    LazyVerticalGrid(
        columns = columns,
        state = state,
        contentPadding = PaddingValues(12.dp),
        modifier =
            modifier.pointerInput(items, isEnabled) {
                if (!isEnabled) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { position ->
                        dragged = at(position - Offset(padding, padding))?.key
                        offset = Offset.Zero
                        pointer = position
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        offset += amount
                        pointer = change.position
                        follow()
                    },
                    onDragEnd = { dragged = null },
                    onDragCancel = { dragged = null },
                )
            },
    ) {
        itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
            val isDragged = key(item) == dragged
            val motion =
                if (isDragged) {
                    Modifier.zIndex(1f).graphicsLayer {
                        translationX = offset.x
                        translationY = offset.y
                        scaleX = 1.05f
                        scaleY = 1.05f
                    }
                } else {
                    Modifier.animateItem()
                }
            Box(
                motion.semantics {
                    customActions =
                        listOfNotNull(
                            CustomAccessibilityAction(earlier) {
                                    items.add(index - 1, items.removeAt(index))
                                    true
                                }
                                .takeIf { index > 0 },
                            CustomAccessibilityAction(later) {
                                    items.add(index + 1, items.removeAt(index))
                                    true
                                }
                                .takeIf { index < items.lastIndex },
                        )
                }
            ) {
                content(item, isDragged)
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun PageTile(
    image: ImageBitmap?,
    label: String,
    modifier: Modifier = Modifier,
    rotation: Int = 0,
    isPicked: Boolean = false,
    isCut: Boolean = false,
) {
    val picked = stringResource(R.string.tools_selected)
    val isMarked = isPicked || isCut
    val edge = if (isMarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier.padding(4.dp).semantics { if (isPicked) stateDescription = picked },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(1f)
                .border(if (isMarked) 2.dp else 1.dp, edge, RoundedCornerShape(6.dp))
                .padding(6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Face(image, rotation)
            if (isPicked) Mark(Icons.Outlined.CheckCircle, null, Modifier.align(Alignment.TopEnd))
            if (isCut) {
                Mark(
                    Icons.Outlined.ContentCut,
                    stringResource(R.string.tools_split_starts),
                    Modifier.align(Alignment.TopStart),
                )
            }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Face(image: ImageBitmap?, rotation: Int) {
    val turn by animateFloatAsState(rotation.toFloat(), label = "turn")
    if (image == null) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    } else {
        Image(image, null, Modifier.fillMaxSize().graphicsLayer { rotationZ = turn }, contentScale = ContentScale.Fit)
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Mark(icon: ImageVector, description: String?, modifier: Modifier) {
    Icon(icon, description, modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
}

/** @agent claude-opus-5-5 */
@Composable
fun PagesTool(model: ToolsModel, frame: Frame) {
    val count = model.sizes.size
    val pages =
        remember(model.document, count) { mutableStateListOf<Page>().apply { addAll(List(count) { Page(it) }) } }
    var picked by remember(model.document, count) { mutableStateOf(emptySet<Int>()) }
    val isIdle = model.work == Work.Idle
    val isChanged =
        pages.size != count || pages.withIndex().any { (at, page) -> page.index != at || page.rotation % 360 != 0 }
    val action =
        Action(stringResource(R.string.tools_apply), isEnabled = isChanged && pages.isNotEmpty()) {
            val order = pages.toList()
            model.run { Outcome.Document(arrange(model.document, order)) }
        }
    fun turn(degrees: Int) {
        val targets = picked.ifEmpty { pages.map { it.index }.toSet() }
        pages.replaceAll { if (it.index in targets) it.copy(rotation = it.rotation + degrees) else it }
    }
    ToolPage(model, frame, action) {
        Column(Modifier.fillMaxSize()) {
            Text(
                stringResource(R.string.tools_pages_hint),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ReorderGrid(
                items = pages,
                key = { it.index },
                columns = GridCells.Adaptive(104.dp),
                modifier = Modifier.weight(1f),
                isEnabled = isIdle,
            ) { page, _ ->
                PageTile(
                    image = model.thumbnails.getOrNull(page.index),
                    label = "${page.index + 1}",
                    rotation = page.rotation,
                    isPicked = page.index in picked,
                    modifier =
                        Modifier.clickable(enabled = isIdle) {
                            picked = if (page.index in picked) picked - page.index else picked + page.index
                        },
                )
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                BarButton(Icons.AutoMirrored.Outlined.RotateLeft, stringResource(R.string.tools_turn_left), isIdle) {
                    turn(-90)
                }
                BarButton(Icons.AutoMirrored.Outlined.RotateRight, stringResource(R.string.tools_turn_right), isIdle) {
                    turn(90)
                }
                BarButton(
                    Icons.Outlined.Delete,
                    stringResource(R.string.tools_remove),
                    isEnabled = isIdle && picked.isNotEmpty() && picked.size < pages.size,
                ) {
                    pages.removeAll { it.index in picked }
                    picked = emptySet()
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun BarButton(
    icon: ImageVector,
    label: String,
    isEnabled: Boolean = true,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, enabled = isEnabled) {
        Icon(icon, null, Modifier.padding(end = 8.dp).size(18.dp))
        Text(label)
    }
}

/** @agent claude-opus-5-5 */
enum class SplitMode {
    EACH,
    EVERY,
    CHOSEN,
}

/** @agent claude-opus-5-5 */
fun ranges(mode: SplitMode, size: Int, starts: Set<Int>, count: Int): List<IntRange> =
    when (mode) {
        SplitMode.EACH -> (0 until count).map { it..it }
        SplitMode.EVERY -> (0 until count step size).map { it..min(it + size, count) - 1 }
        SplitMode.CHOSEN -> {
            val cuts = (starts + 0).filter { it in 0 until count }.sorted()
            cuts.mapIndexed { index, start -> start until (cuts.getOrNull(index + 1) ?: count) }
        }
    }

/** @agent claude-opus-5-5 */
@Composable
fun SplitTool(model: ToolsModel, frame: Frame) {
    val count = model.sizes.size
    var mode by rememberSaveable { mutableStateOf(SplitMode.EACH) }
    var size by rememberSaveable { mutableIntStateOf(2) }
    var starts by remember(model.document) { mutableStateOf(emptySet<Int>()) }
    val parts = ranges(mode, size, starts, count)
    val one = stringResource(R.string.tools_title_page)
    val several = stringResource(R.string.tools_title_pages)
    val titles = parts.map { part ->
        when (part.first) {
            part.last -> one.format(model.title, part.first + 1)
            else -> several.format(model.title, part.first + 1, part.last + 1)
        }
    }
    val action =
        Action(pluralStringResource(R.plurals.tools_split_action, parts.size, parts.size), parts.size > 1) {
            model.run { Outcome.Documents(titles.zip(split(model.document, parts), ::TitledPdf)) }
        }
    ToolPage(model, frame, action) {
        Column(Modifier.fillMaxSize()) {
            SplitOptions(mode, size, count, { mode = it }, { size = it })
            if (mode == SplitMode.CHOSEN) {
                Starts(model.thumbnails, starts, Modifier.weight(1f)) { index ->
                    starts = if (index in starts) starts - index else starts + index
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun SplitOptions(mode: SplitMode, size: Int, count: Int, onMode: (SplitMode) -> Unit, onSize: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Choices(
            options =
                listOf(
                    SplitMode.EACH to stringResource(R.string.tools_split_each),
                    SplitMode.EVERY to stringResource(R.string.tools_split_every),
                    SplitMode.CHOSEN to stringResource(R.string.tools_split_chosen),
                ),
            selected = mode,
            onSelect = onMode,
        )
        if (mode == SplitMode.EVERY) Stepper(size, 1..count.coerceAtLeast(1), onSize)
        if (mode == SplitMode.CHOSEN) Hint(stringResource(R.string.tools_split_chosen_hint))
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Starts(thumbnails: List<ImageBitmap?>, starts: Set<Int>, modifier: Modifier, onToggle: (Int) -> Unit) {
    LazyVerticalGrid(GridCells.Adaptive(104.dp), modifier, contentPadding = PaddingValues(12.dp)) {
        itemsIndexed(thumbnails) { index, image ->
            PageTile(
                image = image,
                label = "${index + 1}",
                modifier = Modifier.clickable(enabled = index > 0) { onToggle(index) },
                isCut = index > 0 && index in starts,
            )
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Stepper(value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.padding(start = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(value - 1) }, enabled = value > range.first) {
            Icon(Icons.Outlined.Remove, stringResource(R.string.tools_fewer))
        }
        Text(
            pluralStringResource(R.plurals.tools_split_size, value, value),
            style = MaterialTheme.typography.bodyLarge,
        )
        IconButton(onClick = { onChange(value + 1) }, enabled = value < range.last) {
            Icon(Icons.Outlined.Add, stringResource(R.string.tools_more))
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun MergeTool(model: ToolsModel, frame: Frame) {
    val documents = model.documents
    val order = remember(documents) { mutableStateListOf<Int>().apply { addAll(documents.indices) } }
    val combined = stringResource(R.string.tools_title_combined, documents[order.first()].title)
    val action =
        Action(stringResource(R.string.tools_merge_action), order.size > 1) {
            val pdfs = order.map { documents[it].pdf }
            model.run { Outcome.Document(merge(pdfs), newTitle = combined) }
        }
    ToolPage(model, frame, action) {
        Column(Modifier.fillMaxSize()) {
            Text(
                stringResource(R.string.tools_merge_hint),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ReorderGrid(
                items = order,
                key = { it },
                columns = GridCells.Fixed(1),
                modifier = Modifier.weight(1f),
            ) { index, _ ->
                Text(
                    documents[index].title,
                    Modifier.fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                        .padding(16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}
