package net.ccbluex.documentmanager.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.format.TextStyle
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Filter
import net.ccbluex.documentmanager.archive.Results
import net.ccbluex.documentmanager.theme.figures
import net.ccbluex.documentmanager.total

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun SearchScreen(library: String, sender: String?, open: (Screen) -> Unit, back: () -> Unit) {
    val app = LocalContext.current.app
    val model = viewModel { SearchModel(app, library) }
    val shelf by model.shelf.collectAsStateWithLifecycle()
    val results by model.results.collectAsStateWithLifecycle()
    val query = rememberTextFieldState()
    var filter by
        rememberSerializable(stateSerializer = Filter.serializer()) { mutableStateOf(Filter(sender = sender)) }
    val list = rememberSaveable(query.text.toString(), filter, saver = LazyListState.Saver) { LazyListState() }
    val focus = remember { FocusRequester() }
    val snackbar = remember { SnackbarHostState() }
    shelf?.let { UndoDelete(it, snackbar) }
    LaunchedEffect(Unit) { if (query.text.isEmpty() && filter == Filter()) focus.requestFocus() }
    LaunchedEffect(model) {
        snapshotFlow { query.text.toString() to filter }.collect { (words, filter) -> model.search(words, filter) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar, Modifier.imePadding()) },
        topBar = { SearchBar(query, focus, back) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            Filters(filter, results) { filter = it }
            Box(Modifier.height(4.dp)) { if (model.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth()) }
            model.problem?.let { Notice(it) }
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                results?.let { found(it) { document -> open(Screen.Document(library, document.id)) } }
            }
        }
    }
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(query: TextFieldState, focus: FocusRequester, back: () -> Unit) {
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
}

/** @agent claude-opus-5-6 */
private fun LazyListScope.found(results: Results, onOpen: (Document) -> Unit) {
    if (!results.isNarrowed) return item { Notice(stringResource(R.string.search_empty)) }
    if (results.documents.isEmpty()) return item { Notice(stringResource(R.string.search_none)) }
    item(key = "total") {
        Text(
            total(results),
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            style = MaterialTheme.typography.labelLarge.figures,
        )
    }
    val months = results.months ?: mapOf(null to results.documents)
    months.forEach { (month, documents) ->
        if (month != null) {
            item(key = "$month") {
                Header(month.getDisplayName(TextStyle.FULL_STANDALONE, LocalLocale.current.platformLocale))
            }
        }
        items(documents, key = { it.id }) { document ->
            DocumentItem(document, showPlace = true) { onOpen(document) }
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun total(results: Results): String {
    val count = results.documents.size
    val documents = pluralStringResource(R.plurals.documents, count, count)
    val sum = results.sums.total()
    return when (results.priced) {
        0 -> documents
        count -> "$documents · $sum"
        else -> "$documents · ${stringResource(R.string.search_total, sum, results.priced)}"
    }
}
