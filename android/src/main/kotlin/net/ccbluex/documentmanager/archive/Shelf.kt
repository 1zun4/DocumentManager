package net.ccbluex.documentmanager.archive

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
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
    private val scope = context.app.scope
    private val cache = cache(context, library.id)
    private val copies = File(context.cacheDir, "shared")
    private val state = MutableStateFlow(contents(context, library.id))
    private val loading = Mutex()
    private val busy = MutableStateFlow(false)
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

    val contents: StateFlow<Contents?> = state.asStateFlow()

    val isRefreshing: StateFlow<Boolean> = busy.asStateFlow()

    val problem: StateFlow<Exception?> = failure.asStateFlow()

    val deleted: StateFlow<List<Document>> = trashed.asStateFlow()

    val renewed: StateFlow<Map<String, String>> = followers.asStateFlow()

    val texts: Texts? =
        if (archive is FolderArchive) Texts(File(context.filesDir, "libraries/${library.id}.texts")) else null

    val name: String
        get() = library.name

    val copied: List<String>
        get() = state.value?.documents.orEmpty().map(::folder)

    fun document(id: String, contents: Contents? = state.value): Document? =
        contents?.document(id) ?: contents?.document(latest(id))

    suspend fun find(id: String): Document? {
        document(id)?.let {
            return it
        }
        refresh()
        isRefreshing.first { !it }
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
        val known = document(id) ?: return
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

    suspend fun join() = loading.withLock { caching.withLock {} }

    suspend fun refresh() {
        if (!loading.tryLock()) return
        try {
            load { state.value }
        } finally {
            loading.unlock()
        }
    }

    suspend fun startOver() = loading.withLock { load { null } }

    private suspend fun load(known: () -> Contents?) {
        if (isClosed) return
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
            failure.value = null
            if (!isReached) {
                isReached = true
                outbox.retry { it.library == library.id && it.hold == Hold.LOGIN }
            }
        } catch (e: IOException) {
            failed(used, e)
        } catch (e: SecurityException) {
            failed(used, e)
        } finally {
            busy.value = false
        }
    }

    private fun failed(used: Archive, e: Exception) {
        if (used !== archive) return
        failure.value = e
        isReached = false
    }

    suspend fun read(document: Document): ByteArray {
        val isOnPhone = library.location is Location.Phone && !isWaiting(document)
        if (isOnPhone || document.deleted != null) return stored { archive.read(document) }
        val file = file(document)
        return withContext(Dispatchers.IO) { file.readBytes() }
    }

    suspend fun copy(document: Document, to: File) {
        if (outbox.copy(library.id, document.id, to)) return
        if (library.location is Location.Phone) return stored { archive.copy(document, to) }
        val file = file(document)
        withContext(Dispatchers.IO) { file.copyTo(to, overwrite = true) }
    }

    suspend fun file(shown: Document): File {
        val document = document(shown.id) ?: shown
        val file = cached(document)
        val isKept =
            withContext(Dispatchers.IO) {
                file.lastModified() / 1000 == document.modified / 1000 &&
                    document.size in setOf(0L, file.length()) &&
                    file.exists()
            }
        val isWaiting = isWaiting(document)
        if (isWaiting || !isKept || library.location is Location.Phone) {
            keep(file, if (isWaiting) 0 else document.modified) { part ->
                if (!outbox.copy(library.id, document.id, part)) stored { archive.copy(document, part) }
            }
        }
        return file
    }

    suspend fun isWaiting(document: Document): Boolean =
        outbox.items.first().any { it.changes(library.id, document.id) }

    suspend fun rewrite(
        document: Document,
        size: Long,
        items: List<String> = emptyList(),
        write: (File) -> Unit,
    ) = outbox.change(library.id, document, size, items, write)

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
                change { contents -> contents.copy(documents = contents.documents.without(saved) + saved) }
            }
        }
    }

    suspend fun update(document: Document, change: (Details) -> Details): Document =
        edit(document) { latest ->
            archive.update(latest, change = change).also { updated -> replace(latest, updated) }
        }

    suspend fun replace(document: Document, pdf: File, key: String): Document =
        edit(document) { latest ->
            val updated = archive.replace(latest, pdf, key)
            if (library.location !is Location.Phone) {
                try {
                    keep(cached(updated), updated.modified) { pdf.copyTo(it) }
                } catch (_: IOException) {}
            }
            replace(latest, updated)
            updated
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
        return archive.trash()
    }

    fun follow(id: String, next: String) = followers.update { it + (id to next) }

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
                edit { block(document.copy(id = latest(document.id))) }
            }

    private fun latest(id: String): String {
        if (state.value?.documents.orEmpty().any { it.id == id }) return id
        return generateSequence(id) { followers.value[it] }.last()
    }

    private fun folder(document: Document): String = "${(library.id + document.id).hashCode().toUInt()}"

    private fun cached(document: Document): File = File(copies, "${folder(document)}/${document.name}")

    private suspend fun keep(file: File, modified: Long, write: suspend (File) -> Unit) =
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val part = File(copies, "${UUID.randomUUID()}")
            try {
                write(part)
                part.setLastModified(modified)
                if (!part.renameTo(file)) throw IOException("Can't keep ${file.name}")
            } finally {
                part.delete()
            }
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
                    val contents = state.value.takeUnless { isClosed } ?: return@launch
                    try {
                        cache.parentFile?.mkdirs()
                        val part = File(cache.path + ".part")
                        part.writeText(format.encodeToString(Contents.serializer(), contents))
                        part.renameTo(cache)
                    } catch (_: IOException) {}
                }
            }
    }

    companion object {
        private val format = Json { ignoreUnknownKeys = true }

        private fun cache(context: Context, library: String) = File(context.filesDir, "libraries/$library.json")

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
