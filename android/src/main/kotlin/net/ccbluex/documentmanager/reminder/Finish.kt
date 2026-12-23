package net.ccbluex.documentmanager.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Notice.About
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-6 */
class FinishReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val library = intent.getStringExtra(MainActivity.EXTRA_LIBRARY) ?: return
        val document = intent.getStringExtra(MainActivity.EXTRA_DOCUMENT) ?: return
        val app = context.app
        dismiss(app, library, document, About.REMINDER)
        val pending = goAsync()
        app.scope.launch {
            try {
                finish(app, library, document)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun finish(app: App, library: String, document: String) {
        val known = app.settings.data.first().libraries.firstOrNull { it.id == library } ?: return
        val date =
            app.shown.data.first()[library].orEmpty().firstOrNull {
                it.about == About.REMINDER && it.document == document
            }
        val network = if (known.location is Location.Phone) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED
        val request =
            OneTimeWorkRequestBuilder<FinishWorker>()
                .setInputData(
                    workDataOf(
                        MainActivity.EXTRA_LIBRARY to library,
                        MainActivity.EXTRA_DOCUMENT to document,
                        FinishWorker.DAY to date?.date?.toEpochDay(),
                    )
                )
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(app).enqueueUniqueWork("finish/$library/$document", ExistingWorkPolicy.REPLACE, request)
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
                if (day == null || it.reminder?.date?.toEpochDay() == day) it.copy(reminder = null) else it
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
