package net.ccbluex.documentmanager.project

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.selection.SelectionModel

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProjectModel(app: App, library: String, val path: List<String>) : SelectionModel(app, library) {
    override val label: String
        get() = path.last()

    override val documents: List<Document>
        get() = contents.value?.documents(path).orEmpty()

    val isRefreshing: StateFlow<Boolean> =
        shelf.flatMapLatest { it?.isRefreshing ?: flowOf(false) }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun group(heading: String?) = attempt { it.group(path, heading) }
}
