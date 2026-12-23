package net.ccbluex.documentmanager.payment

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.document.handOut
import net.ccbluex.documentmanager.document.share
import net.ccbluex.documentmanager.edit.DateDialog
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.number
import net.ccbluex.documentmanager.theme.figures

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun PaymentPanel(
    payment: Payment,
    isPaid: Boolean,
    paidOn: LocalDate?,
    bankApp: String,
    onPaid: (LocalDate?) -> Unit,
    onBankApp: (String) -> Unit,
    onNoBill: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var showCode by remember { mutableStateOf(false) }
    val code = remember(payment) { PaymentCode.encode(payment) }
    var target by remember { mutableStateOf<String?>(null) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            target?.let { openBankApp(context, it, payment) }
        }
    fun open(packageName: String) {
        target = packageName
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openBankApp(context, packageName, payment)
        }
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().animateContentSize()) {
            Summary(payment, isPaid, paidOn, expanded) { expanded = !expanded }
            if (expanded) {
                Detail(stringResource(R.string.payment_recipient), payment.recipient)
                Detail(stringResource(R.string.payment_iban), payment.iban?.grouped, copied = payment.iban?.value)
                Detail(stringResource(R.string.payment_bic), payment.bic)
                Detail(stringResource(R.string.payment_reference), payment.reference)
                Actions(
                    canPay = !isPaid && payment.iban != null,
                    hasCode = code != null,
                    isPaid = isPaid,
                    paidOn = paidOn,
                    onPay = { if (bankApp.isBlank()) choosing = true else open(bankApp) },
                    onCode = { showCode = true },
                    onPaid = onPaid,
                    onNoBill = onNoBill,
                )
            }
        }
    }

    if (choosing) {
        BankChooser(
            onDismiss = { choosing = false },
            onChosen = {
                choosing = false
                onBankApp(it)
                open(it)
            },
        )
    }
    if (showCode && code != null) PaymentCodeSheet(code) { showCode = false }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Summary(
    payment: Payment,
    isPaid: Boolean,
    paidOn: LocalDate?,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                payment.amount?.formatted() ?: stringResource(R.string.pay),
                style = MaterialTheme.typography.titleMedium.figures,
            )
            val due = payment.due
            val status =
                when {
                    paidOn != null -> stringResource(R.string.payment_paid_on, paidOn.formatted())
                    isPaid -> stringResource(R.string.payment_paid)
                    due != null -> stringResource(R.string.payment_due, due.formatted())
                    else -> null
                }
            val color = if (isPaid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall.figures, color = color) }
        }
        payment.amount?.let { amount ->
            val label = stringResource(R.string.payment_amount)
            IconButton(onClick = { copy(context, label, amount.number()) }) {
                Icon(Icons.Outlined.ContentCopy, stringResource(R.string.payment_copy, label))
            }
        }
        Icon(if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess, null, Modifier.padding(12.dp))
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Actions(
    canPay: Boolean,
    hasCode: Boolean,
    isPaid: Boolean,
    paidOn: LocalDate?,
    onPay: () -> Unit,
    onCode: () -> Unit,
    onPaid: (LocalDate?) -> Unit,
    onNoBill: (() -> Unit)?,
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (canPay) Button(onClick = onPay) { Text(stringResource(R.string.payment_open_bank)) }
        if (hasCode) OutlinedButton(onClick = onCode) { Text(stringResource(R.string.payment_girocode)) }
        PaidActions(isPaid, paidOn, onPaid)
        onNoBill?.let { TextButton(onClick = it) { Text(stringResource(R.string.payment_no_bill)) } }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun PaidActions(isPaid: Boolean, paidOn: LocalDate?, onPaid: (LocalDate?) -> Unit) {
    var dating by remember { mutableStateOf(false) }
    if (isPaid) {
        TextButton(onClick = { dating = true }) {
            Text(stringResource(if (paidOn == null) R.string.payment_add_day else R.string.payment_change_day))
        }
        TextButton(onClick = { onPaid(null) }) { Text(stringResource(R.string.payment_mark_unpaid)) }
    } else {
        TextButton(onClick = { onPaid(LocalDate.now()) }) { Text(stringResource(R.string.payment_mark_paid)) }
    }
    if (dating) {
        DateDialog(paidOn, onDismiss = { dating = false }) { day ->
            dating = false
            day?.let(onPaid)
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Detail(label: String, value: String?, copied: String? = value) {
    if (value.isNullOrBlank()) return
    val context = LocalContext.current
    ListItem(
        overlineContent = { Text(label) },
        trailingContent = {
            IconButton(onClick = { copy(context, label, copied ?: value) }) {
                Icon(Icons.Outlined.ContentCopy, stringResource(R.string.payment_copy, label))
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Text(value, style = MaterialTheme.typography.bodyLarge.figures)
    }
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BankChooser(onDismiss: () -> Unit, onChosen: (String) -> Unit) {
    val context = LocalContext.current
    val apps = remember { installedApps(context) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.payment_choose_bank),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn {
            items(apps, key = { it.packageName }) { app ->
                ListItem(onClick = { onChosen(app.packageName) }) { Text(app.label) }
            }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaymentCodeSheet(code: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val image = remember(code) { qr(code) }
    fun shareCode() = scope.launch {
        try {
            val uri =
                handOut(context, "GiroCode.png") { file ->
                    file.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            share(context, listOf(uri))
        } catch (e: IOException) {
            context.app.tell(describe(context.app, e))
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(image, stringResource(R.string.payment_girocode), Modifier.size(260.dp))
            Text(
                stringResource(R.string.payment_girocode_hint),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 16.dp),
            )
            TextButton(onClick = ::shareCode) { Text(stringResource(R.string.payment_girocode_share)) }
        }
    }
}

/** @agent claude-opus-5-5 */
private fun qr(text: String): ImageBitmap {
    val size = 512
    val hints =
        mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
        )
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}
