package net.ccbluex.documentmanager.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Pending
import net.ccbluex.documentmanager.archive.Project
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.payment.contents
import net.ccbluex.documentmanager.settings.Library

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeModel(private val app: App) : ViewModel() {
    val shelf: StateFlow<Shelf?> = app.shelf

    val contents: StateFlow<Contents?> =
        app.shelf
            .flatMapLatest { it?.let(app::contents) ?: flowOf(null) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val isRefreshing: StateFlow<Boolean> =
        app.shelf
            .flatMapLatest { it?.isRefreshing ?: flowOf(false) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val problem: StateFlow<Exception?> =
        app.shelf.flatMapLatest { it?.problem ?: flowOf(null) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val pending: StateFlow<List<Pending>> =
        combine(app.outbox.items, app.shelf) { items, shelf -> items.filter { it.library == shelf?.library?.id } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch { app.shelf.filterNotNull().collect { it.refresh() } }
    }

    fun refresh() {
        viewModelScope.launch { app.shelf.value?.refresh() }
    }

    fun switch(library: Library) {
        viewModelScope.launch { app.settings.updateData { it.copy(current = library.id) } }
    }

    fun retry() = app.outbox.deliverSoon()

    fun discard(pending: Pending) {
        viewModelScope.launch { app.outbox.discard(pending.key) }
    }
}

/** @agent claude-opus-5-5 */
data class Group(val header: String?, val projects: List<Project>)

/** @agent claude-opus-5-5 */
fun groups(projects: List<Project>): List<Group> {
    val top = projects.filter { it.path.size == 1 }
    val headers = top.mapNotNull { it.heading }.distinct().sortedBy { it.lowercase() }
    val loose = top.filter { it.heading == null }
    return headers.map { header -> Group(header, top.filter { it.heading == header }) } +
        listOfNotNull(loose.takeIf { it.isNotEmpty() }?.let { Group(null, it) })
}
