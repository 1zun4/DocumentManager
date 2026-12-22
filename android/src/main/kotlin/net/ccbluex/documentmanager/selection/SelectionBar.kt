package net.ccbluex.documentmanager.selection

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import java.io.File
import kotlinx.coroutines.delay
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.document.share
import net.ccbluex.documentmanager.project.MoveDialog
import net.ccbluex.documentmanager.theme.figures

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionBar(model: SelectionModel, library: String, project: List<String>?, open: (Screen) -> Unit) {
    val contents by model.contents.collectAsStateWithLifecycle()
    var isMoving by rememberSaveable { mutableStateOf(false) }
    val count = model.selected.size
    BackHandler { model.clear() }
    TopAppBar(
        title = { Text(pluralStringResource(R.plurals.selected, count, count)) },
        navigationIcon = {
            IconButton(onClick = model::clear) { Icon(Icons.Outlined.Close, stringResource(R.string.cancel)) }
        },
        actions = {
            Share(model)
            IconButton(onClick = { isMoving = true }) {
                Icon(Icons.AutoMirrored.Outlined.DriveFileMove, stringResource(R.string.move_title))
            }
            IconButton(onClick = model::delete) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
            More(model) { open(Screen.Tools(library, model.selected.toList())) }
        },
    )
    if (isMoving) {
        MoveDialog(
            projects = contents?.projects.orEmpty(),
            current = project,
            onMove = { target ->
                isMoving = false
                model.move(target)
            },
            onDismiss = { isMoving = false },
        )
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Share(model: SelectionModel) {
    var isOpen by remember { mutableStateOf(false) }
    val count = model.selected.size
    Box {
        IconButton(onClick = { if (count == 1) model.share() else isOpen = true }) {
            Icon(Icons.Outlined.Share, stringResource(R.string.share))
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.share_zip)) },
                leadingIcon = { Icon(Icons.Outlined.FolderZip, null) },
                onClick = {
                    isOpen = false
                    model.zip()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.share_save)) },
                leadingIcon = { Icon(Icons.Outlined.SaveAlt, null) },
                onClick = {
                    isOpen = false
                    model.save()
                },
            )
            if (count <= 100) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.share_files)) },
                    leadingIcon = { Icon(Icons.Outlined.Description, null) },
                    onClick = {
                        isOpen = false
                        model.share()
                    },
                )
            }
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun More(model: SelectionModel, onTools: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isOpen = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.select_all)) },
                leadingIcon = { Icon(Icons.Outlined.SelectAll, null) },
                onClick = {
                    isOpen = false
                    model.selectAll()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tools)) },
                leadingIcon = { Icon(Icons.Outlined.Build, null) },
                onClick = {
                    isOpen = false
                    onTools()
                },
            )
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
fun SelectionWork(model: SelectionModel) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val ready = model.ready
    LaunchedEffect(ready) {
        if (ready.isEmpty()) return@LaunchedEffect
        lifecycle.withResumed { share(context, ready) }
        model.handedOut()
    }
    Saving(model)
    val batch = model.batch ?: return
    var isSlow by remember(batch) { mutableStateOf(false) }
    LaunchedEffect(batch) {
        delay(400)
        isSlow = true
    }
    if (batch.missing.isNotEmpty()) Missing(batch, model::stop) else if (isSlow) Working(batch, model::stop)
}

/** @agent claude-opus-5-6 */
@Composable
private fun Saving(model: SelectionModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var zip by rememberSaveable { mutableStateOf<File?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { place ->
            zip?.let { model.save(it, place) }
            zip = null
        }
    val unsaved = model.unsaved ?: return
    LaunchedEffect(unsaved) {
        lifecycle.withResumed {
            zip = unsaved
            picker.launch(unsaved.name)
            model.handedOut()
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Working(batch: Batch, onStop: () -> Unit) {
    val count = batch.documents.size
    AlertDialog(
        onDismissRequest = onStop,
        title = { Text(stringResource(batch.title)) },
        text = {
            Column(Modifier.keepScreenOn(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (count == 0) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator({ batch.done.toFloat() / count }, Modifier.fillMaxWidth())
                    Text(
                        stringResource(R.string.selection_progress, batch.done, count),
                        style = MaterialTheme.typography.bodyMedium.figures,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onStop) { Text(stringResource(R.string.tools_stop)) } },
        properties = DialogProperties(dismissOnClickOutside = false),
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun Missing(batch: Batch, onStop: () -> Unit) {
    val missing = batch.missing
    AlertDialog(
        onDismissRequest = onStop,
        title = { Text(pluralStringResource(R.plurals.selection_missing, missing.size, missing.size)) },
        text = { LazyColumn(Modifier.heightIn(max = 240.dp)) { items(missing) { Text(it.title) } } },
        confirmButton = {
            TextButton(onClick = { batch.answer(isRetried = true) }) { Text(stringResource(R.string.retry)) }
        },
        dismissButton = {
            TextButton(onClick = onStop) { Text(stringResource(R.string.cancel)) }
            if (batch.done > 0) {
                TextButton(onClick = { batch.answer(isRetried = false) }) {
                    Text(pluralStringResource(R.plurals.selection_leave_out, missing.size))
                }
            }
        },
        properties = DialogProperties(dismissOnClickOutside = false),
    )
}
