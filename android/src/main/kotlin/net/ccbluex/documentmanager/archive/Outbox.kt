package net.ccbluex.documentmanager.archive

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.settings.JsonSerializer
import net.ccbluex.documentmanager.settings.Location

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
data class Pending(
    val key: String,
    val library: String,
    val project: List<String>,
    val details: Details,
    val pdf: String,
    val error: String? = null,
    val change: Change? = null,
)

/** @agent claude-opus-5-6 */
@Serializable data class Change(val document: String, val size: Long, val isTried: Boolean = false)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class Outbox(private val app: App, name: String = "outbox", private val shelves: suspend () -> List<Shelf>) {
    private val store: DataStore<List<Pending>> =
        DataStoreFactory.create(
            serializer = JsonSerializer(emptyList(), ListSerializer(Pending.serializer())),
            corruptionHandler = ReplaceFileCorruptionHandler { emptyList() },
            produceFile = { app.dataStoreFile("$name.json") },
        )
    private val folder = File(app.filesDir, name)
    private val files = Mutex()
    private val delivering = Mutex()
    private var next: Job? = null
    private var uploading: String? = null

    val items: Flow<List<Pending>> = store.data

    suspend fun add(
        library: String,
        project: List<String>,
        details: Details,
        pdf: ByteArray,
        key: String,
        cause: IOException,
    ) {
        val file = File(folder, "$key.pdf")
        fill(file) { it.writeBytes(pdf) }
        store.updateData { it + Pending(key, library, project, details, file.path, problem(cause)) }
        schedule()
    }

    suspend fun change(library: String, document: Document, size: Long, write: (File) -> Unit) =
        withContext(NonCancellable) {
            val file = File(folder, "${UUID.randomUUID()}.pdf")
            fill(file, write)
            files.withLock {
                val earlier = store.data.first().firstOrNull { it.changes(library, document.id) }
                if (earlier != null && File(earlier.pdf).length() != size) {
                    file.delete()
                    throw DocumentChangedException(document.path)
                }
                val changed =
                    earlier?.copy(pdf = file.path)
                        ?: Pending(
                            key = UUID.randomUUID().toString(),
                            library = library,
                            project = document.project,
                            details = document.details.copy(title = document.title),
                            pdf = file.path,
                            change = Change(document.id, size),
                        )
                store.updateData { items -> items.filterNot { it.key == changed.key } + changed }
                earlier?.pdf?.takeIf { it != uploading }?.let { File(it).delete() }
            }
            deliverSoon()
        }

    suspend fun copy(library: String, document: String, to: File): Boolean = files.withLock {
        val file = store.data.first().firstOrNull { it.changes(library, document) }?.let { File(it.pdf) }
        withContext(Dispatchers.IO) {
            if (file?.exists() != true) return@withContext false
            file.copyTo(to, overwrite = true)
            true
        }
    }

    @Synchronized
    fun deliverSoon() {
        next?.cancel()
        next =
            app.scope.launch {
                schedule()
                delay(2.seconds)
                deliver()
            }
    }

    suspend fun deliver(): Boolean = delivering.withLock {
        val shelves = shelves()
        val delivered =
            store.data.first().map { pending ->
                deliver(pending.key, shelves.firstOrNull { it.library.id == pending.library })
            }
        delivered.all { it }
    }

    suspend fun deliver(shelf: Shelf, document: String) {
        val pending = store.data.first().firstOrNull { it.changes(shelf.library.id, document) } ?: return
        delivering.withLock { deliver(pending.key, shelf) }
    }

    suspend fun discard(key: String) {
        store.data.first().firstOrNull { it.key == key }?.let { remove(it) }
    }

    suspend fun discard(library: String, document: String) {
        store.data.first().firstOrNull { it.changes(library, document) }?.let { remove(it) }
    }

    suspend fun schedule() {
        val waiting = store.data.first().map { it.library }
        val phones = app.settings.data.first().libraries.filter { it.location is Location.Phone }.map { it.id }
        val network = if (waiting.any { it in phones }) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED
        val request =
            OneTimeWorkRequestBuilder<OutboxWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .setInitialDelay(10, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(app).enqueueUniqueWork("outbox", ExistingWorkPolicy.REPLACE, request)
    }

    private suspend fun fill(file: File, write: (File) -> Unit) =
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            val part = File("${file.path}.part")
            try {
                write(part)
                if (!part.renameTo(file)) throw IOException("Can't keep ${file.name}")
            } finally {
                part.delete()
            }
        }

    private suspend fun deliver(key: String, shelf: Shelf?): Boolean =
        withContext(NonCancellable) {
            val pending = taken(key) ?: return@withContext true
            if (shelf == null) {
                val isKnown = app.settings.data.first().libraries.any { it.id == pending.library }
                if (isKnown) failed(pending, app.getString(R.string.library_lost)) else discard(key)
                return@withContext true
            }
            try {
                val change = pending.change
                val pdf = File(pending.pdf)
                val saved =
                    if (change == null) {
                        shelf.save(pending.project, pending.details, pdf.whole(), pending.key)
                    } else {
                        shelf.apply(change, pending, pdf)
                    }
                finish(pending, Change(saved.id, pdf.length()))
                true
            } catch (e: IOException) {
                failed(pending, problem(e, shelf.library.location is Location.Phone))
                e is TooLargeException
            }
        }

    private fun problem(e: IOException, isOnPhone: Boolean = false): String? {
        val isTold =
            isOnPhone ||
                e is FileNotFoundException ||
                e is TooLargeException ||
                e is StillWorkingException ||
                e is ServiceException && (e.isRejectedKey || e.refusal != null)
        return if (isTold) describe(app, e) else null
    }

    private suspend fun taken(key: String): Pending? = files.withLock {
        store.data.first().firstOrNull { it.key == key }.also { uploading = it?.pdf }
    }

    private suspend fun Shelf.apply(change: Change, pending: Pending, pdf: File): Document {
        val document = find(change.document)
        val key = UUID.nameUUIDFromBytes(pending.pdf.encodeToByteArray()).toString()
        try {
            if (document != null) return replace(document.copy(size = change.size), pdf)
        } catch (_: DocumentChangedException) {
            check(change.document)
            val title = app.getString(R.string.document_my_version, pending.details.title)
            val mine = pending.details.copy(title = title, payment = null, reminder = null, added = null)
            return save(pending.project, mine, pdf.whole(), key).also {
                app.tell(app.getString(R.string.document_changed, pending.details.title))
            }
        } catch (_: DocumentGoneException) {}
        return save(pending.project, pending.details.copy(added = null), pdf.whole(), key).also {
            follow(change.document, it.id)
            app.tell(app.getString(R.string.document_saved_again, pending.details.title))
        }
    }

    private suspend fun finish(pending: Pending, next: Change) = files.withLock {
        store.updateData { items ->
            items.mapNotNull { item ->
                when {
                    item.key != pending.key -> item
                    item.pdf == pending.pdf -> null
                    else -> item.copy(change = next, error = null)
                }
            }
        }
        release(pending)
    }

    private suspend fun failed(pending: Pending, problem: String?) = files.withLock {
        val items = store.updateData { items ->
            items.map { item ->
                val change = item.change?.copy(isTried = true)
                if (item.key == pending.key) item.copy(error = problem, change = change) else item
            }
        }
        if (items.any { it.pdf == pending.pdf }) uploading = null else release(pending)
    }

    private suspend fun release(pending: Pending) {
        uploading = null
        withContext(Dispatchers.IO) { File(pending.pdf).delete() }
    }

    private suspend fun remove(pending: Pending) = files.withLock {
        store.updateData { items -> items.filterNot { it.key == pending.key } }
        withContext(Dispatchers.IO) { File(pending.pdf).delete() }
    }
}

/** @agent claude-opus-5-6 */
fun Pending.changes(library: String, document: String): Boolean =
    this.library == library && change?.document == document

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class OutboxWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if (applicationContext.app.outbox.deliver()) Result.success() else Result.retry()
}
