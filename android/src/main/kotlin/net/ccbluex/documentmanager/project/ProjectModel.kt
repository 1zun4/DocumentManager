package net.ccbluex.documentmanager.project

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.document.local
import net.ccbluex.documentmanager.document.original
import net.ccbluex.documentmanager.document.share
import net.ccbluex.documentmanager.library.LibraryModel
import net.ccbluex.documentmanager.payment.contents

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProjectModel(app: App, library: String, val path: List<String>) : LibraryModel(app, library) {
    val contents: StateFlow<Contents?> =
        shelf
            .filterNotNull()
            .flatMapLatest(app::contents)
            .stateIn(viewModelScope, SharingStarted.Eagerly, shelf.value?.contents?.value)

    val isRefreshing: StateFlow<Boolean> =
        shelf.flatMapLatest { it?.isRefreshing ?: flowOf(false) }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    init {
        viewModelScope.launch { opening.await()?.let { if (it.contents.value == null) refresh() } }
    }

    fun refresh() = attempt { shelf ->
        shelf.refresh()
        shelf.problem.value?.let { throw it }
    }

    fun group(heading: String?) = attempt { it.group(path, heading) }

    fun toggle(document: Document) {
        selected = if (document.id in selected) selected - document.id else selected + document.id
    }

    fun clear() {
        selected = emptySet()
    }

    fun chosen(): List<Document> = contents.value?.documents.orEmpty().filter { it.id in selected }

    fun share(context: Context) = attempt { shelf ->
        share(context, chosen().map { shelf.original(app, it) ?: shelf.local(app, it) })
        clear()
    }

    fun move(project: List<String>) = attempt { shelf ->
        chosen().forEach { shelf.move(it, project) }
        clear()
    }

    fun delete() = attempt { shelf ->
        chosen().forEach { shelf.delete(it) }
        clear()
    }
}
