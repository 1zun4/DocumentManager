package net.ccbluex.documentmanager.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.ccbluex.documentmanager.LocalToday
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.library.Marked
import net.ccbluex.documentmanager.payment.contents

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnpaidScreen(library: String, open: (Screen) -> Unit, back: () -> Unit) {
    val app = LocalContext.current.app
    val shelf = app.shelves.collectAsStateWithLifecycle().value.firstOrNull { it.library.id == library } ?: return
    val contents by remember(shelf) { app.contents(shelf) }.collectAsStateWithLifecycle(null)
    val due = contents?.due(LocalToday.current).orEmpty()
    val older = (contents?.unpaid.orEmpty() - due.toSet()).sortedByDescending { it.date }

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
