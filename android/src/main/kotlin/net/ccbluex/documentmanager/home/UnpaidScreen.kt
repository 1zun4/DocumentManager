package net.ccbluex.documentmanager.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.await
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.LocalToday
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.library.Marked
import net.ccbluex.documentmanager.payment.Settlement
import net.ccbluex.documentmanager.payment.contents
import net.ccbluex.documentmanager.theme.figures

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnpaidScreen(library: String, open: (Screen) -> Unit, back: () -> Unit) {
    val app = LocalContext.current.app
    val shelf = app.shelves.collectAsStateWithLifecycle().value.firstOrNull { it.library.id == library } ?: return
    val contents by remember(shelf) { app.contents(shelf) }.collectAsStateWithLifecycle(null)
    val due = contents?.due(LocalToday.current).orEmpty()
    val older = (contents?.unpaid.orEmpty() - due.toSet()).sortedByDescending { it.date }
    val doubtful = contents?.doubtful.orEmpty()
    if (doubtful.isNotEmpty()) {
        PaidQuestion(doubtful, onOpen = { open(Screen.Document(library, it.id)) }, back) { paid ->
            app.scope.launch { answer(app, shelf, doubtful, paid) }
            back()
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.home_unpaid_title)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        }
    ) { padding ->
        Marked(shelf) {
            LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                if (contents?.unpaid?.isEmpty() == true) item { Notice(stringResource(R.string.home_unpaid_none)) }
                if (due.isNotEmpty()) item { ToPay(due) }
                items(due, key = { it.id }) { document ->
                    DocumentItem(document, showPlace = true) { open(Screen.Document(library, document.id)) }
                }
                if (older.isNotEmpty()) item { Header(stringResource(R.string.home_unpaid_older)) }
                items(older, key = { it.id }) { document ->
                    DocumentItem(document, showPlace = true) { open(Screen.Document(library, document.id)) }
                }
            }
        }
    }
}

/** @agent claude-opus-5-6 */
private suspend fun answer(app: App, shelf: Shelf, bills: List<Document>, paid: Set<String>) {
    bills
        .map { Settlement.answer(shelf, it, isPaid = it.id in paid).enqueue(app, shelf.library.location) }
        .forEach { it.await() }
    shelf.readings?.asked()
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaidQuestion(
    bills: List<Document>,
    onOpen: (Document) -> Unit,
    back: () -> Unit,
    onDone: (Set<String>) -> Unit,
) {
    var paid by rememberSaveable { mutableStateOf(emptyList<String>()) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.unpaid_question)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 2.dp) {
                Button(
                    onClick = { onDone(paid.toSet()) },
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                ) {
                    Text(stringResource(R.string.done))
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            items(bills, key = { it.id }) { bill ->
                val payment = bill.details.payment
                val time = payment?.due?.let { stringResource(R.string.payment_due, it.formatted()) }
                ListItem(
                    onClick = { onOpen(bill) },
                    leadingContent = {
                        Checkbox(
                            checked = bill.id in paid,
                            onCheckedChange = { paid = if (it) paid + bill.id else paid - bill.id },
                            modifier = Modifier.semantics { contentDescription = bill.title },
                        )
                    },
                    supportingContent = {
                        Text(
                            listOfNotNull(bill.details.correspondent, time ?: bill.date.formatted()).joinToString(" · ")
                        )
                    },
                    trailingContent =
                        payment?.amount?.let { amount ->
                            { Text(amount.formatted(), style = MaterialTheme.typography.bodyMedium.figures) }
                        },
                ) {
                    Text(bill.title)
                }
            }
        }
    }
}
