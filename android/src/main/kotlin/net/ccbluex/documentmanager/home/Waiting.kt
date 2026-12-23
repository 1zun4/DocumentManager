package net.ccbluex.documentmanager.home

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Hold
import net.ccbluex.documentmanager.archive.Mark
import net.ccbluex.documentmanager.archive.Pending
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.archive.isHeld
import net.ccbluex.documentmanager.archive.needsUser
import net.ccbluex.documentmanager.review.Review

/** @agent claude-opus-5-6 */
class Waiting(
    val reviews: List<Pair<String, Review>> = emptyList(),
    val documents: List<Pending> = emptyList(),
    val libraries: Map<String, String> = emptyMap(),
    val marks: List<Mark> = emptyList(),
) {
    val stranded: List<Pending>
        get() = documents.filter(::isStranded)

    fun isStranded(document: Pending): Boolean = document.library !in libraries

    fun scans(library: String): Set<String> =
        (reviews.filter { it.second.inbox == library }.flatMap { it.second.scans } +
                documents.mapNotNull { it.scans }.filter { it.library == library }.flatMap { it.documents })
            .toSet()
}

/** @agent claude-opus-5-6 */
fun LazyListScope.waiting(waiting: Waiting, shelf: Shelf?, model: HomeModel, open: (Screen) -> Unit) {
    items(waiting.reviews, key = { (id, _) -> "review-$id" }) { (id, review) ->
        ActionCard(
            icon = Icons.Outlined.DocumentScanner,
            title = stringResource(R.string.review_unfinished),
            text = review.summary(),
            action = stringResource(R.string.review_continue),
        ) {
            open(Screen.Review(id))
        }
    }
    val stranded = waiting.stranded
    if (stranded.isNotEmpty()) {
        item(key = "stranded") {
            ActionCard(
                icon = Icons.Outlined.FolderOff,
                title = pluralStringResource(R.plurals.home_stranded, stranded.size, stranded.size),
                text = stringResource(R.string.home_stranded_text),
                action = shelf?.let { stringResource(R.string.home_stranded_save) },
            ) {
                shelf?.let { model.move(stranded, it.library.id) }
            }
        }
    }
    if (waiting.documents.isEmpty() && waiting.marks.isEmpty()) return
    item(key = "waiting") { Header(stringResource(R.string.home_waiting)) }
    items(waiting.marks, key = { "mark-${it.work}" }) { mark ->
        ListItem(
            onClick = { open(Screen.Document(mark.library, mark.document)) },
            leadingContent = { Tile(Icons.Outlined.CloudUpload) },
            supportingContent = {
                val library = waiting.libraries[mark.library].takeIf { mark.library != shelf?.library?.id }
                val texts = listOf(mark.label, R.string.home_waiting_connection).map { stringResource(it) }
                Text((listOfNotNull(library) + texts).joinToString(" · "))
            },
        ) {
            Text(mark.title)
        }
    }
    items(waiting.documents, key = { "pending-${it.key}" }) { document ->
        ListItem(
            onClick = { model.shown = document.key },
            leadingContent = { Tile(Icons.Outlined.CloudUpload) },
            supportingContent = {
                val library = waiting.libraries[document.library].takeIf { document.library != shelf?.library?.id }
                Text(
                    listOfNotNull(library, document.status(waiting)).joinToString(" · "),
                    color = if (document.needsUser) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
            },
        ) {
            Text(document.title())
        }
    }
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WaitingDocument(model: HomeModel, waiting: Waiting, document: Pending, shelf: Shelf?, open: (Screen) -> Unit) {
    val context = LocalContext.current
    val isStranded = waiting.isStranded(document)
    var isLeaving by rememberSaveable { mutableStateOf(false) }
    fun close(then: () -> Unit) {
        model.shown = null
        then()
    }
    Preview(
        title = document.title(),
        text = document.status(waiting),
        pages = remember(document.pdf) { model.pages(document) },
        onDismiss = { model.shown = null },
    ) { isShown ->
        when {
            isStranded && shelf != null ->
                Button({ close { model.move(listOf(document), shelf.library.id) } }, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.home_stranded_save_in, shelf.name))
                }
            !isStranded && document.isHeld ->
                Button({ close { model.retry(document) } }, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.retry))
                }
        }
        FlowRow {
            if (isShown && document.change == null && (isStranded || document.isHeld)) {
                val isAlone = waiting.libraries.size < 2
                TextButton({ close { model.edit(document, open) } }) {
                    Text(stringResource(if (isAlone) R.string.edit_details else R.string.home_waiting_edit))
                }
            }
            TextButton({ model.share(document, context) }) { Text(stringResource(R.string.share)) }
            TextButton({ isLeaving = true }) { Text(stringResource(document.discard)) }
        }
    }
    if (isLeaving) {
        AlertDialog(
            onDismissRequest = { isLeaving = false },
            title = { Text(stringResource(R.string.home_discard_title, document.title())) },
            text = { Text(stringResource(document.fate)) },
            confirmButton = {
                TextButton({ close { model.discard(document) } }) { Text(stringResource(document.discard)) }
            },
            dismissButton = { TextButton({ isLeaving = false }) { Text(stringResource(R.string.review_keep)) } },
        )
    }
}

/** @agent claude-opus-5-6 */
@Composable
fun Saved(snackbar: SnackbarHostState, open: (Screen) -> Unit) {
    val app = LocalContext.current.app
    val saved by app.outbox.saved.collectAsStateWithLifecycle()
    val current by app.shelf.collectAsStateWithLifecycle()
    val (shelf, document) = saved.firstOrNull() ?: return
    val library = shelf.name.takeIf { document.project.isEmpty() || shelf != current }
    val isAlone = saved.size == 1
    val text =
        if (isAlone) {
            stringResource(R.string.home_saved_in, (listOfNotNull(library) + document.project).joinToString(" / "))
        } else {
            pluralStringResource(R.plurals.home_saved, saved.size, saved.size)
        }
    val action = stringResource(R.string.trash_open).takeIf { isAlone }
    LaunchedEffect(saved) {
        try {
            val result = snackbar.showSnackbar(text, action, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) open(Screen.Document(shelf.library.id, document.id))
        } finally {
            app.outbox.forget(saved)
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Review.summary(): String? {
    val titles = items.map { it.title }.filter { it.isNotBlank() }
    return when {
        titles.isNotEmpty() -> titles.joinToString(", ")
        files.isNotEmpty() -> pluralStringResource(R.plurals.review_pages, files.size, files.size)
        else -> null
    }
}

/** @agent claude-opus-5-6 */
@Composable private fun Pending.title(): String = details.title.ifBlank { stringResource(R.string.untitled) }

/** @agent claude-opus-5-6 */
@Composable
private fun Pending.status(waiting: Waiting): String {
    val text =
        when {
            waiting.isStranded(this) -> R.string.home_stranded_text
            hold == null -> if (change == null) R.string.home_saving else R.string.home_change_saving
            else -> if (change == null) R.string.home_waiting_connection else R.string.home_change_waiting
        }
    return error.takeUnless { waiting.isStranded(this) } ?: stringResource(text)
}

/** @agent claude-opus-5-6 */
private val Pending.fate: Int
    get() =
        when {
            hold == Hold.SERVER -> R.string.home_discard_sent
            change != null -> R.string.home_discard_change
            else -> R.string.home_discard_text
        }

/** @agent claude-opus-5-6 */
private val Pending.discard: Int
    get() = if (change == null) R.string.home_waiting_discard else R.string.home_change_discard
