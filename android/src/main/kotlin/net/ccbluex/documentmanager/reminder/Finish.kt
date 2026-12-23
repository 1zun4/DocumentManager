package net.ccbluex.documentmanager.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Mark
import net.ccbluex.documentmanager.archive.Notice.About
import net.ccbluex.documentmanager.reaching
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-6 */
@Serializable
data class Finish(
    override val library: String,
    override val document: String,
    override val title: String,
    val day: Long?,
) : Mark {
    override val label: Int
        get() = R.string.reminder_finish

    override val work: String
        get() = "$KEY/$library/$document"

    override fun enqueue(context: Context, location: Location): Operation {
        val request =
            OneTimeWorkRequestBuilder<FinishWorker>()
                .setInputData(
                    workDataOf(
                        MainActivity.EXTRA_LIBRARY to library,
                        MainActivity.EXTRA_DOCUMENT to document,
                        FinishWorker.DAY to day,
                    )
                )
                .addTag(KEY)
                .addTag(Json.encodeToString(serializer(), this))
                .setConstraints(reaching(listOf(location)))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        return WorkManager.getInstance(context).enqueueUniqueWork(work, ExistingWorkPolicy.REPLACE, request)
    }

    companion object {
        const val KEY = "finish"

        fun waiting(context: Context): Flow<List<Finish>> =
            Mark.waiting(context, KEY).map { texts -> texts.map { Json.decodeFromString(serializer(), it) } }
    }
}

/** @agent claude-opus-5-6 */
class FinishReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val library = intent.getStringExtra(MainActivity.EXTRA_LIBRARY) ?: return
        val document = intent.getStringExtra(MainActivity.EXTRA_DOCUMENT) ?: return
        val title = intent.getStringExtra(Intent.EXTRA_TITLE).orEmpty()
        val app = context.app
        dismiss(app, library, document, About.REMINDER)
        val pending = goAsync()
        app.scope.launch {
            try {
                val known = app.settings.data.first().libraries.firstOrNull { it.id == library } ?: return@launch
                val notice =
                    app.shown.data.first()[library].orEmpty().firstOrNull {
                        it.about == About.REMINDER && it.document == document
                    }
                Finish(library, document, title, notice?.date?.toEpochDay()).enqueue(app, known.location)
            } finally {
                pending.finish()
            }
        }
    }
}

/** @agent claude-opus-5-6 */
class FinishWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val library = inputData.getString(MainActivity.EXTRA_LIBRARY)
        val id = inputData.getString(MainActivity.EXTRA_DOCUMENT).orEmpty()
        val day = inputData.keyValueMap[DAY]
        val shelf = applicationContext.app.shelves().firstOrNull { it.library.id == library }
        try {
            val document = shelf?.find(id) ?: return Result.success()
            shelf.update(document) {
                val isSame = day == null || it.reminder?.date?.toEpochDay() == day
                if (isSame) it.copy(reminder = document.noReminder) else it
            }
        } catch (e: IOException) {
            return if (e is FileNotFoundException) Result.success() else Result.retry()
        }
        return Result.success()
    }

    companion object {
        const val DAY = "day"
    }
}
