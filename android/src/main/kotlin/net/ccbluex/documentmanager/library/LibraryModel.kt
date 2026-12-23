package net.ccbluex.documentmanager.library

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Before
import net.ccbluex.documentmanager.archive.Shelf

/** @agent claude-opus-5-6 */
class Message(
    val text: String,
    val label: Int = R.string.retry,
    val onSeen: () -> Unit = {},
    val action: (() -> Unit)? = null,
)

/** @agent claude-opus-5-6 */
abstract class LibraryModel(protected val app: App, library: String) : ViewModel() {
    private val opened = MutableStateFlow(app.shelves.value.firstOrNull { it.library.id == library })

    protected val opening: Deferred<Shelf?> =
        app.scope.async {
            opened.value ?: app.shelves().firstOrNull { it.library.id == library }.also { opened.value = it }
        }

    val shelf: StateFlow<Shelf?> = opened.asStateFlow()

    var message by mutableStateOf<Message?>(null)

    private var undo by mutableStateOf<Message?>(null)

    protected fun attempt(block: suspend (Shelf) -> Unit) {
        app.scope.launch(Dispatchers.Main) {
            val shelf = opening.await() ?: return@launch say(Message(app.getString(R.string.library_lost)))
            val problem =
                try {
                    block(shelf)
                    return@launch
                } catch (e: IOException) {
                    e
                } catch (e: SecurityException) {
                    e
                }
            val retry = { attempt(block) }
            say(Message(describe(app, problem), action = retry.takeIf { problem !is FileNotFoundException }))
        }
    }

    protected fun offerUndo(ids: List<String>, onUndone: suspend () -> Unit = {}) = viewModelScope.launch {
        val shelf = opening.await() ?: return@launch
        app.outbox.before
            .map { before ->
                before?.takeIf {
                    it.library == shelf.library.id && ids.any { id -> it.document == (shelf.document(id)?.id ?: id) }
                }
            }
            .distinctUntilChangedBy { it?.pdf }
            .collect { before ->
                if (message === undo) message = null
                undo = before?.let { undoable(it, onUndone) }
                undo?.let { message = it }
            }
    }

    protected suspend fun sayOnceQuiet(message: Message) {
        snapshotFlow { this.message == null && undo == null }.first { it }
        this.message = message
        try {
            awaitCancellation()
        } finally {
            if (this.message === message) this.message = null
        }
    }

    private fun undoable(before: Before, onUndone: suspend () -> Unit) =
        Message(
            text = app.getString(R.string.document_saved),
            label = R.string.undo,
            onSeen = { app.scope.launch { app.outbox.forget(before) } },
        ) {
            attempt {
                app.outbox.undo(before)
                onUndone()
            }
        }

    protected suspend fun say(message: Message) {
        if (viewModelScope.isActive) this.message = message else app.tell(message.text)
    }
}

/** @agent claude-opus-5-6 */
@Composable
fun Messages(model: LibraryModel, snackbar: SnackbarHostState) {
    val message = model.message
    val label = message?.action?.let { stringResource(message.label) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(message, lifecycle) {
        if (message == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val result =
                snackbar.showSnackbar(
                    message = message.text,
                    actionLabel = label,
                    duration = SnackbarDuration.Long,
                )
            if (model.message === message) model.message = null
            if (result == SnackbarResult.ActionPerformed) message.action?.invoke() else message.onSeen()
        }
    }
}
