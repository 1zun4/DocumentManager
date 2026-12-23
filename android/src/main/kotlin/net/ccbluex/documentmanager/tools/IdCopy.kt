package net.ccbluex.documentmanager.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.delay
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.pdf.IdSize
import net.ccbluex.documentmanager.pdf.idCopy
import net.ccbluex.documentmanager.pdf.idSheet
import net.ccbluex.documentmanager.pdf.render

/** @agent claude-opus-5-6 */
@Composable
fun IdCopyTool(model: ToolsModel, frame: Frame) {
    var purpose by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf(IdSize.CARD) }
    val copy = ((model.work as? Work.Done)?.outcome as? Outcome.Document)?.pdf
    val pdfs = model.documents.map { it.pdf }
    val mark = stringResource(R.string.tools_id_copy_mark)
    val note = listOf(purpose.trim(), LocalDate.now().formatted()).filter { it.isNotEmpty() }.joinToString("\n")
    val newTitle = stringResource(R.string.tools_title_id_copy, model.title)
    val open = stringResource(R.string.tools_copy_open)
    val back = { if (model.work == Work.Idle) frame.onBack() else model.stop() }
    BackHandler(enabled = model.work != Work.Idle, onBack = back)
    val action =
        Action(stringResource(R.string.tools_id_copy_action)) {
            model.run(relock = false) {
                Outcome.Document(
                    idCopy(pdfs, size, mark, note),
                    newTitle = newTitle,
                    summary = open.takeIf { model.password != null },
                    next = Tool.BLACK_OUT,
                )
            }
        }
    val sheet by
        produceState<ImageBitmap?>(null, model.documents, size, note, copy) {
            delay(200)
            value =
                try {
                    val picture = copy?.let { model.pdf.render(it, 0, 1240) }
                    (picture ?: model.pdf.idSheet(pdfs, size, mark, note, dpi = 150)).asImageBitmap()
                } catch (_: IOException) {
                    null
                }
        }
    ToolPage(model, Frame(frame.title, back, frame.onResult), action) {
        Form {
            if (copy == null) {
                OutlinedTextField(
                    value = purpose,
                    onValueChange = { purpose = it },
                    label = { Text(stringResource(R.string.tools_id_copy_purpose)) },
                    supportingText = { Text(stringResource(R.string.tools_id_copy_purpose_hint)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Choices(
                    options =
                        listOf(
                            IdSize.CARD to stringResource(R.string.tools_id_copy_card),
                            IdSize.PASSPORT to stringResource(R.string.tools_id_copy_passport),
                            IdSize.PAGE to stringResource(R.string.tools_id_copy_page),
                        ),
                    selected = size,
                    onSelect = { size = it },
                    hints =
                        mapOf(
                            IdSize.CARD to stringResource(R.string.tools_id_copy_card_hint),
                            IdSize.PASSPORT to stringResource(R.string.tools_id_copy_passport_hint),
                            IdSize.PAGE to stringResource(R.string.tools_id_copy_page_hint),
                        ),
                )
            }
            sheet?.let { Image(it, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
        }
    }
}
