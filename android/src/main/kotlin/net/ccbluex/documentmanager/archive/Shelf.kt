package net.ccbluex.documentmanager.archive

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class Shelf(
    context: Context,
    library: Library,
    archive: Archive,
    private val outbox: Outbox = context.app.outbox,
) {
    private val app = context.app
    private val copies = app.copies
    private val scope = app.scope
    private val state = MutableStateFlow(contents(context, library.id))
    private val copied = MutableStateFlow<Map<String, String>?>(null)
    private val isKept = MutableStateFlow(library.isKept)
    private val sorting = Mutex()
    private val fetching = Mutex()
    private val day = MutableStateFlow(LocalDate.now())
    private val loading = Mutex()
    private val busy = MutableStateFlow(false)
    private val quiet = MutableStateFlow(false)
    @Volatile private var lastLoad: TimeMark? = null
    private val failure = MutableStateFlow<Exception?>(null)
    private val trashed = MutableStateFlow<List<Document>>(emptyList())
    private val edits = AtomicInteger()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val followers = MutableStateFlow<Map<String, String>>(emptyMap())
    private val caching = Mutex()
    private val pausing = Mutex()
    private val running = MutableStateFlow(0)
    private var writing: Job? = null
    @Volatile private var isClosed = false
    @Volatile private var isReached = false

    var library: Library by mutableStateOf(library)
        private set

    @Volatile
    var archive: Archive = archive
        private set

    val filed: StateFlow<Contents?> = state.asStateFlow()

    val isLoading: StateFlow<Boolean> = busy.asStateFlow()

    val isRefreshing: Flow<Boolean> = combine(busy, quiet) { isBusy, isQuiet -> isBusy && !isQuiet }

    val problem: StateFlow<Exception?> = failure.asStateFlow()

    val deleted: StateFlow<List<Document>> = trashed.asStateFlow()

    val renewed: StateFlow<Map<String, String>> = followers.asStateFlow()

    val here: Flow<Map<String, String>> = copied.filterNotNull()

    val size: Flow<Long> = here.map { copies.size(library.id) }

    val changes: Flow<Unit> = combine(state, here, isKept, failure, busy) { _, _, _, _, _ -> }

    val elsewhere: StateFlow<Elsewhere> =
        changes
            .conflate()
            .transform {
                emit(notHere())
                delay(1.seconds)
            }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), Elsewhere())

    val texts: Texts? =
        if (archive is FolderArchive) Texts(File(context.filesDir, "libraries/${library.id}.texts")) else null

    val readings: Readings? = texts?.let { texts ->
        val build = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        Readings(File(context.filesDir, "libraries/${library.id}.readings.json"), texts, build)
    }

    private val notes: StateFlow<Notes> = readings?.notes ?: MutableStateFlow(Notes.NONE)

    val contents: StateFlow<Contents?> =
        combine(state, notes, day) { contents, notes, day -> contents?.let { notes.over(it, day) } }
            .stateIn(scope, SharingStarted.Eagerly, state.value?.let { notes.value.over(it, day.value) })

    val name: String
        get() = library.name

    init {
        scope.launch { sort() }
    }

    fun document(id: String, contents: Contents? = null): Document? =
        if (contents == null) filed(id)?.let(::shown) else contents.document(id) ?: contents.document(latest(id))

    private fun filed(id: String): Document? = state.value?.run { document(id) ?: document(latest(id)) }

    private fun shown(document: Document): Document =
        notes.value.over(Contents(listOf(document)), day.value).documents.single()

    private fun Document.unread(): Document =
        if (isRead) copy(details = filed(id)?.details ?: Details()).plain() else plain()

    suspend fun find(id: String): Document? {
        document(id)?.let {
            return it
        }
        refresh()
        isLoading.first { !it }
        problem.value?.let { throw it }
        return document(id) ?: moved(id)
    }

    private suspend fun moved(id: String): Document? =
        try {
            archive.current(Document(id, "")).takeIf { it.id != id }?.also { follow(id, it.id) }
        } catch (_: DocumentGoneException) {
            null
        }

    suspend fun check(id: String) {
        val known = filed(id) ?: return
        try {
            edit(known) { document ->
                val current = archive.current(document).copy(revision = document.revision)
                if (current != document) replace(document, current)
            }
        } catch (_: IOException) {} catch (_: SecurityException) {}
    }

    fun connect(library: Library, archive: Archive) {
        val old = this.archive
        this.library = library
        if (isKept.value != library.isKept) {
            isKept.value = library.isKept
            scope.launch { sort() }
        }
        if (archive === old) return
        this.archive = archive
        scope.launch(Dispatchers.IO) { old.close() }
    }

    suspend fun pause(block: suspend () -> Unit) = pausing.withLock {
        running.first { it == 0 }
        withContext(NonCancellable) { block() }
    }

    fun show(contents: Contents) {
        edits.incrementAndGet()
        publish(contents)
        failure.value = null
    }

    fun close() {
        isClosed = true
    }

    suspend fun join() = loading.withLock { caching.withLock { sorting.withLock {} } }

    suspend fun look() {
        val isFresh = lastLoad?.elapsedNow()?.let { it < 1.minutes } == true
        if (!isFresh || library.location.isOnPhone || failure.value != null) refresh(isQuiet = true)
    }

    suspend fun refresh(isQuiet: Boolean = false) {
        if (!isQuiet) quiet.value = false
        if (!loading.tryLock()) return
        try {
            quiet.value = isQuiet
            load { state.value }
        } finally {
            loading.unlock()
        }
    }

    suspend fun startOver() = loading.withLock {
        quiet.value = false
        load { null }
    }

    private suspend fun load(known: () -> Contents?) {
        if (isClosed) return
        day.value = LocalDate.now()
        busy.value = true
        var used = archive
        try {
            var loaded: Contents
            do {
                val start = edits.get()
                used = archive
                loaded = used.load(known())
            } while (edits.get() != start)
            publish(loaded)
            lastLoad = TimeSource.Monotonic.markNow()
            failure.value = null
            sort(isLoaded = true)
            if (!isReached) {
                isReached = true
                outbox.retry { it.library == library.id && it.hold == Hold.LOGIN }
                Mark.retry(app, library)
            }
        } catch (e: IOException) {
            failed(used, e)
        } catch (e: SecurityException) {
            failed(used, e)
        } finally {
            busy.value = false
        }
    }

    private suspend fun failed(used: Archive, e: Exception) {
        if (used !== archive) return
        failure.value = e
        isReached = false
        sort()
    }

    private suspend fun sort(isLoaded: Boolean = false) {
        if (library.location is Location.Phone) return
        sorting.withLock {
            copied.value = copies.sort(library.id, state.value ?: Contents(), isKept.value, isLoaded)
        }
    }

    private suspend fun notHere(): Elsewhere {
        val isShown = isKept.value || failure.value != null
        return state.value?.takeIf { isShown }?.elsewhere(here.first()) ?: Elsewhere()
    }

    suspend fun wanted(): List<Document> {
        val here = here.first()
        return fitting(state.value?.takeIf { isKept.value }?.due(here).orEmpty())
    }

    suspend fun isWanted(document: Document): Boolean = isKept.value && fitting(listOf(document)).isNotEmpty()

    private suspend fun fitting(documents: List<Document>): List<Document> {
        val (outdated, missing) = documents.partition { it.id in here.first() }
        return outdated + copies.fitting(missing)
    }

    suspend fun fetch(document: Document, from: Archive, to: File) {
        if (library.location is Location.Phone) return from.copy(document, to)
        fetching.withLock {
            if (isClosed) throw IOException("${library.name} is closed")
            if (copies.copy(library.id, document, to)) return
            from.copy(document, to)
            if (isWanted(document)) put(document, to, isOpened = false)
        }
    }

    private suspend fun put(document: Document, file: File, isOpened: Boolean) {
        if (library.location is Location.Phone) return
        val hasRemoved = sorting.withLock {
            if (isClosed) return
            val hasRemoved = copies.put(library.id, document, file, isOpened)
            copied.update { it?.plus(document.id to document.stamp) }
            hasRemoved
        }
        if (hasRemoved) sort()
    }

    suspend fun read(document: Document): ByteArray {
        val isOnPhone = library.location is Location.Phone && !isWaiting(document)
        if (isOnPhone || document.deleted != null) return stored { archive.read(document) }
        return withContext(Dispatchers.IO) {
            val file = File.createTempFile("read", null, app.cacheDir)
            try {
                copy(document, file)
                file.readBytes()
            } finally {
                file.delete()
            }
        }
    }

    suspend fun copy(shown: Document, to: File) {
        val document = document(shown.id) ?: shown
        if (outbox.copy(library.id, document.id, to) || copies.copy(library.id, document, to)) return
        stored { archive.copy(document, to) }
    }

    suspend fun open(shown: Document, to: File): Boolean {
        val document = document(shown.id) ?: shown
        if (outbox.copy(library.id, document.id, to) || copies.open(library.id, document, to)) return true
        try {
            stored { archive.copy(document, to) }
        } catch (e: IOException) {
            if (e !is DocumentGoneException && copies.openOlder(library.id, document, to)) return false
            throw if (e is ServiceException && e.isUnanswered) DocumentElsewhereException(document.path, e) else e
        }
        remember(document, to)
        return true
    }

    suspend fun original(shown: Document): Original? {
        val document = document(shown.id) ?: shown
        if (isWaiting(document)) return null
        return try {
            archive.original(document)
        } catch (e: ServiceException) {
            if (e.isUnanswered && copies.has(library.id, document)) null else throw e
        }
    }

    private suspend fun remember(document: Document, file: File) {
        try {
            put(document, file, isOpened = true)
        } catch (_: IOException) {}
    }

    suspend fun isWaiting(document: Document): Boolean =
        outbox.items.first().any { it.changes(library.id, document.id) }

    suspend fun rewrite(
        document: Document,
        basis: Basis,
        items: List<String> = emptyList(),
        canUndo: Boolean = true,
        write: (File) -> Unit,
    ) = outbox.change(library.id, document, basis, items, canUndo, write)

    fun uri(document: Document): Uri? = ((archive as? FolderArchive)?.files as? DocumentTree)?.open(document.path)

    suspend fun save(
        project: List<String>,
        details: Details,
        pdf: File,
        key: String,
    ): Document = edit {
        check()
        archive.save(project, details, pdf, key).also { saved ->
            check()
            if (saved.deleted == null) {
                remember(saved.undated(), pdf)
                change { contents -> contents.copy(documents = contents.documents.without(saved) + saved) }
            }
        }
    }

    suspend fun update(document: Document, change: (Details) -> Details): Document {
        val shown = document(document.id) ?: document
        return edit(document) { latest ->
            archive
                .update(latest) { stored -> shown.edited(stored, LocalDate.now(), change) }
                .also { updated -> replace(latest, updated) }
        }
    }

    suspend fun replace(document: Document, pdf: File, key: String): Document =
        edit(document) { latest ->
            val updated = archive.replace(latest, pdf, key)
            remember(updated, pdf)
            readings?.follow(latest, updated)
            replace(latest, updated)
            updated
        }

    suspend fun revert(document: Document, pdf: File, key: String): Document =
        edit(document) { latest ->
            val reverted = archive.revert(latest, pdf, key)
            remember(reverted, pdf)
            readings?.follow(latest, reverted)
            replace(latest, reverted)
            reverted
        }

    suspend fun earlier(document: Document): List<Document> = archive.earlier(document)

    suspend fun putBack(version: Document): Document {
        outbox.deliver(this, version.earlierOf.orEmpty())?.let { throw it }
        val current = version.earlierOf?.let { find(it) } ?: throw DocumentGoneException(version.path)
        val pdf = withContext(Dispatchers.IO) { File.createTempFile("earlier", ".pdf", app.cacheDir) }
        try {
            stored { archive.copy(version, pdf) }
            outbox.revert(library.id, current, pdf)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { pdf.delete() }
        }
        outbox.deliver(this, current.id)
        return document(current.id) ?: current
    }

    suspend fun putNext(version: Document): Document {
        val current = version.earlierOf?.let(::filed)?.takeIf { it.title == version.title }?.let(::shown)
        val title = if (current == null) version.title else app.getString(R.string.trash_earlier_title, current.title)
        val details = version.details.copy(title = title, payment = null, reminder = null)
        return update(restore(version.copy(details = details))) { details.copy(added = it.added) }
    }

    suspend fun move(document: Document, project: List<String>): Document =
        edit(document) { latest -> archive.move(latest, project).also { moved -> replace(latest, moved) } }

    suspend fun delete(document: Document): Document = remove(document).also { gone -> trashed.update { it + gone } }

    suspend fun remove(document: Document): Document {
        outbox.deliver(this, document.id)
        return edit(document) { latest ->
            archive.delete(latest).also {
                change { contents -> contents.copy(documents = contents.documents.without(latest)) }
                outbox.discard(library.id, latest.id)
            }
        }
    }

    suspend fun trash(): List<Document> {
        check()
        return archive.trash().map(::shown)
    }

    fun follow(id: String, next: String) = followers.update { it - next + (id to next) }

    suspend fun undo() =
        withContext(NonCancellable) {
            val back = mutableSetOf<Document>()
            try {
                trashed.value.forEach { document ->
                    restore(document)
                    back += document
                }
            } finally {
                trashed.update { it - back }
            }
        }

    fun forget() {
        trashed.value = emptyList()
    }

    suspend fun restore(document: Document): Document = edit {
        archive.restore(document).also { restored ->
            followers.update { it - restored.id }
            change { contents -> contents.copy(documents = contents.documents.without(restored) + restored) }
        }
    }

    suspend fun group(project: List<String>, heading: String?) = edit {
        check()
        archive.group(project, heading)
        val key = project.joinToString("/")
        change { contents ->
            val headings =
                if (heading.isNullOrBlank()) contents.headings - key else contents.headings + (key to heading)
            contents.copy(headings = headings)
        }
    }

    private suspend fun check() {
        state.value?.let { archive.check(it) }
    }

    private suspend fun <T> stored(block: suspend () -> T): T =
        try {
            block()
        } catch (e: DocumentGoneException) {
            check()
            throw e
        } catch (e: ServiceException) {
            if (e.isRejectedKey) scope.launch { refresh() }
            throw e
        }

    private suspend fun <T> edit(block: suspend () -> T): T {
        pausing.withLock {
            if (isClosed) throw IOException("${library.name} is closed")
            running.update { it + 1 }
        }
        return try {
            withContext(NonCancellable) { stored(block) }.also { if (failure.value != null) scope.launch { refresh() } }
        } catch (e: IOException) {
            if (e is DocumentGoneException || e is DocumentsMissingException) scope.launch { refresh() }
            throw e
        } finally {
            running.update { it - 1 }
        }
    }

    private suspend fun <T> edit(document: Document, block: suspend (Document) -> T): T =
        locks
            .computeIfAbsent(latest(document.id)) { Mutex() }
            .withLock {
                edit { block(document.unread().copy(id = latest(document.id))) }
            }

    private fun latest(id: String): String {
        if (state.value?.documents.orEmpty().any { it.id == id }) return id
        return generateSequence(id) { followers.value[it] }.last()
    }

    private fun List<Document>.without(document: Document): List<Document> = filterNot { it.id == document.id }

    private fun replace(old: Document, new: Document) {
        if (new.id != old.id) follow(old.id, new.id)
        change { contents -> contents.copy(documents = contents.documents.map { if (it.id == old.id) new else it }) }
    }

    private fun change(transform: (Contents) -> Contents) {
        edits.incrementAndGet()
        state.update { transform(it ?: Contents()) }
        write()
    }

    private fun publish(contents: Contents) {
        state.value = contents
        write()
    }

    @Synchronized
    private fun write() {
        writing?.cancel()
        writing =
            scope.launch(Dispatchers.IO) {
                delay(2_000)
                caching.withLock {
                    state.value.takeUnless { isClosed }?.let { keep(app, library.id, it) }
                }
            }
    }

    companion object {
        private val format = Json { ignoreUnknownKeys = true }

        private fun cache(context: Context, library: String) = File(context.filesDir, "libraries/$library.json")

        fun keep(context: Context, library: String, contents: Contents) {
            val cache = cache(context, library)
            val part = File(cache.path + ".part")
            try {
                cache.parentFile?.mkdirs()
                part.writeText(format.encodeToString(Contents.serializer(), contents))
                part.renameTo(cache)
            } catch (_: IOException) {}
        }

        fun contents(context: Context, library: String): Contents? =
            try {
                cache(context, library)
                    .takeIf { it.exists() }
                    ?.readText()
                    ?.let {
                        format.decodeFromString(Contents.serializer(), it)
                    }
            } catch (_: IOException) {
                null
            } catch (_: SerializationException) {
                null
            }
    }
}
