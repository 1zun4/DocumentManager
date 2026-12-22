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
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.settings.JsonSerializer

/** @agent claude-opus-5-5 */
@Serializable
data class Pending(
    val key: String,
    val library: String,
    val project: List<String>,
    val details: Details,
    val pdf: String,
    val error: String? = null,
)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class Outbox(private val context: Context) {
    private val store: DataStore<List<Pending>> =
        DataStoreFactory.create(
            serializer = JsonSerializer(emptyList(), ListSerializer(Pending.serializer())),
            corruptionHandler = ReplaceFileCorruptionHandler { emptyList() },
            produceFile = { context.dataStoreFile("outbox.json") },
        )
    private val folder = File(context.filesDir, "outbox")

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
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            file.writeBytes(pdf)
        }
        store.updateData { it + Pending(key, library, project, details, file.path, problem(cause)) }
        schedule()
    }

    suspend fun deliver(shelves: List<Shelf>): Boolean {
        var done = true
        store.data.first().forEach { pending ->
            val shelf = shelves.firstOrNull { it.library.id == pending.library }
            if (shelf == null) {
                remove(pending)
                return@forEach
            }
            try {
                val pdf = withContext(Dispatchers.IO) { File(pending.pdf).readBytes() }
                shelf.save(pending.project, pending.details, pdf, pending.key)
                remove(pending)
            } catch (e: IOException) {
                done = false
                val problem = problem(e)
                store.updateData { items -> items.map { if (it.key == pending.key) it.copy(error = problem) else it } }
            }
        }
        return done
    }

    private fun problem(e: IOException): String? {
        val isTold =
            e is FileNotFoundException ||
                e is StillWorkingException ||
                e is ServiceException && (e.isRejectedKey || e.refusal != null)
        return if (isTold) describe(context.app, e) else null
    }

    suspend fun discard(key: String) {
        store.data.first().firstOrNull { it.key == key }?.let { remove(it) }
    }

    fun schedule() {
        val request =
            OneTimeWorkRequestBuilder<OutboxWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(context).enqueueUniqueWork("outbox", ExistingWorkPolicy.REPLACE, request)
    }

    private suspend fun remove(pending: Pending) {
        withContext(Dispatchers.IO) { File(pending.pdf).delete() }
        store.updateData { items -> items.filterNot { it.key == pending.key } }
    }
}

/** @agent claude-opus-5-5 */
class OutboxWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        return if (app.outbox.deliver(app.shelves())) {
            Result.success()
        } else {
            Result.retry()
        }
    }
}
