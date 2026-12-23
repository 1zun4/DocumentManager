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
import java.time.LocalDate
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
import net.ccbluex.documentmanager.payment.Invoice
import net.ccbluex.documentmanager.pdf.RecognitionUnavailableException
import net.ccbluex.documentmanager.pdf.isScanned
import net.ccbluex.documentmanager.pdf.recognize
import net.ccbluex.documentmanager.pdf.typed
import net.ccbluex.documentmanager.scan.Page
import net.ccbluex.documentmanager.scan.Recognizer
import net.ccbluex.documentmanager.scan.isPdf
import net.ccbluex.documentmanager.scan.upright
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import net.ccbluex.documentmanager.sorting.Transcript

/** @agent claude-opus-5-6 */
class Backlog(private val app: App, private val shelves: suspend () -> List<Shelf>) {
    private val reading = Mutex()

    fun start() {
        app.scope.launch {
            app.shelves.collectLatest { shelves -> coroutineScope { shelves.forEach { launch { follow(it) } } } }
        }
    }

    fun look() {
        app.scope.launch { app.shelf.value?.look() }
    }

    @OptIn(FlowPreview::class)
    private suspend fun follow(shelf: Shelf) {
        val texts = shelf.texts ?: return
        shelf.filed.filterNotNull().debounce(2.seconds).collect { contents ->
            val hasNews = texts.follow(contents)
            when {
                texts.unread(contents).isEmpty() && shelf.readings?.isDue(contents) != true -> Unit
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
        return combine(shelf.filed.filterNotNull(), texts.changes) { contents, _ -> contents }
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
        shelf.isLoading.first { !it }
        if (shelf.problem.value != null) return false
        shelf.filed.value?.let { shelf.texts?.follow(it) }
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
        private var looked = TimeSource.Monotonic.markNow()

        suspend fun work(): Boolean {
            while (end.hasNotPassedNow()) {
                val shelf = shelf(library.id)
                val texts = shelf?.texts
                val contents = shelf?.filed?.value
                if (texts == null || contents == null) return true
                val next = texts.unread(contents).firstOrNull()
                if (next == null && look(shelf, contents, isComplete = true)) return true
                if (next != null && !read(next, texts, shelf)) return false
                if (looked.elapsedNow() > 1.seconds) look(shelf, contents, isComplete = false)
            }
            schedule(library, ExistingWorkPolicy.APPEND_OR_REPLACE, isCharging = true)
            return true
        }

        private suspend fun look(shelf: Shelf, contents: Contents, isComplete: Boolean): Boolean {
            val isDone = shelf.readings?.look(contents, LocalDate.now(), isComplete, end) ?: true
            looked = TimeSource.Monotonic.markNow()
            return isDone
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
                shelf(library.id)?.filed?.value?.let { archive.check(it) }
                true
            } catch (_: IOException) {
                false
            }

        private suspend fun read(next: Unread, texts: Texts, file: File): Boolean =
            try {
                if (next.document.isPdf || isPdf(file)) {
                    readPdf(next, texts, file)
                } else {
                    val page = reading.withLock { recognizer.read(upright(file, 3000)) }
                    texts.keep(next.document, page.text, letter = Transcript(page.layout, page.code))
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
            val typed = reading.withLock { app.pdf.typed(file) }
            val pages = typed.pages.toMutableList()
            val scanned = pages.indices.filter { pages[it].text.isScanned }.let { if (next.isKnown) it.take(3) else it }
            var done = if (next.isKnown) 0 else next.pages
            do {
                val left = scanned.drop(done).takeIf { isThorough }.orEmpty()
                val found = if (left.isEmpty()) emptyList() else reading.withLock { recognized(file, left) }
                left.zip(found).forEach { (index, page) -> page?.let { pages[index] = it } }
                done += found.size
                texts.keep(
                    document = next.document,
                    text =
                        if (next.isKnown) "" else (typed.pages + found.filterNotNull()).joinToString("\n") { it.text },
                    isScan = done < scanned.size,
                    pages = maxOf(done, next.pages),
                    letter = letter(file, pages, typed.invoice).takeIf { pages.any { !it.text.isScanned } },
                )
                val goesOn = left.size > found.size && end.hasNotPassedNow()
                if (goesOn) texts.tried(next.document)
            } while (goesOn)
        }

        private suspend fun letter(file: File, pages: List<Page>, invoice: Invoice?): Transcript {
            val text = pages.joinToString("\n") { it.layout }
            val letter = Transcript(text, pages.firstNotNullOfOrNull { it.code }, invoice)
            if (!letter.mayHoldCode(LocalDate.now())) return letter
            val bills = pages.indices.filter { "IBAN" in pages[it].text.uppercase() }.take(3)
            val until = TimeSource.Monotonic.markNow() + 10.seconds
            val codes = reading.withLock { app.pdf.recognize(file, bills, until, recognizer::code) }
            return letter.copy(code = codes.firstNotNullOfOrNull { it })
        }

        private suspend fun recognized(file: File, pages: List<Int>): List<Page?> =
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
val Location.isOnPhone: Boolean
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
