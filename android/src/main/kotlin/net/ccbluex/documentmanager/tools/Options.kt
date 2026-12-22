package net.ccbluex.documentmanager.tools

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import java.io.IOException
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.Cleanup
import net.ccbluex.documentmanager.pdf.Compression
import net.ccbluex.documentmanager.pdf.ImageFormat
import net.ccbluex.documentmanager.pdf.Metadata
import net.ccbluex.documentmanager.pdf.Paper
import net.ccbluex.documentmanager.pdf.Pdf
import net.ccbluex.documentmanager.pdf.Position
import net.ccbluex.documentmanager.pdf.RecognitionUnavailableException
import net.ccbluex.documentmanager.pdf.compare
import net.ccbluex.documentmanager.pdf.compress
import net.ccbluex.documentmanager.pdf.contactSheet
import net.ccbluex.documentmanager.pdf.darkCopy
import net.ccbluex.documentmanager.pdf.extractImages
import net.ccbluex.documentmanager.pdf.flatten
import net.ccbluex.documentmanager.pdf.grayscale
import net.ccbluex.documentmanager.pdf.metadata
import net.ccbluex.documentmanager.pdf.numberPages
import net.ccbluex.documentmanager.pdf.protect
import net.ccbluex.documentmanager.pdf.removeAnnotations
import net.ccbluex.documentmanager.pdf.repair
import net.ccbluex.documentmanager.pdf.resize
import net.ccbluex.documentmanager.pdf.sanitize
import net.ccbluex.documentmanager.pdf.searchable
import net.ccbluex.documentmanager.pdf.setMetadata
import net.ccbluex.documentmanager.pdf.text
import net.ccbluex.documentmanager.pdf.toImages
import net.ccbluex.documentmanager.pdf.watermark
import net.ccbluex.documentmanager.pdf.zip

/** @agent claude-opus-5-5 */
@Composable
fun OptionsTool(model: ToolsModel, tool: Tool, frame: Frame) {
    when (tool) {
        Tool.RESIZE -> ResizeTool(model, frame)
        Tool.NUMBERS -> NumbersTool(model, frame)
        Tool.WATERMARK -> WatermarkTool(model, frame)
        Tool.COMPRESS -> CompressTool(model, frame)
        Tool.PROTECT -> ProtectTool(model, frame)
        Tool.SANITIZE -> SanitizeTool(model, frame)
        Tool.METADATA -> MetadataTool(model, frame)
        Tool.TO_IMAGES -> ImagesTool(model, frame)
        Tool.OVERVIEW -> OverviewTool(model, frame)
        Tool.ZIP -> ZipTool(model, frame)
        else -> PlainTool(model, tool, frame)
    }
}

/** @agent claude-opus-5-5 */
private class Plain(val label: String, val note: String? = null, val run: suspend Pdf.((Float) -> Unit) -> Outcome)

/** @agent claude-opus-5-5 */
@Composable
private fun PlainTool(model: ToolsModel, tool: Tool, frame: Frame) {
    val document = model.document
    val title = model.title
    val darkTitle = stringResource(R.string.tools_title_dark, title)
    val plain =
        when (tool) {
            Tool.GRAYSCALE ->
                Plain(stringResource(R.string.tools_grayscale_action)) { Outcome.Document(grayscale(document)) }
            Tool.DARK ->
                Plain(stringResource(R.string.tools_dark_action)) {
                    Outcome.Document(darkCopy(document, it), newTitle = darkTitle)
                }
            Tool.SEARCHABLE ->
                Plain(stringResource(R.string.tools_searchable_action)) { progress ->
                    searchable(document, progress)?.let { Outcome.Document(it) }
                        ?: Outcome.Note(R.string.tools_searchable_done)
                }
            Tool.FLATTEN ->
                Plain(stringResource(R.string.tools_flatten_action), stringResource(R.string.tools_flatten_hint)) {
                    Outcome.Document(flatten(document))
                }
            Tool.REMOVE_COMMENTS ->
                Plain(
                    stringResource(R.string.tools_remove_comments),
                    stringResource(R.string.tools_remove_comments_hint),
                ) {
                    Outcome.Document(removeAnnotations(document))
                }
            Tool.REPAIR -> Plain(stringResource(R.string.tools_repair_action)) { Outcome.Document(repair(document)) }
            Tool.UNLOCK -> Plain(stringResource(R.string.tools_unlock)) { Outcome.Document(document) }
            Tool.EXTRACT_IMAGES -> Plain(stringResource(R.string.tools_extract_action)) { pictures(document, title) }
            else -> Plain(stringResource(R.string.tools_text_action)) { progress -> words(document, progress) }
        }
    ToolPage(model, frame, Action(plain.label) { model.run(relock = tool != Tool.UNLOCK, block = plain.run) }) {
        Form {
            Hint(stringResource(tool.summary))
            plain.note?.let { Hint(it) }
        }
    }
}

/** @agent claude-opus-5-5 */
private suspend fun Pdf.pictures(document: ByteArray, title: String): Outcome {
    val images = extractImages(document)
    if (images.isEmpty()) return Outcome.Note(R.string.tools_extract_none)
    return Outcome.Files(
        images.entries.associate { (name, bytes) ->
            fileName("$title ${name.substringBefore('.')}", name.substringAfter('.')) to bytes
        }
    )
}

/** @agent claude-opus-5-5 */
private suspend fun Pdf.words(document: ByteArray, onProgress: (Float) -> Unit): Outcome {
    var isPartial = false
    val pages =
        try {
            text(document, recognize = true, onProgress = onProgress)
        } catch (e: RecognitionUnavailableException) {
            isPartial = true
            text(document).takeIf { pages -> pages.any { it.isNotBlank() } } ?: throw e
        }
    val text = pages.joinToString("\n\n") { it.trim() }.trim()
    return if (text.isEmpty()) Outcome.Note(R.string.tools_text_none) else Outcome.Text(text, isPartial)
}

/** @agent claude-opus-5-5 */
private suspend fun Pdf.changes(before: ByteArray, after: ByteArray, onProgress: (Float) -> Unit): Outcome =
    try {
        Outcome.Changes(compare(before, after, onProgress = onProgress))
    } catch (_: RecognitionUnavailableException) {
        Outcome.Changes(compare(before, after, recognize = false), isPartial = true)
    }

/** @agent claude-opus-5-5 */
@Composable
private fun ResizeTool(model: ToolsModel, frame: Frame) {
    var paper by rememberSaveable { mutableStateOf(Paper.A4) }
    val document = model.document
    ToolPage(
        model,
        frame,
        Action(stringResource(R.string.tools_apply)) { model.run { Outcome.Document(resize(document, paper)) } },
    ) {
        Form { Choices(papers(), paper, { paper = it }) }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun papers(): List<Pair<Paper, String>> =
    listOf(
        Paper.A4 to stringResource(R.string.tools_paper_a4),
        Paper.A5 to stringResource(R.string.tools_paper_a5),
        Paper.LETTER to stringResource(R.string.tools_paper_letter),
        Paper.LEGAL to stringResource(R.string.tools_paper_legal),
    )

/** @agent claude-opus-5-5 */
@Composable
private fun NumbersTool(model: ToolsModel, frame: Frame) {
    var isTop by rememberSaveable { mutableStateOf(false) }
    var across by rememberSaveable { mutableFloatStateOf(0.5f) }
    var style by rememberSaveable { mutableIntStateOf(1) }
    val formats =
        listOf(R.string.tools_numbers_plain, R.string.tools_numbers_total, R.string.tools_numbers_words).map {
            stringResource(it)
        }
    val document = model.document
    val action =
        Action(stringResource(R.string.tools_numbers_action)) {
            val position = Position.entries.first { it.isTop == isTop && it.across == across }
            val format = formats[style]
            model.run {
                Outcome.Document(numberPages(document, position) { number, total -> format.format(number, total) })
            }
        }
    ToolPage(model, frame, action) {
        Form {
            Segments(
                listOf(
                    false to stringResource(R.string.tools_numbers_bottom),
                    true to stringResource(R.string.tools_numbers_top),
                ),
                isTop,
            ) {
                isTop = it
            }
            Segments(
                listOf(
                    0f to stringResource(R.string.tools_numbers_left),
                    0.5f to stringResource(R.string.tools_numbers_center),
                    1f to stringResource(R.string.tools_numbers_right),
                ),
                across,
            ) {
                across = it
            }
            Choices(formats.mapIndexed { index, format -> index to format.format(1, 5) }, style, { style = it })
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun WatermarkTool(model: ToolsModel, frame: Frame) {
    val initial = stringResource(R.string.tools_watermark_default)
    var text by rememberSaveable { mutableStateOf(initial) }
    val strength = rememberSliderState(value = 0.25f, trackRange = 0.1f..0.6f)
    val document = model.document
    val action =
        Action(stringResource(R.string.tools_watermark_action), text.isNotBlank()) {
            val words = text
            val opacity = strength.value
            model.run { Outcome.Document(watermark(document, words, opacity)) }
        }
    ToolPage(model, frame, action) {
        Form {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.tools_watermark_text)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.tools_watermark_strength), style = MaterialTheme.typography.labelLarge)
            Slider(state = strength, onValueChange = { strength.value = it })
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun CompressTool(model: ToolsModel, frame: Frame) {
    val context = LocalContext.current
    var level by rememberSaveable { mutableStateOf(Compression.SMALLER) }
    val document = model.document
    val change = stringResource(R.string.tools_size_change)
    val action =
        Action(stringResource(R.string.tools_compress)) {
            val chosen = level
            model.run {
                val smaller = compress(document, chosen)
                Outcome.Document(
                    smaller,
                    summary = change.format(size(context, document.size), size(context, smaller.size)),
                )
            }
        }
    ToolPage(model, frame, action) {
        Form {
            if (model.work !is Work.Done) {
                Hint(stringResource(R.string.tools_compress_now, size(context, document.size)))
            }
            Choices(
                options =
                    listOf(
                        Compression.SMALLER to stringResource(R.string.tools_compress_smaller),
                        Compression.SMALLEST to stringResource(R.string.tools_compress_smallest),
                    ),
                selected = level,
                onSelect = { level = it },
                hints =
                    mapOf(
                        Compression.SMALLER to stringResource(R.string.tools_compress_smaller_hint),
                        Compression.SMALLEST to stringResource(R.string.tools_compress_smallest_hint),
                    ),
            )
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun ProtectTool(model: ToolsModel, frame: Frame) {
    val document = model.document
    val first = remember(document) { TextFieldState() }
    val second = remember(document) { TextFieldState() }
    val isSame = first.text.toString() == second.text.toString()
    val action =
        Action(frame.title, first.text.isNotEmpty() && isSame) {
            val password = first.text.toString()
            model.run(relock = false) {
                Outcome.Document(protect(document, password)).also {
                    it.open = document
                    it.password = password
                }
            }
        }
    ToolPage(model, frame, action) {
        Form {
            Hint(stringResource(R.string.tools_password_hint))
            PasswordField(first, stringResource(R.string.tools_password))
            PasswordField(
                state = second,
                label = stringResource(R.string.tools_password_again),
                problem =
                    stringResource(R.string.tools_password_different).takeIf { second.text.isNotEmpty() && !isSame },
            )
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun SanitizeTool(model: ToolsModel, frame: Frame) {
    var cleanups by rememberSaveable { mutableStateOf(setOf(Cleanup.DETAILS, Cleanup.SCRIPTS)) }
    val labels =
        mapOf(
            Cleanup.DETAILS to stringResource(R.string.tools_sanitize_details),
            Cleanup.ATTACHMENTS to stringResource(R.string.tools_sanitize_attachments),
            Cleanup.COMMENTS to stringResource(R.string.tools_sanitize_comments),
            Cleanup.SCRIPTS to stringResource(R.string.tools_sanitize_scripts),
        )
    val document = model.document
    val action =
        Action(stringResource(R.string.tools_sanitize_action), cleanups.isNotEmpty()) {
            val chosen = cleanups
            model.run { Outcome.Document(sanitize(document, chosen)) }
        }
    ToolPage(model, frame, action) {
        Form {
            Hint(stringResource(R.string.tools_sanitize_summary))
            Column {
                labels.forEach { (cleanup, label) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(
                                value = cleanup in cleanups,
                                onValueChange = { cleanups = if (it) cleanups + cleanup else cleanups - cleanup },
                                role = Role.Checkbox,
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = cleanup in cleanups, onCheckedChange = null)
                        Text(label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun MetadataTool(model: ToolsModel, frame: Frame) {
    val document = model.document
    val loaded by
        produceState<Metadata?>(null, document) {
            value =
                try {
                    model.pdf.metadata(document)
                } catch (_: IOException) {
                    Metadata()
                }
        }
    var edited by remember(loaded) { mutableStateOf(loaded) }
    val current = edited
    val action =
        Action(stringResource(R.string.tools_apply), current != null && current != loaded) {
            current?.let { metadata -> model.run { Outcome.Document(setMetadata(document, metadata)) } }
        }
    ToolPage(model, frame, action) {
        Form {
            if (current == null) {
                CircularProgressIndicator()
                return@Form
            }
            MetadataField(current.title, R.string.tools_metadata_title) { edited = current.copy(title = it) }
            MetadataField(current.author, R.string.tools_metadata_author) { edited = current.copy(author = it) }
            MetadataField(current.subject, R.string.tools_metadata_subject) { edited = current.copy(subject = it) }
            MetadataField(current.keywords, R.string.tools_metadata_keywords) { edited = current.copy(keywords = it) }
            current.creator
                .ifBlank { current.producer }
                .takeIf { it.isNotBlank() }
                ?.let {
                    Hint(stringResource(R.string.tools_metadata_made, it))
                }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun MetadataField(value: String, label: Int, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** @agent claude-opus-5-5 */
@Composable
private fun ImagesTool(model: ToolsModel, frame: Frame) {
    var format by rememberSaveable { mutableStateOf(ImageFormat.JPEG) }
    var dpi by rememberSaveable { mutableIntStateOf(150) }
    val document = model.document
    val title = model.title
    val action =
        Action(stringResource(R.string.tools_images_action)) {
            val chosen = format
            val resolution = dpi
            model.run { progress ->
                val images = toImages(document, resolution, chosen, progress)
                Outcome.Files(
                    images.mapIndexed { at, bytes -> fileName("$title ${at + 1}", chosen.extension) to bytes }.toMap()
                )
            }
        }
    ToolPage(model, frame, action) {
        Form {
            Text(stringResource(R.string.tools_images_format), style = MaterialTheme.typography.labelLarge)
            Segments(
                listOf(
                    ImageFormat.JPEG to stringResource(R.string.tools_images_jpeg),
                    ImageFormat.PNG to stringResource(R.string.tools_images_png),
                ),
                format,
            ) {
                format = it
            }
            Choices(
                listOf(
                    96 to stringResource(R.string.tools_images_screen),
                    150 to stringResource(R.string.tools_images_print),
                    300 to stringResource(R.string.tools_images_best),
                ),
                dpi,
                { dpi = it },
            )
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun OverviewTool(model: ToolsModel, frame: Frame) {
    var columns by rememberSaveable { mutableIntStateOf(3) }
    val one = stringResource(R.string.tools_page)
    val several = stringResource(R.string.tools_title_page)
    val newTitle = stringResource(R.string.tools_title_overview, model.title)
    val documents = model.documents
    val action =
        Action(stringResource(R.string.tools_overview_action)) {
            val perRow = columns
            model.run {
                val sheet =
                    contactSheet(documents.map { it.pdf }, perRow) { document, page ->
                        when (documents.size) {
                            1 -> one.format(page + 1)
                            else -> several.format(documents[document].title, page + 1)
                        }
                    }
                Outcome.Document(sheet, newTitle = newTitle)
            }
        }
    ToolPage(model, frame, action) {
        Form {
            Text(stringResource(R.string.tools_overview_columns), style = MaterialTheme.typography.labelLarge)
            Segments(listOf(2 to "2", 3 to "3", 4 to "4"), columns) { columns = it }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun ZipTool(model: ToolsModel, frame: Frame) {
    val name = stringResource(R.string.tools_zip_name)
    val documents = model.documents
    val files = fileNames(documents)
    val action =
        Action(stringResource(R.string.tools_zip_action)) {
            model.run { Outcome.Files(mapOf(fileName(name, "zip") to zip(files))) }
        }
    ToolPage(model, frame, action) {
        Form { files.keys.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) } }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun CompareTool(model: ToolsModel, frame: Frame) {
    var isSwapped by rememberSaveable { mutableStateOf(false) }
    val documents = model.documents
    val older = documents[if (isSwapped) 1 else 0]
    val newer = documents[if (isSwapped) 0 else 1]
    val action =
        Action(stringResource(R.string.tools_compare_action)) {
            model.run { progress -> changes(older.pdf, newer.pdf, progress) }
        }
    ToolPage(model, frame, action) {
        Form {
            Version(stringResource(R.string.tools_compare_older), older.title)
            Version(stringResource(R.string.tools_compare_newer), newer.title)
            TextButton(onClick = { isSwapped = !isSwapped }) {
                Icon(Icons.Outlined.SwapVert, null, Modifier.padding(end = 8.dp))
                Text(stringResource(R.string.tools_compare_swap))
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Version(label: String, title: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.bodyLarge)
    }
}
