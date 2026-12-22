package net.ccbluex.documentmanager.home

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.pdf.pages

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(library: String, open: (Screen) -> Unit, back: () -> Unit) {
    val app = LocalContext.current.app
    val model = viewModel(key = "trash-$library") { TrashModel(app, library) }
    var shown by remember { mutableStateOf<Document?>(null) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) { model.load() }
    model.restored?.let { document ->
        val text = stringResource(R.string.trash_restored, document.title)
        val action = stringResource(R.string.trash_open)
        LaunchedEffect(document) {
            val result = snackbar.showSnackbar(text, action, duration = SnackbarDuration.Long)
            model.forget()
            if (result == SnackbarResult.ActionPerformed) open(Screen.Document(library, document.id))
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.trash)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            val documents = model.documents
            model.problem?.let { item { Notice(it) } }
            when {
                documents == null ->
                    if (model.problem == null) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
                documents.isEmpty() -> item { Notice(stringResource(R.string.trash_empty)) }
                else -> item { Notice(stringResource(R.string.trash_text)) }
            }
            items(documents.orEmpty(), key = { it.id }) { document -> TrashItem(document) { shown = document } }
        }
    }
    shown?.let { document ->
        Preview(model, document, onDismiss = { shown = null }) {
            shown = null
            model.restore(document)
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun TrashItem(document: Document, onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        leadingContent = { Tile(if (document.isPdf) Icons.Outlined.Description else Icons.Outlined.Image) },
        supportingContent = { Text(document.fate()) },
    ) {
        Text(document.title)
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Document.fate(): String {
    val day = Instant.ofEpochMilli(deleted ?: 0).atZone(ZoneId.systemDefault()).toLocalDate()
    val what = stringResource(if (isEarlierVersion) R.string.trash_earlier else R.string.trash_deleted, relative(day))
    return listOfNotNull(project.joinToString(" / ").ifEmpty { null }, details.correspondent, what).joinToString(" · ")
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Preview(model: TrashModel, document: Document, onDismiss: () -> Unit, onRestore: () -> Unit) {
    val pages = remember(document) { mutableStateListOf<Bitmap>() }
    var isUnreadable by remember(document) { mutableStateOf(false) }
    LaunchedEffect(document) {
        try {
            model.pages(document).collect(pages::add)
        } catch (_: IOException) {
            isUnreadable = true
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text(document.title, style = MaterialTheme.typography.titleLarge)
            Text(
                document.fate(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyColumn(
                Modifier.weight(1f, fill = false).fillMaxWidth().padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(pages) { page ->
                    Image(page.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                }
                if (isUnreadable) item { Text(stringResource(R.string.document_failed)) }
            }
            Button(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(
                        if (document.isEarlierVersion) R.string.trash_restore_earlier else R.string.trash_restore
                    )
                )
            }
        }
    }
}
