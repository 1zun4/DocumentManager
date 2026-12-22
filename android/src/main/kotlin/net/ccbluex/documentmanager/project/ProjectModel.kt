package net.ccbluex.documentmanager.project

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.document.local
import net.ccbluex.documentmanager.document.original
import net.ccbluex.documentmanager.document.share
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.payment.contents

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class ProjectModel(private val app: App, library: String, val path: List<String>) : ViewModel() {
    val shelf: Shelf? = app.shelves.value.firstOrNull { it.library.id == library }

    val contents: StateFlow<Contents?> =
        (shelf?.let(app::contents) ?: flowOf(null)).stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            shelf?.contents?.value,
        )

    val isRefreshing: StateFlow<Boolean> = shelf?.isRefreshing ?: MutableStateFlow(false)

    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    fun refresh() = attempt { shelf?.refresh() }

    fun group(heading: String?) = attempt { shelf?.group(path, heading) }

    fun toggle(document: Document) {
        selected = if (document.id in selected) selected - document.id else selected + document.id
    }

    fun clear() {
        selected = emptySet()
    }

    fun chosen(): List<Document> = contents.value?.documents.orEmpty().filter { it.id in selected }

    fun share(context: Context) = attempt {
        val shelf = shelf ?: return@attempt
        share(context, chosen().map { shelf.original(app, it) ?: shelf.local(app, it) })
        clear()
    }

    fun move(project: List<String>) = attempt {
        val shelf = shelf ?: return@attempt
        withContext(NonCancellable) { chosen().forEach { shelf.move(it, project) } }
        clear()
    }

    fun delete() = attempt {
        val shelf = shelf ?: return@attempt
        withContext(NonCancellable) { chosen().forEach { shelf.delete(it) } }
        clear()
    }

    private fun attempt(block: suspend () -> Unit) {
        viewModelScope.launch {
            problem =
                try {
                    block()
                    null
                } catch (e: IOException) {
                    describe(app, e)
                } catch (e: SecurityException) {
                    describe(app, e)
                }
        }
    }
}
