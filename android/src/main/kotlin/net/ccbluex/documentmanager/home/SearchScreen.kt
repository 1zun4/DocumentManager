package net.ccbluex.documentmanager.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.library.describe

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun SearchScreen(library: String, open: (Screen) -> Unit, back: () -> Unit) {
    val app = LocalContext.current.app
    val shelf = app.shelves.collectAsStateWithLifecycle().value.firstOrNull { it.library.id == library } ?: return
    val query = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    var results by remember { mutableStateOf<List<Document>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val contents by shelf.contents.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    UndoDelete(shelf, snackbar)
    LaunchedEffect(Unit) { if (query.text.isEmpty()) focus.requestFocus() }
    LaunchedEffect(query, contents) {
        snapshotFlow { query.text.toString().trim() }
            .debounce(250)
            .collect { text ->
                if (text.isEmpty()) {
                    results = null
                    return@collect
                }
                busy = true
                problem =
                    try {
                        results = shelf.search(text)
                        null
                    } catch (e: IOException) {
                        describe(app, e)
                    }
                busy = false
            }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar, Modifier.imePadding()) },
        topBar = {
            TopAppBar(
                title = {
                    TextField(
                        state = query,
                        placeholder = { Text(stringResource(R.string.search_hint)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        colors =
                            TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().imePadding()) {
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
            problem?.let { item { Notice(it) } }
            val found = results?.mapNotNull { contents?.document(it.id) }
            when {
                found == null -> item { Notice(stringResource(R.string.search_empty)) }
                found.isEmpty() -> item { Notice(stringResource(R.string.search_none)) }
                else ->
                    items(found, key = { it.id }) { document ->
                        DocumentItem(document, showPlace = true) { open(Screen.Document(library, document.id)) }
                    }
            }
        }
    }
}
