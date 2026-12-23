package net.ccbluex.documentmanager.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Notice
import net.ccbluex.documentmanager.archive.Notice.About
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.archive.follow
import net.ccbluex.documentmanager.archive.notices
import net.ccbluex.documentmanager.archive.replace
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.payment.Settlement
import net.ccbluex.documentmanager.payment.contents
import net.ccbluex.documentmanager.settings.JsonSerializer
import net.ccbluex.documentmanager.total

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class ReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val settings = app.settings.data.first()
        val shelves = app.shelves()
        coroutineScope { shelves.forEach { launch { refresh(it) } } }
        applicationContext.deleteSharedPreferences("reminders")
        val libraries = settings.libraries.map { it.id }
        app.shown.updateData { shown -> shown.filterKeys { it in libraries } }
        shelves.forEach { shelf ->
            val contents = app.contents(shelf).first() ?: return@forEach
            val library = shelf.library.id
            val today = LocalDate.now()
            dismissPaid(applicationContext, library, contents)
            val known = contents.follow(app.shown.data.first()[library].orEmpty(), today)
            val shown =
                contents
                    .notices(today, settings.reminderDays, known)
                    .filter { show(applicationContext, library, contents, it) }
                    .fold(known) { all, notice -> all.replace(notice) }
            app.shown.updateData { it + (library to shown) }
        }
        return Result.success()
    }

    private suspend fun refresh(shelf: Shelf) {
        try {
            withTimeoutOrNull(2.minutes) { shelf.refresh() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {}
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(12, TimeUnit.HOURS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("reminders", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** @agent claude-opus-5-6 */
fun shownStore(context: Context): DataStore<Map<String, List<Notice>>> =
    DataStoreFactory.create(
        serializer =
            JsonSerializer(emptyMap(), MapSerializer(String.serializer(), ListSerializer(Notice.serializer()))),
        corruptionHandler = ReplaceFileCorruptionHandler { emptyMap() },
        produceFile = { context.dataStoreFile("reminders.json") },
    )

/** @agent claude-opus-5-6 */
private fun show(context: Context, library: String, contents: Contents, notice: Notice): Boolean {
    val old = contents.longOverdue(LocalDate.now())
    val document = if (notice.about == About.LONG_OVERDUE) old.singleOrNull() else contents.document(notice.document)
    if (document == null) {
        return post(
            context = context,
            library = library,
            document = null,
            about = notice.about,
            title = context.resources.getQuantityString(R.plurals.bills_long_overdue, old.size, old.size),
            text = old.mapNotNull { it.details.payment?.amount }.total(),
        )
    }
    val isPayment = notice.about != About.REMINDER
    val date = (if (isPayment) document.details.payment?.due else notice.date) ?: return false
    return post(
        context = context,
        library = library,
        document = document.id,
        about = if (isPayment) About.BILL else About.REMINDER,
        title = title(context, document, isPayment),
        text = text(context, document, date, isPayment),
        canPay = document.isUnpaid,
    )
}

/** @agent claude-opus-5-6 */
fun post(
    context: Context,
    library: String,
    document: String?,
    about: About,
    title: String,
    text: String,
    canPay: Boolean = false,
): Boolean {
    val manager = context.getSystemService<NotificationManager>() ?: return false
    manager.createNotificationChannel(
        NotificationChannel(
            CHANNEL,
            context.getString(R.string.reminder_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
    )
    val isBlocked = manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
    if (isBlocked || !manager.areNotificationsEnabled()) return false
    val tag = tag(library, document)
    val open =
        Intent(context, MainActivity::class.java)
            .setData(Uri.fromParts("notice", tag, about.name))
            .putExtra(MainActivity.EXTRA_LIBRARY, library)
            .putExtra(MainActivity.EXTRA_DOCUMENT, document)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val builder =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, flags))
    if (canPay) {
        val paid =
            Intent(context, PaidReceiver::class.java)
                .setData(open.data)
                .putExtra(MainActivity.EXTRA_LIBRARY, library)
                .putExtra(MainActivity.EXTRA_DOCUMENT, document)
                .putExtra(Intent.EXTRA_TITLE, title)
        builder.addAction(
            0,
            context.getString(R.string.payment_mark_paid),
            PendingIntent.getBroadcast(context, 0, paid, flags),
        )
    }
    manager.notify(tag, about.ordinal, builder.build())
    return true
}

/** @agent claude-opus-5-6 */
private fun tag(library: String, document: String?): String = "$library/${document.orEmpty()}"

/** @agent claude-opus-5-6 */
fun dismiss(context: Context, library: String, document: String, about: About) {
    context.getSystemService<NotificationManager>()?.cancel(tag(library, document), about.ordinal)
}

/** @agent claude-opus-5-6 */
suspend fun forget(app: App, library: String) {
    app.shown.updateData { it - library }
    val manager = app.getSystemService<NotificationManager>() ?: return
    manager.activeNotifications
        .filter { it.tag.orEmpty().startsWith(tag(library, null)) }
        .forEach { manager.cancel(it.tag, it.id) }
}

/** @agent claude-opus-5-6 */
private fun dismissPaid(context: Context, library: String, contents: Contents) {
    val manager = context.getSystemService<NotificationManager>() ?: return
    manager.activeNotifications
        .filter { it.id == About.BILL.ordinal }
        .mapNotNull { contents.document(it.tag.orEmpty().removePrefix(tag(library, null))) }
        .filter { it.details.isPaid }
        .forEach { dismiss(context, library, it.id, About.BILL) }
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

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class PaidReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val library = intent.getStringExtra(MainActivity.EXTRA_LIBRARY) ?: return
        val id = intent.getStringExtra(MainActivity.EXTRA_DOCUMENT) ?: return
        val settlement =
            Settlement(
                library = library,
                document = id,
                title = intent.getStringExtra(Intent.EXTRA_TITLE).orEmpty(),
                day = LocalDate.now().toEpochDay(),
                isCorrection = false,
            )
        val app = context.app
        val pending = goAsync()
        app.scope.launch {
            try {
                val known = app.settings.data.first().libraries.firstOrNull { it.id == library } ?: return@launch
                settlement.enqueue(app, known.location)
                About.entries.forEach { dismiss(app, library, id, it) }
            } finally {
                pending.finish()
            }
        }
    }
}

private const val CHANNEL = "reminders"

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

/** @agent claude-opus-5-6 */
@Composable
fun AskForNotifications(isNeeded: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val activity = LocalActivity.current ?: return
    val ask = rememberNotificationPermission()
    LaunchedEffect(isNeeded) {
        if (isNeeded && !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) ask()
    }
}
