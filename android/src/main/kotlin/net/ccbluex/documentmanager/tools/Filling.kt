package net.ccbluex.documentmanager.tools

import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Today
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import java.time.LocalDate
import kotlin.math.max
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.pdf.Entry
import net.ccbluex.documentmanager.pdf.Ink
import net.ccbluex.documentmanager.pdf.Letters
import net.ccbluex.documentmanager.scan.Area

/** @agent claude-opus-5-6 */
enum class Writing(@StringRes val label: Int, @StringRes val hint: Int, val icon: ImageVector) {
    TEXT(R.string.tools_fill_text, R.string.tools_fill_text_hint, Icons.Outlined.TextFields),
    CROSS(R.string.tools_fill_cross, R.string.tools_fill_cross_hint, Icons.Outlined.Close),
    DATE(R.string.tools_fill_date, R.string.tools_fill_date_hint, Icons.Outlined.Today),
    SIGNATURE(R.string.tools_fill_signature, R.string.tools_fill_signature_hint, Icons.Outlined.Draw),
}

/** @agent claude-opus-5-6 */
@Serializable data class Filled(val entries: Map<Int, List<Entry>> = emptyMap(), val ink: Ink? = null)

/** @agent claude-opus-5-6 */
@Serializable data class Typed(val line: Line, val index: Int? = null)

/** @agent claude-opus-5-6 */
@Serializable data class Signing(val at: List<Float>? = null)

/** @agent claude-opus-5-6 */
internal class Filling(private val letters: Letters) {
    private var steps by mutableStateOf(listOf(Filled()))

    var page by mutableIntStateOf(0)
        private set

    var writing by mutableStateOf(Writing.TEXT)
        private set

    var selected by mutableStateOf<Int?>(null)
        private set

    var typed by mutableStateOf<Typed?>(null)
        private set

    var signing by mutableStateOf<Signing?>(null)
        private set

    var moved by mutableStateOf<Entry?>(null)
        private set

    var line by mutableStateOf<Line?>(null)
        private set

    var isFollowing by mutableStateOf(false)

    val input = TextFieldState()

    val filled: Filled
        get() = steps.last()

    @get:StringRes
    val hint: Int
        get() = if (selected == null) writing.hint else R.string.tools_fill_selected_hint

    val canUndo: Boolean
        get() = steps.size > 1 && typed == null

    val isEmpty: Boolean
        get() = filled.entries.values.all { it.isEmpty() } && (typed == null || input.text.isBlank())

    val entries: List<Entry>
        get() = filled.entries[page].orEmpty()

    val shown: List<Entry>
        get() {
            val typed = typed
            val draft = typed?.line?.entry(input.text.toString(), letters)
            return when {
                typed == null -> selected?.let { at -> moved?.let { replaced(at, it) } } ?: entries
                typed.index == null -> entries + listOfNotNull(draft)
                else -> replaced(typed.index, draft)
            }
        }

    fun writable(text: String): String = letters.writable(text)

    fun turnTo(page: Int) {
        rest()
        this.page = page
    }

    fun choose(writing: Writing) {
        rest()
        this.writing = writing
    }

    fun undo() {
        selected = null
        steps = steps.dropLast(1)
    }

    fun rest() {
        val typed = typed
        val text = input.text.trim().toString()
        this.typed = null
        isFollowing = false
        selected = null
        moved = null
        if (typed == null) return
        val entry = typed.line.entry(text, letters).takeIf { text.isNotEmpty() }
        val old = typed.index?.let(entries::getOrNull)
        if (entry == old) return
        write(if (typed.index == null) entries + listOfNotNull(entry) else replaced(typed.index, entry))
    }

    fun tap(page: PagePicture, at: Offset, reach: Float) {
        val wasSelected = selected
        rest()
        val hit = nearest(at, reach / 3)
        when {
            hit != null ->
                if (hit == wasSelected && entries.getOrNull(hit) is Entry.Text) change(hit) else selected = hit
            wasSelected == null -> write(page, at, reach)
        }
    }

    private fun write(page: PagePicture, at: Offset, reach: Float) {
        val spot = Spot(page, at, entries.map(letters::area))
        when (writing) {
            Writing.TEXT -> type(Typed(spot.line), "")
            Writing.CROSS -> cross(spot.cross(reach))
            Writing.DATE -> write(entries + spot.line.entry(LocalDate.now().formatted(), letters))
            Writing.SIGNATURE -> {
                val ink = filled.ink
                if (ink == null) signing = Signing(listOf(at.x, at.y)) else sign(spot.signature(ink))
            }
        }
    }

    private fun cross(cross: Entry.Cross) {
        val there = entries.indexOfFirst { it is Entry.Cross && it.area.covers(cross.area) }
        if (there >= 0) selected = there else write(entries + cross)
    }

    private fun sign(signature: Entry.Signature) {
        write(entries + signature)
        selected = entries.lastIndex
    }

    fun change(index: Int) {
        when (val entry = entries.getOrNull(index)) {
            is Entry.Text -> {
                val line = Line(entry.left, entry.right, entry.baseline, entry.size, entry.right)
                type(Typed(line, index), entry.text)
            }
            is Entry.Signature -> signing = Signing()
            else -> Unit
        }
    }

    private fun type(typed: Typed, text: String) {
        selected = null
        input.setTextAndPlaceCursorAtEnd(text)
        this.typed = typed
        line = typed.line
        isFollowing = true
    }

    fun signed(ink: Ink, page: PagePicture) {
        val at = signing?.at
        signing = null
        if (at == null) {
            steps = steps + Filled(filled.entries.mapValues { (_, old) -> old.map { it.redrawn(ink) } }, ink)
            return
        }
        val signature = Spot(page, Offset(at[0], at[1]), entries.map(letters::area)).signature(ink)
        steps = steps + Filled(filled.entries + (this.page to entries + signature), ink)
        selected = entries.lastIndex
    }

    fun stopSigning() {
        signing = null
    }

    fun select(index: Int) {
        rest()
        selected = index
    }

    fun remove(index: Int) {
        selected = null
        write(replaced(index, null))
    }

    fun scale(index: Int, by: Float) {
        entries.getOrNull(index)?.let { write(replaced(index, it.scaled(by, around = 0.5f))) }
        selected = index
    }

    fun grab(at: Offset, reach: Float): Grab? {
        if (typed != null) return null
        val chosen = selected?.let { index -> entries.getOrNull(index)?.let { index to letters.area(it) } }
        if (chosen != null) {
            val (index, area) = chosen
            val toCorner = (at - Offset(area.right, area.bottom)).getDistance()
            val toMiddle = (at - area.middle).getDistance()
            if (toCorner < reach && toCorner < toMiddle) return Grab(index, isCorner = true)
        }
        return nearest(at, reach / 2)?.let { Grab(it, isCorner = false) }
    }

    fun drag(grip: Grab, way: Offset, page: PagePicture) {
        val entry = entries.getOrNull(grip.index) ?: return
        selected = grip.index
        val area = letters.area(entry)
        moved =
            if (grip.isCorner) {
                val by = max((area.width + way.x) / area.width, (area.height + way.y) / area.height).coerceIn(0.2f, 8f)
                entry.scaled(by, around = 0f)
            } else {
                val x = way.x.coerceIn(-area.left, max(-area.left, page.size.width - area.right))
                val y = way.y.coerceIn(-area.top, max(-area.top, page.size.height - area.bottom))
                entry.moved(x, y)
            }
    }

    fun drop(isKept: Boolean) {
        val entry = moved
        val index = selected
        moved = null
        if (isKept && entry != null && index != null) write(replaced(index, entry))
    }

    private fun nearest(at: Offset, reach: Float): Int? {
        fun distance(area: Area) =
            max(
                max(0f, max(area.left - at.x, at.x - area.right)),
                max(0f, max(area.top - at.y, at.y - area.bottom)),
            )
        return entries.indices
            .reversed()
            .minByOrNull { distance(letters.area(entries[it])) }
            ?.takeIf { distance(letters.area(entries[it])) <= reach }
    }

    private fun replaced(index: Int, entry: Entry?): List<Entry> = entries.flatMapIndexed { at, old ->
        if (at == index) listOfNotNull(entry) else listOf(old)
    }

    private fun write(entries: List<Entry>) {
        steps = steps + filled.copy(entries = filled.entries + (page to entries))
    }

    /** @agent claude-opus-5-6 */
    @Serializable
    private data class Saved(
        val steps: List<Map<Int, List<Entry>>>,
        val inks: List<Ink>,
        val ink: List<Int>,
        val page: Int,
        val writing: Writing,
        val selected: Int?,
        val typed: Typed?,
        val text: String,
        val signing: Signing?,
    )

    companion object {
        fun saver(letters: Letters, size: Int): Saver<Filling, String> =
            Saver(
                save = { filling -> "$size ${Json.encodeToString(filling.saved())}" },
                restore = { saved ->
                    saved
                        .takeIf { it.substringBefore(' ') == "$size" }
                        ?.let { Filling(letters).apply { restore(Json.decodeFromString(it.substringAfter(' '))) } }
                },
            )

        private fun Filling.saved(): Saved {
            val last = steps.takeLast(20)
            val inks = last.mapNotNull { it.ink }.distinct()
            return Saved(
                steps = last.map { it.entries },
                inks = inks,
                ink = last.map { inks.indexOf(it.ink) },
                page = page,
                writing = writing,
                selected = selected,
                typed = typed,
                text = input.text.toString(),
                signing = signing,
            )
        }

        private fun Filling.restore(saved: Saved) {
            steps = saved.steps.zip(saved.ink) { entries, ink -> Filled(entries, saved.inks.getOrNull(ink)) }
            page = saved.page
            writing = saved.writing
            selected = saved.selected
            typed = saved.typed
            line = saved.typed?.line
            isFollowing = saved.typed != null
            signing = saved.signing
            input.setTextAndPlaceCursorAtEnd(saved.text)
        }
    }
}

/** @agent claude-opus-5-6 */
internal class Grab(val index: Int, val isCorner: Boolean)

/** @agent claude-opus-5-6 */
private fun Entry.moved(x: Float, y: Float): Entry =
    when (this) {
        is Entry.Text -> copy(left = left + x, baseline = baseline + y, right = max(right, right + x))
        is Entry.Cross -> copy(area = area.moved(x, y))
        is Entry.Signature -> copy(area = area.moved(x, y))
    }

/** @agent claude-opus-5-6 */
private fun Entry.scaled(by: Float, around: Float): Entry =
    when (this) {
        is Entry.Text -> copy(size = size * by)
        is Entry.Cross -> copy(area = area.scaled(by, around))
        is Entry.Signature -> copy(area = area.scaled(by, around))
    }

/** @agent claude-opus-5-6 */
private fun Entry.redrawn(ink: Ink): Entry {
    if (this !is Entry.Signature) return this
    val half = area.height / ink.height / 2
    val middle = (area.left + area.right) / 2
    return copy(area = area.copy(left = middle - half, right = middle + half))
}

/** @agent claude-opus-5-6 */
private fun Area.moved(x: Float, y: Float) = Area(left + x, top + y, right + x, bottom + y)

/** @agent claude-opus-5-6 */
private fun Area.scaled(by: Float, around: Float): Area {
    val x = left + width * around
    val y = top + height * around
    return Area(x - (x - left) * by, y - (y - top) * by, x + (right - x) * by, y + (bottom - y) * by)
}

/** @agent claude-opus-5-6 */
private fun Area.covers(other: Area): Boolean =
    (other.left + other.right) / 2 in left..right && (other.top + other.bottom) / 2 in top..bottom
