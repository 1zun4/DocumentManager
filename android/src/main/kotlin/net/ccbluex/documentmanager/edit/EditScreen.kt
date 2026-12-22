package net.ccbluex.documentmanager.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import java.io.Serializable
import java.time.LocalDate
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.reminder.rememberNotificationPermission

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(library: String, id: String, back: () -> Unit) {
    val app = LocalContext.current.app
    val shelf = app.shelves.collectAsStateWithLifecycle().value.firstOrNull { it.library.id == library } ?: return
    val contents by shelf.contents.collectAsStateWithLifecycle()
    val document = remember { contents?.document(id) } ?: return
    val scope = rememberCoroutineScope()
    var form by rememberSaveable { mutableStateOf(Form.of(document)) }
    val notifications = rememberNotificationPermission()
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.edit_details)) },
                navigationIcon = {
                    IconButton(onClick = back) { Icon(Icons.Outlined.Close, stringResource(R.string.cancel)) }
                },
                actions = {
                    Button(
                        onClick = {
                            if (form.transfer?.due != null) notifications()
                            saving = true
                            scope.launch {
                                problem =
                                    try {
                                        withContext(NonCancellable) {
                                            val updated = shelf.update(document, change = form::details)
                                            if (form.project != document.project) shelf.move(updated, form.project)
                                        }
                                        ensureActive()
                                        back()
                                        null
                                    } catch (e: IOException) {
                                        describe(app, e)
                                    }
                                saving = false
                            }
                        },
                        enabled = !saving && form.transfer?.isValid != false,
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Text(stringResource(R.string.save))
                    }
                },
            )
        }
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(
                value = form.title,
                onValueChange = { form = form.copy(title = it) },
                label = { Text(stringResource(R.string.review_title_field)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            ProjectField(form.project, contents?.catalog) { form = form.copy(project = it.orEmpty()) }
            SuggestField(stringResource(R.string.review_type), form.type, contents?.catalog?.types.orEmpty()) {
                form = form.copy(type = it)
            }
            SuggestField(
                stringResource(R.string.review_correspondent),
                form.correspondent,
                contents?.catalog?.correspondents.orEmpty(),
            ) {
                form = form.copy(correspondent = it)
            }
            DateField(stringResource(R.string.review_date), form.created) { form = form.copy(created = it) }
            HorizontalDivider()
            TransferFields(form.transfer, currencies(contents)) { form = form.copy(transfer = it) }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private data class Form(
    val title: String,
    val project: List<String>,
    val type: String,
    val correspondent: String,
    val created: LocalDate?,
    val transfer: Transfer?,
) : Serializable {
    fun details(stored: Details) =
        stored.copy(
            title = title.trim(),
            type = type.trim().ifBlank { null },
            correspondent = correspondent.trim().ifBlank { null },
            created = created,
            payment = transfer?.payment(),
        )

    companion object {
        private const val serialVersionUID = 1L

        fun of(document: Document) =
            Form(
                title = document.details.title.ifBlank { document.title },
                project = document.project,
                type = document.details.type.orEmpty(),
                correspondent = document.details.correspondent.orEmpty(),
                created = document.details.created,
                transfer = document.details.payment?.let(Transfer::of),
            )
    }
}
