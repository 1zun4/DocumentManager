package net.ccbluex.documentmanager.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.library.Messages
import net.ccbluex.documentmanager.reader.Problem
import net.ccbluex.documentmanager.reminder.rememberNotificationPermission

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(library: String, id: String, back: () -> Unit) {
    val app = LocalContext.current.app
    val model = viewModel { EditModel(app, library, id) }
    val shelf by model.shelf.collectAsStateWithLifecycle()
    val contents = shelf?.contents?.collectAsStateWithLifecycle()?.value
    val document = model.document
    if (document == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            model.problem?.let { Problem(it, model::load) } ?: CircularProgressIndicator()
        }
        return
    }
    var form by rememberSaveable { mutableStateOf(Form.of(document)) }
    val notifications = rememberNotificationPermission()
    val snackbar = remember { SnackbarHostState() }
    Messages(model, snackbar)
    LaunchedEffect(model.isSaved) { if (model.isSaved) back() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar, Modifier.imePadding()) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.edit_details)) },
                navigationIcon = {
                    IconButton(onClick = back) { Icon(Icons.Outlined.Close, stringResource(R.string.cancel)) }
                },
                actions = {
                    Button(
                        onClick = {
                            val isOpen = form.transfer?.due?.let { it >= LocalDate.now() } == true
                            if (isOpen && !document.details.isPaid) notifications()
                            model.save(form)
                        },
                        enabled = !model.isSaving && form.transfer?.isValid != false,
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Text(stringResource(R.string.save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
