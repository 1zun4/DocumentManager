package net.ccbluex.documentmanager.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.getSystemService
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.formatted

/** @agent claude-opus-5-5 */
class ReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val lead = app.settings.data.first().reminderDays.toLong()
        val today = LocalDate.now()
        val seen = applicationContext.getSharedPreferences("reminders", Context.MODE_PRIVATE)
        app.shelves().forEach { shelf ->
            shelf.contents.value?.documents.orEmpty().forEach { document ->
                val payment = document.details.payment?.due?.takeIf { document.isUnpaid }
                val reminder = document.details.reminder?.date
                listOfNotNull(payment?.let { it to lead }, reminder?.let { it to 0L }).forEach { (date, ahead) ->
                    val key = "${shelf.library.id}/${document.id}/$date"
                    if (ChronoUnit.DAYS.between(today, date) in -7..ahead && !seen.contains(key)) {
                        notify(applicationContext, shelf, document, date, isPayment = date == payment)
                        seen.edit { putString(key, "$today") }
                    }
                }
            }
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(12, TimeUnit.HOURS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("reminders", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** @agent claude-opus-5-5 */
private fun notify(context: Context, shelf: Shelf, document: Document, date: LocalDate, isPayment: Boolean) {
    val granted =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
    val manager = context.getSystemService<NotificationManager>() ?: return
    if (!granted) return
    manager.createNotificationChannel(
        NotificationChannel(
            CHANNEL,
            context.getString(R.string.reminder_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
    )
    val id = "${shelf.library.id}/${document.id}".hashCode()
    val open =
        Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_LIBRARY, shelf.library.id)
            .putExtra(MainActivity.EXTRA_DOCUMENT, document.id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val builder =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title(context, document, isPayment))
            .setContentText(text(context, document, date, isPayment))
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    id,
                    open,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
    if (document.isUnpaid) {
        val paid =
            Intent(context, PaidReceiver::class.java)
                .putExtra(MainActivity.EXTRA_LIBRARY, shelf.library.id)
                .putExtra(MainActivity.EXTRA_DOCUMENT, document.id)
                .putExtra(NOTIFICATION, id)
        builder.addAction(
            0,
            context.getString(R.string.payment_mark_paid),
            PendingIntent.getBroadcast(
                context,
                id,
                paid,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
    }
    manager.notify(id, builder.build())
}

/** @agent claude-opus-5-5 */
private fun title(context: Context, document: Document, isPayment: Boolean): String {
    val payment = document.details.payment
    return if (isPayment && payment != null) {
        context.getString(R.string.payment_notification_title, payment.recipient.ifBlank { document.title })
    } else {
        document.title
    }
}

/** @agent claude-opus-5-5 */
private fun text(context: Context, document: Document, date: LocalDate, isPayment: Boolean): String {
    val days = ChronoUnit.DAYS.between(LocalDate.now(), date).toInt()
    val resources = context.resources
    val time =
        when {
            isPayment && days < 0 -> resources.getQuantityString(R.plurals.due_overdue, -days, -days)
            isPayment && days == 0 -> context.getString(R.string.due_today)
            isPayment && days == 1 -> context.getString(R.string.due_tomorrow)
            isPayment -> context.getString(R.string.payment_due, date.formatted())
            days < 0 -> resources.getQuantityString(R.plurals.date_ago, -days, -days)
            days == 0 -> context.getString(R.string.date_today)
            days == 1 -> context.getString(R.string.date_tomorrow)
            else -> resources.getQuantityString(R.plurals.date_days, days, days)
        }
    return listOfNotNull(
            document.details.payment?.amount?.takeIf { isPayment }?.formatted(),
            document.details.reminder?.note?.ifBlank { null }.takeUnless { isPayment },
            time,
        )
        .joinToString(" · ")
}

/** @agent claude-opus-5-5 */
class PaidReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val library = intent.getStringExtra(MainActivity.EXTRA_LIBRARY) ?: return
        val id = intent.getStringExtra(MainActivity.EXTRA_DOCUMENT) ?: return
        val app = context.app
        val pending = goAsync()
        app.scope.launch {
            try {
                val shelf = app.shelves().firstOrNull { it.library.id == library } ?: return@launch
                val document = shelf.contents.value?.document(id) ?: return@launch
                shelf.update(document, document.details.copy(isPaid = true))
                context.getSystemService<NotificationManager>()?.cancel(intent.getIntExtra(NOTIFICATION, 0))
            } catch (_: IOException) {} finally {
                pending.finish()
            }
        }
    }
}

private const val CHANNEL = "reminders"
private const val NOTIFICATION = "notification"

/** @agent claude-opus-5-5 */
@Composable
fun rememberNotificationPermission(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED) {
                launcher.launch(permission)
            }
        }
    }
}
