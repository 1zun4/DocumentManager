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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.fill
import net.ccbluex.documentmanager.isFull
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
    val pdf: String = "",
    val error: String? = null,
    val hold: Hold? = null,
    val change: Change? = null,
    val scans: Scans? = null,
    val wasSent: Boolean = false,
    val items: List<String> = emptyList(),
)

/** @agent claude-opus-5-6 */
@Serializable data class Change(val document: String, val size: Long, val isUndo: Boolean = false)

/** @agent claude-opus-5-6 */
class Basis(val size: Long, val write: (File) -> Unit) {
    constructor(file: File) : this(file.length(), { file.copyTo(it, overwrite = true) })

    constructor(pdf: ByteArray) : this(pdf.size.toLong(), { it.writeBytes(pdf) })
}

/** @agent claude-opus-5-6 */
@Serializable
data class Before(
    val library: String,
    val document: String,
    val pdf: String,
    val change: String,
    val size: Long,
    val waiting: Change?,
    val since: Long,
)

/** @agent claude-opus-5-6 */
@Serializable data class Scans(val library: String, val documents: List<String>)

/** @agent claude-opus-5-6 */
@Serializable
enum class Hold {
    CONNECTION,
    SERVER,
    LOGIN,
    REFUSED,
}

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
    private val undo: DataStore<Before?> =
        DataStoreFactory.create(
            serializer = JsonSerializer(null, Before.serializer().nullable),
            corruptionHandler = ReplaceFileCorruptionHandler { null },
            produceFile = { app.dataStoreFile("$name-before.json") },
        )
    private val earlier = File(app.filesDir, "$name-before")
    private val files = Mutex()
    private val delivering = Mutex()
    private val arrived = MutableStateFlow<List<Pair<Shelf, Document>>>(emptyList())
    private var next: Job? = null
    private var uploading: String? = null
    private val unrecorded = app.scope.async(Dispatchers.IO) { tidy() }
    private val recovery = app.scope.async(Dispatchers.IO) { recover(unrecorded.await()) }

    val items: Flow<List<Pending>> = store.data

    val before: Flow<Before?> = undo.data

    val saved: StateFlow<List<Pair<Shelf, Document>>> = arrived.asStateFlow()

    fun announce(shelf: Shelf, document: Document) = arrived.update { it + (shelf to document) }

    fun forget(saved: List<Pair<Shelf, Document>>) = arrived.update { it - saved.toSet() }

    suspend fun add(pending: Pending, write: (File) -> Unit) =
        withContext(NonCancellable) {
            val file = keep(pending.key, write)
            files.withLock { put(pending.copy(pdf = file.path)) }
            deliverSoon()
        }

    suspend fun change(
        library: String,
        document: Document,
        basis: Basis,
        items: List<String> = emptyList(),
        canUndo: Boolean = true,
        write: (File) -> Unit,
    ) =
        withContext(NonCancellable) {
            files.withLock {
                val waiting = store.data.first().firstOrNull { it.changes(library, document.id) }
                if (waiting != null && File(waiting.pdf).length() != basis.size) {
                    throw DocumentChangedException(document.path)
                }
                val change = waiting ?: pending(library, document, basis.size, items.firstOrNull())
                val pdf = keep(change.key, write)
                put(change.with(pdf, isUndo = false).copy(items = change.items + items))
                forget { true }
                if (canUndo) remember(library, document, basis, pdf, waiting?.change)
            }
            deliverSoon()
        }

    suspend fun undo(before: Before) {
        val document = shelves().firstOrNull { it.library.id == before.library }?.find(before.document)
        withContext(NonCancellable) {
            files.withLock {
                if (document == null) return@withLock
                val last = undo.data.first()?.takeIf { it.pdf == before.pdf } ?: return@withLock
                val waiting = store.data.first().firstOrNull { it.changes(last.library, last.document) }
                val isUnsent = waiting != null && waiting.pdf != uploading && File(waiting.pdf).name == last.change
                if (isUnsent && last.waiting == null) {
                    drop(waiting)
                } else {
                    val change = waiting ?: pending(last.library, document, last.size)
                    val pdf = keep(change.key) { File(earlier, last.pdf).copyTo(it) }
                    put(change.with(pdf, isUndo = !isUnsent || last.waiting?.isUndo == true))
                }
                forget { true }
            }
            deliverSoon()
        }
    }

    suspend fun revert(library: String, document: Document, pdf: File) =
        withContext(NonCancellable) {
            files.withLock {
                val change = pending(library, document, document.size)
                put(change.with(keep(change.key) { pdf.copyTo(it) }, isUndo = true))
                forget { true }
            }
            deliverSoon()
        }

    suspend fun forget(before: Before) = files.withLock { forget { it.pdf == before.pdf } }

    suspend fun forget(library: String) = files.withLock { forget { it.library == library } }

    private suspend fun forget(isMeant: (Before) -> Boolean) {
        if (undo.data.first()?.let(isMeant) != true) return
        undo.updateData { null }
        withContext(Dispatchers.IO) { earlier.listFiles().orEmpty().forEach { it.delete() } }
    }

    private suspend fun remember(
        library: String,
        document: Document,
        basis: Basis,
        change: File,
        waiting: Change?,
    ) {
        val file = File(earlier, "${UUID.randomUUID()}.pdf")
        val before =
            Before(
                library = library,
                document = document.id,
                pdf = file.name,
                change = change.name,
                size = change.length(),
                waiting = waiting,
                since = System.currentTimeMillis(),
            )
        try {
            withContext(Dispatchers.IO) {
                earlier.mkdirs()
                file.fill(basis.write)
            }
            undo.updateData { before }
        } catch (_: IOException) {
            file.delete()
        }
    }

    private fun pending(library: String, document: Document, size: Long, key: String? = null) =
        Pending(
            key = key ?: UUID.randomUUID().toString(),
            library = library,
            project = document.project,
            details = document.details.copy(title = document.title),
            change = Change(document.id, size),
        )

    private fun Pending.with(pdf: File, isUndo: Boolean): Pending =
        copy(pdf = pdf.path, hold = null, error = null, change = change?.copy(isUndo = isUndo))

    suspend fun keys(): Set<String> {
        unrecorded.await()
        return store.data.first().flatMap { it.items + it.key }.toSet()
    }

    suspend fun copy(library: String, document: String, to: File): Boolean = files.withLock {
        val file = store.data.first().firstOrNull { it.changes(library, document) }?.let { File(it.pdf) }
        withContext(Dispatchers.IO) {
            if (file?.exists() != true) return@withContext false
            file.copyTo(to, overwrite = true)
            true
        }
    }

    suspend fun retry(key: String) = retry { it.key == key }

    suspend fun retry(isMeant: (Pending) -> Boolean) {
        if (store.data.first().none(isMeant)) return
        store.updateData { items -> items.map { if (isMeant(it)) it.copy(hold = null, error = null) else it } }
        deliverNow()
    }

    suspend fun move(keys: Set<String>, library: String) {
        files.withLock { forget { true } }
        store.updateData { items ->
            items.map { item ->
                if (item.key !in keys) return@map item
                val details = if (item.change == null) item.details else item.details.copy(added = null)
                item.copy(library = library, details = details, error = null, hold = null, change = null)
            }
        }
        deliverNow()
    }

    suspend fun handBack(key: String, take: (Pending) -> Unit): Boolean = files.withLock {
        val pending = store.data.first().firstOrNull { it.key == key && it.pdf != uploading } ?: return false
        take(pending)
        if (!File(pending.pdf).exists()) store.updateData { items -> items.filterNot { it.key == key } }
        true
    }

    fun deliverNow(): Job = deliverIn(Duration.ZERO)

    fun deliverSoon(): Job = deliverIn(2.seconds)

    @Synchronized
    private fun deliverIn(wait: Duration): Job {
        next?.cancel()
        return app.scope
            .launch {
                schedule()
                delay(wait)
                deliver()
            }
            .also { next = it }
    }

    suspend fun watch() =
        items
            .map { items -> items.any { it.hold == Hold.SERVER } }
            .distinctUntilChanged()
            .collectLatest { isWorking ->
                while (isWorking) {
                    delay(3.seconds)
                    deliver { it.hold == Hold.SERVER }
                }
            }

    suspend fun deliver(isDue: (Pending) -> Boolean = { !it.needsUser }): Boolean {
        recovery.await()
        val open = shelves().associateBy { it.library.id }
        val done = mutableListOf<Scans>()
        val saved = mutableListOf<Pair<Shelf, Document>>()
        try {
            delivering.withLock {
                val closed = mutableMapOf<String, IOException>()
                store.data.first().filter(isDue).forEach { pending ->
                    val shelf = open[pending.library] ?: return@forEach
                    val reason = closed[pending.library]
                    if (reason != null) return@forEach failed(pending, reason, shelf)
                    deliver(pending.key, shelf, done, saved)
                        ?.takeIf { it.isAboutLibrary }
                        ?.let { closed[pending.library] = it }
                }
            }
        } finally {
            arrived.update { it + saved }
            withContext(NonCancellable) { done.forEach { scans -> open[scans.library]?.let { clear(it, scans) } } }
        }
        return store.data.first().none { !it.needsUser && it.library in open }
    }

    suspend fun deliver(shelf: Shelf, document: String): IOException? {
        val pending = store.data.first().firstOrNull { it.changes(shelf.library.id, document) } ?: return null
        return delivering.withLock { deliver(pending.key, shelf, mutableListOf(), mutableListOf()) }
    }

    suspend fun discard(key: String) {
        store.data.first().firstOrNull { it.key == key }?.let { remove(it) }
    }

    suspend fun discard(library: String, document: String) {
        store.data.first().firstOrNull { it.changes(library, document) }?.let { remove(it) }
        files.withLock { forget { it.library == library && it.document == document } }
    }

    private suspend fun schedule() {
        val open = shelves().associate { it.library.id to it.library.location }
        val due = store.data.first().filter { !it.needsUser && it.library in open }
        if (due.isEmpty()) return
        val isOnPhone = due.any { open[it.library] is Location.Phone }
        val network = if (isOnPhone) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED
        val request =
            OneTimeWorkRequestBuilder<OutboxWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .setInitialDelay(10, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(app).enqueueUniqueWork("outbox", ExistingWorkPolicy.REPLACE, request)
    }

    private suspend fun tidy(): List<File> {
        tidyUndo()
        folder.mkdirs()
        val (parts, pdfs) = folder.listFiles().orEmpty().partition { it.extension == "part" }
        parts.forEach { it.delete() }
        return try {
            val kept = store.updateData { items ->
                items.map { it.copy(pdf = File(folder, File(it.pdf).name).path) }.filter { File(it.pdf) in pdfs }
            }
            pdfs - kept.map { File(it.pdf) }.toSet()
        } catch (_: IOException) {
            emptyList()
        }
    }

    private suspend fun tidyUndo() {
        val yesterday = System.currentTimeMillis() - 24 * 60 * 60 * 1000
        try {
            val before = undo.updateData { it?.takeIf { before -> before.since > yesterday } }
            earlier.listFiles().orEmpty().filter { it.name != before?.pdf }.forEach { it.delete() }
        } catch (_: IOException) {}
    }

    private suspend fun recover(pdfs: List<File>) {
        val open = app.reviews.items().map { it.key }
        try {
            files.withLock {
                store.updateData { items ->
                    val (known, lost) =
                        pdfs.partition { file -> key(file) in open || items.any { it.key == key(file) } }
                    known.forEach { it.delete() }
                    items + lost.map { Pending(key = key(it), "", emptyList(), Details(), pdf = it.path) }
                }
            }
        } catch (_: IOException) {}
    }

    private fun key(file: File): String = file.name.substringBefore('.')

    private suspend fun keep(key: String, write: (File) -> Unit): File {
        unrecorded.await()
        val file = File(folder, "$key.${UUID.randomUUID()}.pdf")
        withContext(Dispatchers.IO) { file.fill(write) }
        return file
    }

    private suspend fun put(pending: Pending) {
        val earlier = store.data.first().firstOrNull { it.key == pending.key }
        store.updateData { items -> items.filterNot { it.key == pending.key } + pending }
        earlier?.pdf?.takeIf { it != uploading }?.let { File(it).delete() }
    }

    private suspend fun deliver(
        key: String,
        shelf: Shelf,
        done: MutableList<Scans>,
        saved: MutableList<Pair<Shelf, Document>>,
    ): IOException? =
        withContext(NonCancellable) {
            val pending = taken(key) ?: return@withContext null
            try {
                val change = pending.change
                val pdf = File(pending.pdf)
                val stored = if (change == null) shelf.store(pending, pdf) else shelf.apply(change, pending, pdf)
                finish(pending, Change(stored.id, pdf.length()))?.let { done += it }
                if (change == null && stored.deleted == null) saved += shelf to stored
                null
            } catch (e: IOException) {
                failed(pending, e, shelf)
                e
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                failed(pending, Hold.REFUSED, app.getString(R.string.refused))
                null
            }
        }

    private val IOException.isAboutLibrary: Boolean
        get() = this is ServiceException && (isRejectedKey || status == null && hold(this) == Hold.CONNECTION)

    private fun hold(e: IOException): Hold =
        when {
            e is StillWorkingException -> Hold.SERVER
            e is ServiceException && e.isRejectedKey -> Hold.LOGIN
            e is TooLargeException || e is ServiceException && e.refusal != null -> Hold.REFUSED
            else -> Hold.CONNECTION
        }

    private fun problem(e: IOException, isOnPhone: Boolean): String? =
        when {
            hold(e) == Hold.LOGIN -> app.getString(R.string.home_waiting_login)
            hold(e) != Hold.CONNECTION || e is FileNotFoundException || app.isFull(e) -> describe(app, e)
            isOnPhone -> app.getString(R.string.home_waiting_folder)
            else -> null
        }

    private suspend fun taken(key: String): Pending? = files.withLock {
        store.data.first().firstOrNull { it.key == key }.also { uploading = it?.pdf }
    }

    private suspend fun Shelf.store(pending: Pending, pdf: File): Document {
        val saved = save(pending.project, pending.details, pdf, pending.key)
        if (!pending.wasSent || saved.deleted != null) return saved
        val updated = update(saved) { stored -> pending.details.copy(added = stored.added) }
        return if (updated.project == pending.project) updated else move(updated, pending.project)
    }

    private suspend fun Shelf.apply(change: Change, pending: Pending, pdf: File): Document {
        val document = find(change.document) ?: Document(change.document, "", pending.project, pending.details)
        val key = UUID.nameUUIDFromBytes(pending.pdf.encodeToByteArray()).toString()
        val changed = document.copy(size = change.size)
        try {
            return if (change.isUndo) revert(changed, pdf, key) else replace(changed, pdf, key)
        } catch (_: DocumentChangedException) {
            check(change.document)
            files.withLock { forget { it.library == library.id && it.document == change.document } }
            val title = app.getString(R.string.document_my_version, pending.details.title)
            val mine = pending.details.copy(title = title, payment = null, reminder = null, added = null)
            return save(pending.project, mine, pdf, key).also {
                app.tell(app.getString(R.string.document_changed, pending.details.title))
            }
        } catch (_: DocumentGoneException) {
            return save(pending.project, pending.details.copy(added = null), pdf, key).also {
                follow(change.document, it.id)
                app.tell(app.getString(R.string.document_saved_again, pending.details.title))
            }
        }
    }

    private suspend fun finish(pending: Pending, next: Change): Scans? = files.withLock {
        release(pending)
        undo.updateData { before ->
            val isMoved = before != null && pending.changes(before.library, before.document)
            if (isMoved) before.copy(document = next.document) else before
        }
        val left = store.updateData { items ->
            items.mapNotNull { item ->
                when {
                    item.key != pending.key -> item
                    item.pdf == pending.pdf -> null
                    item.change == null -> item.copy(wasSent = true)
                    else -> item.copy(change = next.copy(isUndo = item.change.isUndo), error = null, hold = null)
                }
            }
        }
        pending.scans?.takeIf { scans -> left.none { it.scans == scans } && !app.reviews.holds(scans) }
    }

    private suspend fun clear(shelf: Shelf, scans: Scans) =
        scans.documents.forEach { id ->
            try {
                shelf.document(id)?.let { shelf.remove(it) }
            } catch (_: IOException) {}
        }

    private suspend fun failed(pending: Pending, e: IOException, shelf: Shelf) =
        failed(pending, hold(e), problem(e, shelf.library.location is Location.Phone))

    private suspend fun failed(pending: Pending, hold: Hold, problem: String?) = files.withLock {
        val items = store.updateData { items ->
            items.map {
                if (it.key == pending.key && it.pdf == pending.pdf) it.copy(error = problem, hold = hold) else it
            }
        }
        if (items.any { it.pdf == pending.pdf }) uploading = null else release(pending)
    }

    private suspend fun release(pending: Pending) {
        uploading = null
        withContext(Dispatchers.IO) { File(pending.pdf).delete() }
    }

    private suspend fun remove(pending: Pending) = files.withLock {
        drop(pending)
        forget { pending.changes(it.library, it.document) }
    }

    private suspend fun drop(pending: Pending) {
        withContext(Dispatchers.IO) { File(pending.pdf).delete() }
        store.updateData { items -> items.filterNot { it.key == pending.key } }
    }
}

/** @agent claude-opus-5-6 */
val Pending.isHeld: Boolean
    get() = hold != null && hold != Hold.SERVER

/** @agent claude-opus-5-6 */
val Pending.needsUser: Boolean
    get() = hold == Hold.LOGIN || hold == Hold.REFUSED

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
