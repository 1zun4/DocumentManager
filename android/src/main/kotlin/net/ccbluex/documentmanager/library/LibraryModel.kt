package net.ccbluex.documentmanager.library

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Shelf

/** @agent claude-opus-5-6 */
class Message(val text: String, val label: Int = R.string.retry, val action: (() -> Unit)? = null)

/** @agent claude-opus-5-6 */
abstract class LibraryModel(protected val app: App, library: String) : ViewModel() {
    private val opened = MutableStateFlow(app.shelves.value.firstOrNull { it.library.id == library })

    protected val opening: Deferred<Shelf?> =
        app.scope.async {
            opened.value ?: app.shelves().firstOrNull { it.library.id == library }.also { opened.value = it }
        }

    val shelf: StateFlow<Shelf?> = opened.asStateFlow()

    var message by mutableStateOf<Message?>(null)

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

    protected suspend fun say(message: Message) {
        if (viewModelScope.isActive) this.message = message else app.tell(message.text)
    }
}

/** @agent claude-opus-5-6 */
@Composable
fun Messages(model: LibraryModel, snackbar: SnackbarHostState) {
    val message = model.message
    val label = message?.action?.let { stringResource(message.label) }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        val result =
            snackbar.showSnackbar(
                message = message.text,
                actionLabel = label,
                duration = SnackbarDuration.Long,
            )
        if (model.message === message) model.message = null
        if (result == SnackbarResult.ActionPerformed) message.action?.invoke()
    }
}
