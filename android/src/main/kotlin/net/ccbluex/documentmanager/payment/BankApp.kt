package net.ccbluex.documentmanager.payment

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.number

/** @agent claude-opus-5-5 */
data class InstalledApp(val packageName: String, val label: String)

/** @agent claude-opus-5-5 */
fun installedApps(context: Context): List<InstalledApp> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return context.packageManager
        .queryIntentActivities(launcher, 0)
        .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(context.packageManager).toString()) }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

/** @agent claude-opus-5-5 */
fun copy(context: Context, label: String, value: String) {
    context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText(label, value))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, context.getString(R.string.payment_copied, label), Toast.LENGTH_SHORT).show()
    }
}

/** @agent claude-opus-5-5 */
fun openBankApp(context: Context, packageName: String, payment: Payment): Boolean {
    val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
    payment.iban?.let { copy(context, context.getString(R.string.payment_iban), it.value) }
    notify(context, payment)
    context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return true
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun notify(context: Context, payment: Payment) {
    val granted =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
    val manager = context.getSystemService<NotificationManager>() ?: return
    if (!granted) return
    manager.createNotificationChannel(
        NotificationChannel(
            CHANNEL,
            context.getString(R.string.payment_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
    )
    val actions =
        listOfNotNull(
            payment.recipient
                .ifBlank { null }
                ?.let { R.string.payment_copy_name to (context.getString(R.string.payment_recipient) to it) },
            payment.amount?.let {
                R.string.payment_copy_amount to (context.getString(R.string.payment_amount) to it.number())
            },
            payment.reference?.let {
                R.string.payment_copy_reference to (context.getString(R.string.payment_reference) to it)
            },
        )
    val copied = if (actions.isEmpty()) R.string.payment_iban_copied else R.string.payment_iban_copied_more
    val notification =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.payment_notification_title, payment.recipient))
            .setContentText(listOfNotNull(payment.amount?.formatted(), context.getString(copied)).joinToString(" · "))
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .apply {
                actions.forEachIndexed { index, (title, clip) ->
                    val intent =
                        Intent(context, CopyReceiver::class.java)
                            .putExtra(CopyReceiver.LABEL, clip.first)
                            .putExtra(CopyReceiver.VALUE, clip.second)
                    val pending =
                        PendingIntent.getBroadcast(
                            context,
                            index,
                            intent,
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                    addAction(0, context.getString(title), pending)
                }
            }
            .build()
    manager.notify(1, notification)
}

private const val CHANNEL = "payments"

/** @agent claude-opus-5-5 */
class CopyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val label = intent.getStringExtra(LABEL) ?: return
        val value = intent.getStringExtra(VALUE) ?: return
        copy(context, label, value)
    }

    companion object {
        const val LABEL = "label"
        const val VALUE = "value"
    }
}
