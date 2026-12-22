package net.ccbluex.documentmanager.project

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.home.DocumentItem
import net.ccbluex.documentmanager.home.Notice
import net.ccbluex.documentmanager.home.ProjectItem
import net.ccbluex.documentmanager.home.UndoDelete
import net.ccbluex.documentmanager.library.Messages

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectScreen(library: String, path: List<String>, open: (Screen) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val model = viewModel(key = "project-$library-${path.joinToString("/")}") { ProjectModel(app, library, path) }
    val contents by model.contents.collectAsStateWithLifecycle()
    val shelf by model.shelf.collectAsStateWithLifecycle()
    val project = contents?.project(path)
    val selecting = model.selected.isNotEmpty()
    var grouping by rememberSaveable { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    BackHandler(selecting) { model.clear() }
    shelf?.let { UndoDelete(it, snackbar) }
    Messages(model, snackbar)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            ProjectBar(
                model = model,
                onGroup = { grouping = true },
                onMove = { moving = true },
                onShare = { model.share(context) },
                onTools = { open(Screen.Tools(library, model.selected.toList())) },
                back = back,
            )
        },
    ) { padding ->
        ProjectList(model, library, path, open, Modifier.padding(padding))
    }

    if (grouping) {
        HeadingDialog(
            current = project?.heading,
            headings = contents?.projects?.mapNotNull { it.heading }?.distinct()?.sorted().orEmpty(),
            onDismiss = { grouping = false },
        ) { heading ->
            grouping = false
            model.group(heading)
        }
    }
    if (moving) {
        MoveDialog(
            projects = contents?.projects.orEmpty(),
            current = path,
            onMove = { target ->
                moving = false
                model.move(target)
            },
            onDismiss = { moving = false },
        )
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun HeadingDialog(current: String?, headings: List<String>, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var heading by rememberSaveable { mutableStateOf(current.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.project_heading_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = heading,
                    onValueChange = { heading = it },
                    label = { Text(stringResource(R.string.project_heading)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    headings.forEach { SuggestionChip(onClick = { heading = it }, label = { Text(it) }) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(heading.trim().ifBlank { null }) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            if (current != null) {
                TextButton(onClick = { onSave(null) }) { Text(stringResource(R.string.project_heading_remove)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectBar(
    model: ProjectModel,
    onGroup: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onTools: () -> Unit,
    back: () -> Unit,
) {
    val shelf by model.shelf.collectAsStateWithLifecycle()
    val selecting = model.selected.isNotEmpty()
    TopAppBar(
        title = {
            Text(
                if (selecting) {
                    pluralStringResource(R.plurals.selected, model.selected.size, model.selected.size)
                } else {
                    model.path.last()
                }
            )
        },
        navigationIcon = {
            if (selecting) {
                IconButton(onClick = model::clear) { Icon(Icons.Outlined.Close, stringResource(R.string.cancel)) }
            } else {
                IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            }
        },
        actions = {
            if (selecting) {
                IconButton(onClick = onShare) { Icon(Icons.Outlined.Share, stringResource(R.string.share)) }
                IconButton(onClick = onMove) {
                    Icon(Icons.AutoMirrored.Outlined.DriveFileMove, stringResource(R.string.move_title))
                }
                IconButton(onClick = onTools) { Icon(Icons.Outlined.Build, stringResource(R.string.tools)) }
                IconButton(onClick = model::delete) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
            } else if (model.path.size == 1 && shelf?.archive?.canGroup == true) {
                IconButton(onClick = onGroup) {
                    Icon(Icons.AutoMirrored.Outlined.Label, stringResource(R.string.project_heading))
                }
            }
        },
    )
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectList(
    model: ProjectModel,
    library: String,
    path: List<String>,
    open: (Screen) -> Unit,
    modifier: Modifier,
) {
    val contents by model.contents.collectAsStateWithLifecycle()
    val refreshing by model.isRefreshing.collectAsStateWithLifecycle()
    val selecting = model.selected.isNotEmpty()
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = model::refresh, modifier = modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (!selecting) {
                items(contents?.children(path).orEmpty(), key = { "project-${it.label}" }) { child ->
                    ProjectItem(child, Icons.Outlined.FolderOpen) { open(Screen.Project(library, child.path)) }
                }
            }
            items(contents?.documents(path).orEmpty(), key = { it.id }) { document ->
                DocumentItem(
                    document,
                    project = path.last(),
                    selected = document.id in model.selected,
                    onLongClick = { model.toggle(document) },
                ) {
                    if (selecting) model.toggle(document) else open(Screen.Document(library, document.id))
                }
            }
            if (contents != null && contents?.project(path) == null) {
                item { Notice(stringResource(R.string.project_empty)) }
            }
        }
    }
}
