package net.ccbluex.documentmanager.archive

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.settings.Library

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class Shelf(context: Context, val library: Library, val archive: Archive) {
    private val scope = context.app.scope
    private val cache = File(context.filesDir, "libraries/${library.id}.json")
    private val state = MutableStateFlow(read())
    private val loading = Mutex()
    private val busy = MutableStateFlow(false)
    private val failure = MutableStateFlow<Exception?>(null)
    private val trashed = MutableStateFlow<List<Document>>(emptyList())
    private val edits = AtomicInteger()
    private val caching = Mutex()
    private var writing: Job? = null
    private var following: Job? = null

    val contents: StateFlow<Contents?> = state.asStateFlow()

    val isRefreshing: StateFlow<Boolean> = busy.asStateFlow()

    val problem: StateFlow<Exception?> = failure.asStateFlow()

    val deleted: StateFlow<List<Document>> = trashed.asStateFlow()

    val name: String
        get() = library.name

    suspend fun refresh() {
        if (!loading.tryLock()) return
        busy.value = true
        try {
            var loaded: Contents
            do {
                val start = edits.get()
                loaded = archive.load(state.value)
            } while (edits.get() != start)
            publish(loaded)
            failure.value = null
        } catch (e: IOException) {
            failure.value = e
        } catch (e: SecurityException) {
            failure.value = e
        } finally {
            busy.value = false
            loading.unlock()
        }
    }

    suspend fun read(document: Document): ByteArray = archive.read(document)

    fun uri(document: Document): Uri? = ((archive as? FolderArchive)?.files as? DocumentTree)?.open(document.path)

    suspend fun save(
        project: List<String>,
        details: Details,
        pdf: ByteArray,
        key: String = UUID.randomUUID().toString(),
    ): Document = edit {
        archive.save(project, details, pdf, key).also { saved ->
            if (saved.deleted == null) {
                change { contents -> contents.copy(documents = contents.documents.without(saved) + saved) }
            }
        }
    }

    suspend fun update(
        document: Document,
        pdf: ByteArray? = null,
        change: (Details) -> Details = { it },
    ): Document = edit { archive.update(document, pdf, change).also { updated -> replace(document, updated) } }

    suspend fun move(document: Document, project: List<String>): Document = edit {
        archive.move(document, project).also { moved -> replace(document, moved) }
    }

    suspend fun delete(document: Document): Document = edit {
        archive.delete(document).also { gone ->
            change { contents -> contents.copy(documents = contents.documents.without(document)) }
            trashed.update { it + gone }
        }
    }

    suspend fun trash(): List<Document> = archive.trash()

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
            change { contents -> contents.copy(documents = contents.documents.without(restored) + restored) }
        }
    }

    suspend fun group(project: List<String>, heading: String?) = edit {
        archive.group(project, heading)
        val key = project.joinToString("/")
        change { contents ->
            val headings =
                if (heading.isNullOrBlank()) contents.headings - key else contents.headings + (key to heading)
            contents.copy(headings = headings)
        }
    }

    suspend fun search(query: String): List<Document> = archive.search(query, state.value ?: Contents())

    private suspend fun <T> edit(block: suspend () -> T): T =
        try {
            withContext(NonCancellable) { block() }
        } catch (e: DocumentGoneException) {
            scope.launch { refresh() }
            throw e
        }

    private fun List<Document>.without(document: Document): List<Document> = filterNot { it.id == document.id }

    private fun replace(old: Document, new: Document) = change { contents ->
        contents.copy(documents = contents.documents.map { if (it.id == old.id) new else it })
    }

    private fun change(transform: (Contents) -> Contents) {
        edits.incrementAndGet()
        state.update { transform(it ?: Contents()) }
        write()
        follow()
    }

    private fun publish(contents: Contents) {
        state.value = contents
        write()
        follow()
    }

    @Synchronized
    private fun follow() {
        if (following?.isActive == true || !isWaiting()) return
        following = scope.launch {
            while (isWaiting()) {
                delay(30_000)
                refresh()
            }
        }
    }

    private fun isWaiting(): Boolean = state.value?.documents.orEmpty().any { it.progress == Progress.WAITING }

    private fun read(): Contents? =
        try {
            cache.takeIf { it.exists() }?.readText()?.let { format.decodeFromString(Contents.serializer(), it) }
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        }

    @Synchronized
    private fun write() {
        writing?.cancel()
        writing =
            scope.launch(Dispatchers.IO) {
                delay(2_000)
                caching.withLock {
                    val contents = state.value ?: return@launch
                    try {
                        cache.parentFile?.mkdirs()
                        val part = File(cache.path + ".part")
                        part.writeText(format.encodeToString(Contents.serializer(), contents))
                        part.renameTo(cache)
                    } catch (_: IOException) {}
                }
            }
    }

    private companion object {
        val format = Json { ignoreUnknownKeys = true }
    }
}
