package net.ccbluex.documentmanager.archive

import android.content.Context
import androidx.core.net.toUri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.pdf.RecognitionUnavailableException
import net.ccbluex.documentmanager.pdf.isScanned
import net.ccbluex.documentmanager.pdf.recognize
import net.ccbluex.documentmanager.pdf.text
import net.ccbluex.documentmanager.scan.Recognizer
import net.ccbluex.documentmanager.scan.isPdf
import net.ccbluex.documentmanager.scan.upright
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-6 */
class Backlog(private val app: App, private val shelves: suspend () -> List<Shelf>) {
    private val reading = Mutex()

    fun start() {
        app.scope.launch {
            app.shelves.collectLatest { shelves -> coroutineScope { shelves.forEach { launch { follow(it) } } } }
        }
    }

    fun look() {
        app.scope.launch {
            app.shelf.value?.takeIf { it.library.location.isOnPhone || it.problem.value != null }?.refresh()
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun follow(shelf: Shelf) {
        val texts = shelf.texts ?: return
        shelf.contents.filterNotNull().debounce(2.seconds).collect { contents ->
            val hasNews = texts.follow(contents)
            when {
                texts.unread(contents).isEmpty() -> Unit
                !hasNews -> schedule(shelf.library, ExistingWorkPolicy.KEEP, isCharging = true)
                infos(shelf.library).first().none { it.state == WorkInfo.State.RUNNING } ->
                    schedule(shelf.library, ExistingWorkPolicy.REPLACE, isCharging = false)
            }
        }
    }

    private fun schedule(library: Library, policy: ExistingWorkPolicy, isCharging: Boolean) {
        val network = if (library.location.isOnPhone) NetworkType.NOT_REQUIRED else NetworkType.UNMETERED
        val constraints =
            Constraints.Builder()
                .setRequiredNetworkType(network)
                .setRequiresBatteryNotLow(true)
                .setRequiresStorageNotLow(true)
                .setRequiresCharging(isCharging)
                .build()
        val request =
            OneTimeWorkRequestBuilder<BacklogWorker>()
                .setInputData(workDataOf(BacklogWorker.LIBRARY to library.id))
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(app).enqueueUniqueWork(name(library), policy, request)
    }

    private fun name(library: Library): String = "texts/${library.id}"

    private fun infos(library: Library): Flow<List<WorkInfo>> =
        WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(name(library))

    fun waitsFor(shelf: Shelf): Flow<Constraints?> = infos(shelf.library).waitsFor()

    fun unread(shelf: Shelf): Flow<Int> {
        val texts = shelf.texts ?: return flowOf(0)
        return combine(shelf.contents.filterNotNull(), texts.changes) { contents, _ -> contents }
            .conflate()
            .transform { contents ->
                emit(texts.unread(contents).size)
                delay(1.seconds)
            }
            .distinctUntilChanged()
    }

    suspend fun work(library: String): Boolean {
        val shelf = shelf(library) ?: return true
        shelf.refresh()
        shelf.isRefreshing.first { !it }
        if (shelf.problem.value != null) return false
        shelf.contents.value?.let { shelf.texts?.follow(it) }
        val own = if (shelf.library.location is Location.Smb) app.archive(shelf.library) else null
        try {
            return Recognizer().use { Run(shelf.library, own ?: shelf.archive, it).work() }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { own?.close() }
        }
    }

    private suspend fun shelf(library: String): Shelf? = shelves().firstOrNull { it.library.id == library }

    /** @agent claude-opus-5-6 */
    private inner class Run(
        private val library: Library,
        private val archive: Archive,
        private val recognizer: Recognizer,
    ) {
        private val end = TimeSource.Monotonic.markNow() + 6.minutes

        suspend fun work(): Boolean {
            while (end.hasNotPassedNow()) {
                val shelf = shelf(library.id) ?: return true
                val texts = shelf.texts ?: return true
                val next = shelf.contents.value?.let { texts.unread(it) }?.firstOrNull() ?: return true
                if (!read(next, texts, shelf)) return false
            }
            schedule(library, ExistingWorkPolicy.APPEND_OR_REPLACE, isCharging = true)
            return true
        }

        private suspend fun read(next: Unread, texts: Texts, shelf: Shelf): Boolean {
            val file = withContext(Dispatchers.IO) { File.createTempFile("text", null, app.cacheDir) }
            try {
                val failure = fetch(next.document, file, shelf)
                if (failure != null && !isReachable()) return false
                texts.tried(next.document)
                if (failure != null) return failure.isAboutFile
                return withContext(Dispatchers.IO) { read(next, texts, file) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { file.delete() }
            }
        }

        private suspend fun fetch(document: Document, file: File, shelf: Shelf): IOException? =
            try {
                if (document.size > app.cacheDir.usableSpace / 2) throw IOException("No room for ${document.name}")
                shelf.fetch(document, archive, file)
                null
            } catch (e: IOException) {
                e
            }

        private suspend fun isReachable(): Boolean =
            try {
                shelf(library.id)?.contents?.value?.let { archive.check(it) }
                true
            } catch (_: IOException) {
                false
            }

        private suspend fun read(next: Unread, texts: Texts, file: File): Boolean =
            try {
                if (next.document.isPdf || isPdf(file)) {
                    readPdf(next, texts, file)
                } else {
                    texts.keep(next.document, reading.withLock { recognizer.read(upright(file, 3000)) })
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: RecognitionUnavailableException) {
                false
            } catch (_: VirtualMachineError) {
                false
            } catch (_: Exception) {
                texts.giveUp(next.document)
                true
            }

        private suspend fun readPdf(next: Unread, texts: Texts, file: File) {
            val isThorough = next.isScan || !library.location.isOnPhone
            val pages = reading.withLock { app.pdf.text(file) }
            val scanned = pages.indices.filter { pages[it].isScanned }
            var done = next.pages
            do {
                val left = scanned.drop(done).takeIf { isThorough }.orEmpty()
                val found = if (left.isEmpty()) emptyList() else reading.withLock { recognized(file, left) }
                done += found.size
                val text = (pages + found).joinToString("\n")
                texts.keep(next.document, text, isScan = done < scanned.size, pages = done)
                val goesOn = left.size > found.size && end.hasNotPassedNow()
                if (goesOn) texts.tried(next.document)
            } while (goesOn)
        }

        private suspend fun recognized(file: File, pages: List<Int>): List<String> =
            app.pdf.recognize(file, pages, TimeSource.Monotonic.markNow() + 1.minutes, recognizer::read)
    }
}

/** @agent claude-opus-5-6 */
fun Flow<List<WorkInfo>>.waitsFor(): Flow<Constraints?> = map { infos ->
    infos.find { it.state == WorkInfo.State.ENQUEUED }?.constraints
}
    .distinctUntilChanged()

/** @agent claude-opus-5-6 */
private val IOException.isAboutFile: Boolean
    get() = this is FileNotFoundException || this is AccessDeniedException || this is ServiceException && isRefused

/** @agent claude-opus-5-6 */
private val Location.isOnPhone: Boolean
    get() {
        val own = setOf("com.android.externalstorage.documents", "com.android.providers.downloads.documents")
        return this is Location.Phone && uri.toUri().authority in own
    }

/** @agent claude-opus-5-6 */
class BacklogWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val library = inputData.getString(LIBRARY) ?: return Result.failure()
        return if (applicationContext.app.backlog.work(library)) Result.success() else Result.retry()
    }

    companion object {
        const val LIBRARY = "library"
    }
}
