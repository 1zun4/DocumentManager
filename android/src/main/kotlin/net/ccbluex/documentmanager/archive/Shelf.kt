package net.ccbluex.documentmanager.archive

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.settings.Library

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class Shelf(context: Context, val library: Library, val archive: Archive) {
    private val cache = File(context.filesDir, "libraries/${library.id}.json")
    private val state = MutableStateFlow(read())
    private val loading = Mutex()
    private val busy = MutableStateFlow(false)
    private val failure = MutableStateFlow<Exception?>(null)
    private val trashed = MutableStateFlow<List<Document>>(emptyList())
    private val edits = AtomicInteger()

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

    fun uri(document: Document): Uri? = ((archive as? FolderArchive)?.files as? DocumentTree)?.open(document.id)

    suspend fun save(
        project: List<String>,
        details: Details,
        pdf: ByteArray,
        key: String = UUID.randomUUID().toString(),
    ): Document =
        archive.save(project, details, pdf, key).also { saved -> change { it.copy(documents = it.documents + saved) } }

    suspend fun update(
        document: Document,
        pdf: ByteArray? = null,
        change: (Details) -> Details = { it },
    ): Document = archive.update(document, pdf, change).also { updated -> replace(document, updated) }

    suspend fun move(document: Document, project: List<String>): Document =
        archive.move(document, project).also { moved -> replace(document, moved) }

    suspend fun delete(document: Document): Document =
        archive.delete(document).also { gone ->
            change { contents -> contents.copy(documents = contents.documents - document) }
            trashed.value += gone
        }

    suspend fun undo() =
        withContext(NonCancellable) {
            val back = trashed.value
            back.forEach { restore(it) }
            trashed.update { it - back.toSet() }
        }

    fun forget() {
        trashed.value = emptyList()
    }

    suspend fun restore(document: Document): Document =
        archive.restore(document).also { restored -> change { it.copy(documents = it.documents + restored) } }

    suspend fun group(project: List<String>, heading: String?) {
        archive.group(project, heading)
        val key = project.joinToString("/")
        change { contents ->
            val headings =
                if (heading.isNullOrBlank()) contents.headings - key else contents.headings + (key to heading)
            contents.copy(headings = headings)
        }
    }

    suspend fun search(query: String): List<Document> = archive.search(query, state.value ?: Contents())

    private suspend fun replace(old: Document, new: Document) = change { contents ->
        contents.copy(documents = contents.documents.map { if (it.id == old.id) new else it })
    }

    private suspend fun change(transform: (Contents) -> Contents) {
        edits.incrementAndGet()
        state.update { transform(it ?: Contents()) }
        state.value?.let { write(it) }
    }

    private suspend fun publish(contents: Contents) {
        state.value = contents
        write(contents)
    }

    private fun read(): Contents? =
        try {
            cache.takeIf { it.exists() }?.readText()?.let { format.decodeFromString(Contents.serializer(), it) }
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        }

    private suspend fun write(contents: Contents) =
        withContext(Dispatchers.IO) {
            cache.parentFile?.mkdirs()
            val part = File(cache.path + ".part")
            part.writeText(format.encodeToString(Contents.serializer(), contents))
            part.renameTo(cache)
        }

    private companion object {
        val format = Json { ignoreUnknownKeys = true }
    }
}
