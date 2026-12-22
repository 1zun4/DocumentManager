package net.ccbluex.documentmanager.selection

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.document.local
import net.ccbluex.documentmanager.document.original
import net.ccbluex.documentmanager.document.placeName
import net.ccbluex.documentmanager.document.provided
import net.ccbluex.documentmanager.document.save
import net.ccbluex.documentmanager.library.LibraryModel
import net.ccbluex.documentmanager.library.Message
import net.ccbluex.documentmanager.payment.contents

/** @agent claude-opus-5-6 */
class Batch(@StringRes val title: Int, val documents: List<Document>, private val job: Job) {
    var done by mutableIntStateOf(0)

    var missing by mutableStateOf<List<Document>>(emptyList())
        private set

    private var answer = CompletableDeferred<Boolean>()

    fun stop() = job.cancel()

    fun answer(isRetried: Boolean) {
        answer.complete(isRetried)
    }

    suspend fun ask(documents: List<Document>): Boolean {
        answer = CompletableDeferred()
        missing = documents
        return answer.await().also { missing = emptyList() }
    }

    suspend fun <T> each(block: suspend (Document) -> T): List<T> = documents.map { document ->
        currentCoroutineContext().ensureActive()
        block(document).also { done++ }
    }
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class SelectionModel(app: App, library: String) : LibraryModel(app, library) {
    val contents: StateFlow<Contents?> =
        shelf
            .filterNotNull()
            .flatMapLatest(app::contents)
            .stateIn(viewModelScope, SharingStarted.Eagerly, shelf.value?.contents?.value)

    abstract val label: String

    abstract val documents: List<Document>

    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    var batch by mutableStateOf<Batch?>(null)
        private set

    var ready by mutableStateOf<List<Uri>>(emptyList())
        private set

    var unsaved by mutableStateOf<File?>(null)
        private set

    init {
        viewModelScope.launch { opening.await()?.let { if (it.contents.value == null) refresh() } }
    }

    fun refresh() = attempt { shelf ->
        shelf.refresh()
        shelf.problem.value?.let { throw it }
    }

    fun toggle(document: Document) {
        selected = if (document.id in selected) selected - document.id else selected + document.id
    }

    fun selectAll() {
        selected = documents.map { it.id }.toSet()
    }

    fun clear() {
        selected = emptySet()
    }

    fun share() =
        work(R.string.selection_fetching) { shelf, batch ->
            ready = batch.each { shelf.original(app, it) ?: shelf.local(app, it) }
            clear()
        }

    fun zip() =
        work(R.string.selection_fetching) { shelf, batch ->
            ready = listOf(provided(app, zip(shelf, batch)))
            clear()
        }

    fun save() = work(R.string.selection_fetching) { shelf, batch -> unsaved = zip(shelf, batch) }

    fun save(zip: File, place: Uri?) =
        work(R.string.selection_saving, isCounted = false) { _, _ ->
            val isSaved = save(app, zip, place)
            if (isSaved) clear()
            if (place == null) return@work
            val text = if (isSaved) R.string.selection_saved else R.string.selection_not_saved
            say(Message(app.getString(text, placeName(app, place))))
        }

    fun handedOut() {
        ready = emptyList()
        unsaved = null
    }

    fun move(project: List<String>) =
        work(R.string.selection_moving) { shelf, batch ->
            batch.each { shelf.move(it, project) }
            clear()
        }

    fun delete() =
        work(R.string.selection_deleting) { shelf, batch ->
            batch.each { shelf.delete(it) }
            clear()
        }

    fun stop() {
        batch?.stop()
        batch = null
    }

    private suspend fun zip(shelf: Shelf, batch: Batch): File =
        shelf.zip(app, label, batch.documents, { batch.done = it }, batch::ask)

    private fun work(
        @StringRes title: Int,
        isCounted: Boolean = true,
        block: suspend (Shelf, Batch) -> Unit,
    ) = attempt { shelf ->
        if (batch != null) return@attempt
        val chosen = if (isCounted) documents.filter { it.id in selected } else emptyList()
        val current = Batch(title, chosen, currentCoroutineContext().job)
        batch = current
        try {
            block(shelf, current)
        } finally {
            if (batch === current) batch = null
        }
    }
}
