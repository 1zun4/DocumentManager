package net.ccbluex.documentmanager.home

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Mark
import net.ccbluex.documentmanager.archive.Pending
import net.ccbluex.documentmanager.archive.Project
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.archive.whole
import net.ccbluex.documentmanager.document.handOut
import net.ccbluex.documentmanager.document.share
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.payment.contents
import net.ccbluex.documentmanager.pdf.pages
import net.ccbluex.documentmanager.review.Review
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

    val unread: StateFlow<Int> =
        app.shelf
            .flatMapLatest { it?.let(app.backlog::unread) ?: flowOf(0) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    private val marks: Flow<List<Mark>> =
        Mark.waiting(app)
            .distinctUntilChanged()
            .transformLatest { marks ->
                if (marks.isNotEmpty()) delay(5.seconds)
                emit(marks)
            }
            .onStart { emit(emptyList()) }

    val waiting: StateFlow<Waiting> =
        combine(app.reviews.unfinished, app.outbox.items, marks, app.settings.data) { reviews, documents, marks, _ ->
                Waiting(
                    reviews = reviews.filterValues { !it.isEmpty }.toList().sortedByDescending { it.second.started },
                    documents = documents,
                    libraries = app.shelves().associate { it.library.id to it.name },
                    marks = marks,
                )
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, Waiting())

    var shown by mutableStateOf<String?>(null)

    init {
        viewModelScope.launch { app.shelf.filterNotNull().collect { it.refresh() } }
    }

    fun refresh() {
        viewModelScope.launch { app.shelf.value?.refresh() }
        app.outbox.deliverNow()
    }

    fun startOver(shelf: Shelf) {
        app.scope.launch {
            shelf.startOver()
            app.outbox.deliverNow()
        }
    }

    fun switch(library: Library) {
        viewModelScope.launch { app.settings.updateData { it.copy(current = library.id) } }
    }

    fun retry(document: Pending) {
        app.scope.launch { app.outbox.retry(document.key) }
    }

    fun move(documents: List<Pending>, library: String) {
        app.scope.launch { app.outbox.move(documents.map { it.key }.toSet(), library) }
    }

    fun edit(document: Pending, open: (Screen) -> Unit) {
        viewModelScope.launch {
            val isFree = app.outbox.handBack(document.key) { open(Screen.Review(app.reviews.start(Review.of(it)))) }
            if (!isFree) app.tell(app.getString(R.string.home_saving))
        }
    }

    fun discard(document: Pending) {
        app.scope.launch { app.outbox.discard(document.key) }
    }

    fun pages(document: Pending): Flow<Bitmap> = flow {
        emitAll(app.pdf.pages(File(document.pdf).whole(), 1080).take(3))
    }

    fun share(document: Pending, context: Context) {
        viewModelScope.launch {
            try {
                val name = document.details.fileName(LocalDate.now())
                val uri = handOut(app, name) { File(document.pdf).copyTo(it) }
                share(context, listOf(uri), document.details.title)
            } catch (e: IOException) {
                app.tell(describe(app, e))
            }
        }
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
