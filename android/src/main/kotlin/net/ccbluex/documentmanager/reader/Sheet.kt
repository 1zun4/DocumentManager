package net.ccbluex.documentmanager.reader

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.pdf.PdfPoint
import kotlin.math.roundToInt
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.theme.figures

/** @agent claude-opus-5-5 */
internal sealed interface Sheet {
    /** @agent claude-opus-5-5 */
    data object Contents : Sheet

    /** @agent claude-opus-5-5 */
    data object GoTo : Sheet

    /** @agent claude-opus-5-6 */
    data object Options : Sheet

    /** @agent claude-opus-5-5 */
    data object Style : Sheet

    /** @agent claude-opus-5-5 */
    data object Signature : Sheet

    /** @agent claude-opus-5-5 */
    data class Note(val at: PdfPoint, val note: StickyNote?) : Sheet
}

/** @agent claude-opus-5-5 */
@Composable
internal fun Sheets(state: ReaderState) {
    when (val sheet = state.sheet) {
        Sheet.Contents -> ContentsSheet(state)
        Sheet.GoTo -> GoToDialog(state)
        Sheet.Options -> OptionsSheet(state)
        Sheet.Style -> StyleSheet(state)
        Sheet.Signature -> SignaturePad(state.strokes, onDismiss = state::dropSignature, onDone = state::sign)
        is Sheet.Note -> NoteDialog(state, sheet)
        null -> Unit
    }
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContentsSheet(state: ReaderState) {
    ModalBottomSheet(onDismissRequest = { state.sheet = null }) {
        Text(
            stringResource(R.string.reader_contents),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn {
            items(state.outline) { heading ->
                ListItem(
                    onClick = { state.goTo(heading.page) },
                    trailingContent = {
                        Text(
                            "${heading.page + 1}",
                            style = MaterialTheme.typography.bodyMedium.figures,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                ) {
                    Text(heading.title, Modifier.padding(start = (heading.level * 16).dp))
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun GoToDialog(state: ReaderState) {
    val field = rememberTextFieldState()
    val number = field.text.toString().trim().toIntOrNull()?.takeIf { it in 1..state.pageCount }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = { state.sheet = null },
        title = { Text(stringResource(R.string.reader_go_to_page)) },
        text = {
            OutlinedTextField(
                state = field,
                label = { Text(stringResource(R.string.reader_page_number)) },
                placeholder = { Text(stringResource(R.string.reader_page_range, state.pageCount)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                onKeyboardAction = { number?.let { state.goTo(it - 1) } },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { number?.let { state.goTo(it - 1) } }, enabled = number != null) {
                Text(stringResource(R.string.reader_go))
            }
        },
        dismissButton = { TextButton(onClick = { state.sheet = null }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionsSheet(state: ReaderState) {
    ModalBottomSheet(
        onDismissRequest = { state.sheet = null },
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            ReadingOptions(state) { state.sheet = null }
        }
    }
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StyleSheet(state: ReaderState) {
    val reflow = state.reflow
    val paper = reflow.paper ?: if (isSystemInDarkTheme()) Paper.DARK else Paper.LIGHT
    ModalBottomSheet(onDismissRequest = { state.sheet = null }) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Label(R.string.reader_font)
            Choice(Font.entries, reflow.font, { state.reflow = reflow.copy(font = it) }) {
                Text(stringResource(it.label), fontFamily = it.family)
            }
            Label(R.string.reader_size)
            ValueSlider(
                value = reflow.size.toFloat(),
                range = 12f..32f,
                onChange = { state.reflow = reflow.copy(size = it.roundToInt()) },
                steps = 9,
            )
            Label(R.string.reader_line_length)
            ValueSlider(
                value = reflow.width.toFloat(),
                range = 30f..90f,
                onChange = { state.reflow = reflow.copy(width = it.roundToInt()) },
                steps = 5,
            )
            Label(R.string.reader_colors)
            Choice(Paper.entries, paper, { state.reflow = reflow.copy(paper = it) }) { Text(stringResource(it.label)) }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Label(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** @agent claude-opus-5-5 */
@Composable
private fun <T> Choice(options: List<T>, selected: T, onSelect: (T) -> Unit, label: @Composable (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) {
                label(option)
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun NoteDialog(state: ReaderState, sheet: Sheet.Note) {
    val field = rememberTextFieldState(sheet.note?.text.orEmpty())
    val text = field.text.toString().trim()
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = { state.sheet = null },
        title = { Text(stringResource(R.string.reader_note)) },
        text = {
            OutlinedTextField(
                state = field,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { state.saveNote(sheet.at, sheet.note, text) }, enabled = text.isNotEmpty()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            val note = sheet.note
            if (note != null) {
                TextButton(onClick = { state.removeNote(note) }) { Text(stringResource(R.string.reader_remove)) }
            } else {
                TextButton(onClick = { state.sheet = null }) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** @agent claude-opus-5-5 */
private val Font.label: Int
    get() =
        when (this) {
            Font.SERIF -> R.string.reader_font_serif
            Font.SANS -> R.string.reader_font_sans
            Font.MONO -> R.string.reader_font_mono
        }

/** @agent claude-opus-5-5 */
private val Paper.label: Int
    get() =
        when (this) {
            Paper.LIGHT -> R.string.reader_paper_light
            Paper.SEPIA -> R.string.reader_paper_sepia
            Paper.DARK -> R.string.reader_paper_dark
        }
