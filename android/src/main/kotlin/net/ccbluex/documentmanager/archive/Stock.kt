package net.ccbluex.documentmanager.archive

import android.content.Context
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
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.isFull
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-6 */
class Stock(private val app: App, private val shelves: suspend () -> List<Shelf>) {
    fun start() {
        app.scope.launch {
            app.shelves.collectLatest { shelves -> coroutineScope { shelves.forEach { launch { follow(it) } } } }
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun follow(shelf: Shelf) {
        if (shelf.library.location is Location.Phone) return
        shelf.changes.debounce(2.seconds).collect {
            val count = shelf.wanted().size
            val isWorking = infos(shelf.library).first().any { it.state == WorkInfo.State.RUNNING }
            if (count > 0 && !isWorking) schedule(shelf.library, ExistingWorkPolicy.REPLACE, count)
        }
    }

    private fun schedule(library: Library, policy: ExistingWorkPolicy, count: Int) {
        val constraints =
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresBatteryNotLow(true)
                .setRequiresStorageNotLow(true)
                .setRequiresCharging(library.location is Location.Paperless && count > 50)
                .build()
        val request =
            OneTimeWorkRequestBuilder<StockWorker>()
                .setInputData(workDataOf(StockWorker.LIBRARY to library.id))
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(app).enqueueUniqueWork(name(library), policy, request)
    }

    private fun name(library: Library): String = "stock/${library.id}"

    private fun infos(library: Library): Flow<List<WorkInfo>> =
        WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(name(library))

    fun waitsFor(shelf: Shelf): Flow<Constraints?> = infos(shelf.library).waitsFor()

    suspend fun work(library: String): Boolean {
        val shelf = shelves().firstOrNull { it.library.id == library } ?: return true
        val own = if (shelf.library.location is Location.Smb) app.archive(shelf.library) else null
        try {
            return work(shelf, own)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { own?.close() }
        }
    }

    private suspend fun work(shelf: Shelf, own: Archive?): Boolean {
        val end = TimeSource.Monotonic.markNow() + 8.minutes
        val library = shelf.library
        val tried = mutableSetOf<String>()
        while (true) {
            val wanted = shelf.wanted()
            val left =
                wanted
                    .filter { it.id !in tried }
                    .ifEmpty {
                        return wanted.isEmpty()
                    }
            for (next in left) {
                if (shelf.library.location != library.location) return false
                if (end.hasPassedNow()) {
                    schedule(library, ExistingWorkPolicy.APPEND_OR_REPLACE, wanted.size)
                    return true
                }
                tried += next.id
                if (!shelf.isWanted(next)) break
                val problem = fetch(next, shelf, own ?: shelf.archive)
                if (problem != null && isAboutLibrary(problem)) return false
            }
        }
    }

    private suspend fun fetch(document: Document, shelf: Shelf, from: Archive): IOException? {
        val file = withContext(Dispatchers.IO) { File.createTempFile("stock", null, app.cacheDir) }
        return try {
            shelf.fetch(document, from, file)
            null
        } catch (e: IOException) {
            e
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
    }

    private fun isAboutLibrary(e: IOException): Boolean =
        app.isFull(e) || e is ServiceException && (e.isUnanswered || e.isRejectedKey)
}

/** @agent claude-opus-5-6 */
class StockWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val library = inputData.getString(LIBRARY) ?: return Result.failure()
        return if (applicationContext.app.stock.work(library)) Result.success() else Result.retry()
    }

    companion object {
        const val LIBRARY = "library"
    }
}
