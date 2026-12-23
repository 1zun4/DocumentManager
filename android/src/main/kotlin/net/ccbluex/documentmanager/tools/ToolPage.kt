package net.ccbluex.documentmanager.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.Change

/** @agent claude-opus-5-5 */
class Action(val label: String, val isEnabled: Boolean = true, val run: () -> Unit)

/** @agent claude-opus-5-5 */
class Frame(val title: String, val onBack: () -> Unit, val onResult: (ToolResult) -> Unit)

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolPage(model: ToolsModel, frame: Frame, action: Action?, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(frame.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = frame.onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
        bottomBar = { Panel(model, action, frame.onResult) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val outcome = (model.work as? Work.Done)?.outcome) {
                is Outcome.Text -> TextResult(outcome.text, outcome.isPartial)
                is Outcome.Changes -> ChangesResult(outcome.changes, outcome.isPartial)
                is Outcome.Note ->
                    Form { Text(stringResource(outcome.text), style = MaterialTheme.typography.bodyLarge) }
                else -> content()
            }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
internal fun Panel(model: ToolsModel, action: Action?, onResult: (ToolResult) -> Unit) {
    val work = model.work.takeUnless { it is Work.Done && it.outcome is Outcome.Recurrences } ?: Work.Idle
    if (work == Work.Idle && action == null) return
    Surface(tonalElevation = 2.dp) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (work) {
                Work.Idle ->
                    action?.let {
                        Button(onClick = it.run, enabled = it.isEnabled, modifier = Modifier.fillMaxWidth()) {
                            Text(it.label)
                        }
                    }
                is Work.Running -> Working(work.progress, model::stop)
                is Work.Failed -> Problem(stringResource(work.problem), model::retry)
                is Work.Done -> Finished(model, work.outcome, onResult)
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Working(progress: Float?, onStop: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.tools_working), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onStop) { Text(stringResource(R.string.tools_stop)) }
    }
    if (progress == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Problem(text: String, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            Modifier.weight(1f),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Finished(model: ToolsModel, outcome: Outcome, onResult: (ToolResult) -> Unit) {
    val context = LocalContext.current
    when (outcome) {
        is Outcome.Document -> DocumentChoices(model, outcome, onResult)
        is Outcome.Documents -> {
            val count = outcome.documents.size
            Button(onClick = { onResult(ToolResult.SaveAsNew(outcome.documents)) }, Modifier.fillMaxWidth()) {
                Text(pluralStringResource(R.plurals.tools_save_documents, count, count))
            }
            TextButton(
                onClick = { onResult(ToolResult.Share(fileNames(outcome.documents))) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.tools_share))
            }
        }
        is Outcome.Files -> {
            val count = outcome.files.size
            Button(onClick = { onResult(ToolResult.Share(outcome.files)) }, Modifier.fillMaxWidth()) {
                Text(pluralStringResource(R.plurals.tools_share_files, count, count))
            }
        }
        is Outcome.Text ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { copy(context, outcome.text) }, Modifier.weight(1f)) {
                    Text(stringResource(R.string.tools_copy))
                }
                Button(
                    onClick = {
                        onResult(ToolResult.Share(mapOf(fileName(model.title, "txt") to outcome.text.toByteArray())))
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.tools_share))
                }
            }
        is Outcome.Changes,
        is Outcome.Note ->
            Button(onClick = model::reset, Modifier.fillMaxWidth()) { Text(stringResource(R.string.done)) }
        is Outcome.Recurrences -> Unit
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun DocumentChoices(model: ToolsModel, outcome: Outcome.Document, onResult: (ToolResult) -> Unit) {
    val title = outcome.newTitle ?: model.title
    val copyTitle = naming(model.tool)(title)
    if (outcome.secrets != null) Text(title, style = MaterialTheme.typography.titleSmall)
    outcome.summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (outcome.newTitle == null) {
        Button(
            onClick = {
                onResult(ToolResult.Replace(outcome.pdf))
                model.replaced(outcome)
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.tools_replace))
        }
        OutlinedButton(
            onClick = { onResult(ToolResult.SaveAsNew(listOf(TitledPdf(copyTitle, outcome.pdf)))) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.tools_save_new))
        }
    } else {
        Button(
            onClick = { onResult(ToolResult.SaveAsNew(listOf(TitledPdf(title, outcome.pdf, outcome.secrets)))) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.tools_save_new))
        }
    }
    outcome.next?.let { next ->
        OutlinedButton(onClick = { model.goOn(outcome, next) }, Modifier.fillMaxWidth()) {
            Text(stringResource(next.title))
        }
    }
    TextButton(
        onClick = { onResult(ToolResult.Share(mapOf(fileName(title, "pdf") to outcome.pdf))) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.tools_share))
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun TextResult(text: String, isPartial: Boolean) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (isPartial) Hint(stringResource(R.string.tools_partial))
        SelectionContainer {
            Text(text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun ChangesResult(changes: List<Change>, isPartial: Boolean) {
    if (changes.isEmpty()) {
        Form {
            Text(stringResource(R.string.tools_compare_same), style = MaterialTheme.typography.bodyLarge)
            if (isPartial) Hint(stringResource(R.string.tools_partial))
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isPartial) item { Hint(stringResource(R.string.tools_partial)) }
        items(changes) { change ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.tools_page, change.page + 1),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    change.removed.forEach { ChangedLine(it, isAdded = false) }
                    change.added.forEach { ChangedLine(it, isAdded = true) }
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun ChangedLine(text: String, isAdded: Boolean) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            if (isAdded) Icons.Outlined.Add else Icons.Outlined.Remove,
            stringResource(if (isAdded) R.string.tools_compare_added else R.string.tools_compare_removed),
            Modifier.padding(end = 8.dp).size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isAdded) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textDecoration = if (isAdded) null else TextDecoration.LineThrough,
        )
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun Form(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** @agent claude-opus-5-5 */
@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** @agent claude-opus-5-5 */
@Composable
fun <T> Choices(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    hints: Map<T, String> = emptyMap(),
) {
    Column(Modifier.selectableGroup()) {
        options.forEach { (value, label) ->
            Row(
                Modifier.fillMaxWidth()
                    .selectable(selected = value == selected, onClick = { onSelect(value) }, role = Role.RadioButton)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = value == selected, onClick = null)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                    hints[value]?.let { Hint(it) }
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) {
                Text(label, maxLines = 1)
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun PasswordField(state: TextFieldState, label: String, modifier: Modifier = Modifier, problem: String? = null) {
    var isShown by remember { mutableStateOf(false) }
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        isError = problem != null,
        supportingText = problem?.let { { Text(it) } },
        textObfuscationMode = if (isShown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { isShown = !isShown }) {
                Icon(
                    if (isShown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    stringResource(if (isShown) R.string.tools_password_hide else R.string.tools_password_show),
                )
            }
        },
        modifier = modifier.fillMaxWidth(),
    )
}

/** @agent claude-opus-5-5 */
@Composable
fun PageSwitcher(page: Int, count: Int, onChange: (Int) -> Unit) {
    if (count < 2) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(page - 1) }, enabled = page > 0) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.tools_page_previous))
        }
        Text(
            stringResource(R.string.tools_page_of, page + 1, count),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
        )
        IconButton(onClick = { onChange(page + 1) }, enabled = page < count - 1) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, stringResource(R.string.tools_page_next))
        }
    }
}

/** @agent claude-opus-5-5 */
fun fileName(title: String, extension: String): String =
    title.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), "_").trim().ifEmpty { "PDF" } + "." + extension

/** @agent claude-opus-5-5 */
fun fileNames(documents: List<TitledPdf>, extension: String = "pdf"): Map<String, ByteArray> = buildMap {
    documents.forEach { document ->
        var name = fileName(document.title, extension)
        var copy = 2
        while (name in this) name = fileName("${document.title} ${copy++}", extension)
        put(name, document.pdf)
    }
}

/** @agent claude-opus-5-5 */
fun size(context: Context, bytes: Int): String = Formatter.formatShortFileSize(context, bytes.toLong())

/** @agent claude-opus-5-5 */
private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.tools_copied, Toast.LENGTH_SHORT).show()
    }
}
