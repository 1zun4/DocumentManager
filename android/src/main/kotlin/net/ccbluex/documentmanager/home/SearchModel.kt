package net.ccbluex.documentmanager.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Filter
import net.ccbluex.documentmanager.archive.Results
import net.ccbluex.documentmanager.archive.search
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.selection.SelectionModel

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchModel(app: App, library: String) : SelectionModel(app, library) {
    private val words = MutableStateFlow("")
    private val filter = MutableStateFlow(Filter())

    var isBusy by mutableStateOf(false)
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    val unread: StateFlow<Int> =
        shelf
            .flatMapLatest { it?.let(app.backlog::unread) ?: flowOf(0) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val results: StateFlow<Results?> =
        words
            .flatMapLatest { words ->
                combine(contents.filterNotNull(), filter, found(words), texts(words)) { all, filter, found, texts ->
                    all.search(words, filter, found, texts)
                }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    override val label: String
        get() {
            val chosen = filter.value.run { listOfNotNull(year?.toString(), sender, type, project?.last()) }
            return (chosen + words.value)
                .filter { it.isNotEmpty() }
                .joinToString(" ")
                .ifEmpty { app.getString(R.string.home_title) }
        }

    override val documents: List<Document>
        get() = results.value?.run { documents + named }.orEmpty()

    init {
        viewModelScope.launch { opening.await()?.takeIf { it.texts != null }?.refresh() }
    }

    fun search(words: String, filter: Filter) {
        this.words.value = words.trim()
        this.filter.value = filter
    }

    private fun found(words: String): Flow<Set<String>> =
        contents.mapLatest { ask(words) }.filterNotNull().onStart { emit(emptySet()) }.distinctUntilChanged()

    private fun texts(words: String): Flow<Map<String, Set<String>>> =
        unread.map { opening.await()?.texts?.search(words).orEmpty() }.distinctUntilChanged()

    private suspend fun ask(words: String): Set<String>? {
        if (words.isEmpty()) {
            problem = null
            return null
        }
        delay(300)
        isBusy = true
        return try {
            opening.await()?.archive?.search(words).also { problem = null }
        } catch (e: IOException) {
            problem = app.getString(R.string.search_titles_only, describe(app, e))
            null
        } finally {
            isBusy = false
        }
    }
}
