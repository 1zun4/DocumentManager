package net.ccbluex.documentmanager.payment

import android.content.Context
import android.widget.Toast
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
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Mark
import net.ccbluex.documentmanager.archive.Notice.About
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.reaching
import net.ccbluex.documentmanager.reminder.dismiss
import net.ccbluex.documentmanager.reminder.post
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-6 */
@Serializable
data class Settlement(
    override val library: String,
    override val document: String,
    override val title: String,
    val day: Long?,
    val isCorrection: Boolean,
    val isPaid: Boolean = day != null,
) : Mark {
    val text: String
        get() = Json.encodeToString(serializer(), this)

    fun applied(stored: Details): Details =
        if (isPaid && stored.isKnownPaid && !isCorrection) {
            stored
        } else {
            stored.paid(day?.let(LocalDate::ofEpochDay)).copy(isPaid = isPaid)
        }

    override val label: Int
        get() = if (isPaid) R.string.payment_paid else R.string.home_unpaid_title

    override val work: String
        get() = "$KEY/$library/$document"

    override fun enqueue(context: Context, location: Location): Operation {
        val request =
            OneTimeWorkRequestBuilder<SettlementWorker>()
                .setInputData(workDataOf(KEY to text))
                .addTag(KEY)
                .addTag(text)
                .setConstraints(reaching(listOf(location)))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        dismiss(context, library, document, About.BILL)
        return WorkManager.getInstance(context).enqueueUniqueWork(work, ExistingWorkPolicy.REPLACE, request)
    }

    companion object {
        const val KEY = "settlement"

        fun of(shelf: Shelf, document: Document, day: LocalDate?): Settlement =
            Settlement(
                library = shelf.library.id,
                document = document.id,
                title = document.title,
                day = day?.toEpochDay(),
                isCorrection = document.details.isPaid,
            )

        fun answer(shelf: Shelf, document: Document, isPaid: Boolean): Settlement =
            of(shelf, document, day = null).copy(isPaid = isPaid)

        fun parse(text: String): Settlement = Json.decodeFromString(serializer(), text)

        fun waiting(context: Context): Flow<List<Settlement>> =
            Mark.waiting(context, KEY).map { texts -> texts.map(::parse) }
    }
}

/** @agent claude-opus-5-6 */
fun Contents.settled(settlements: List<Settlement>): Contents {
    if (settlements.isEmpty()) return this
    val waiting = settlements.associateBy { it.document }
    return copy(
        documents =
            documents.map { document ->
                waiting[document.id]?.let {
                    document.copy(details = it.applied(document.details), isDoubtful = false)
                } ?: document
            }
    )
}

/** @agent claude-opus-5-6 */
fun App.contents(shelf: Shelf): Flow<Contents?> =
    combine(shelf.contents, Settlement.waiting(this)) { contents, waiting ->
        contents?.settled(waiting.filter { it.library == shelf.library.id })
    }

/** @agent claude-opus-5-6 */
class SettlementWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val settlement = Settlement.parse(inputData.getString(Settlement.KEY) ?: return Result.failure())
        val shelf =
            applicationContext.app.shelves().firstOrNull { it.library.id == settlement.library }
                ?: return failed(settlement)
        return try {
            val document = shelf.find(settlement.document) ?: return failed(settlement)
            shelf.update(document, change = settlement::applied)
            Result.success()
        } catch (_: FileNotFoundException) {
            failed(settlement)
        } catch (e: IOException) {
            if (e is ServiceException && e.isRefused && !e.isRejectedKey) failed(settlement) else Result.retry()
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            failed(settlement)
        }
    }

    private suspend fun failed(settlement: Settlement): Result {
        val text = applicationContext.getString(R.string.payment_not_saved)
        val isShown =
            post(
                context = applicationContext,
                library = settlement.library,
                document = settlement.document,
                about = About.BILL,
                title = settlement.title,
                text = text,
            )
        if (!isShown) {
            withContext(Dispatchers.Main) { Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show() }
        }
        return Result.failure()
    }
}
