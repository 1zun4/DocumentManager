package net.ccbluex.documentmanager.scan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.ServiceException

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun ScanSource(
    onScanned: (List<String>) -> Unit,
    onPrinted: (List<String>) -> Unit,
    start: Boolean = false,
    onStart: () -> Unit = {},
    button: @Composable (onClick: () -> Unit) -> Unit,
) {
    val camera = rememberScanner(onScanned, onPhoto = onPrinted)
    LaunchedEffect(start) {
        if (start) {
            onStart()
            camera()
        }
    }
    val printers = rememberPrinters()
    var open by remember { mutableStateOf(false) }
    var printing by remember { mutableStateOf<Printer?>(null) }
    Box {
        button { if (printers.isEmpty()) camera() else open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.scan_camera)) },
                leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null) },
                onClick = {
                    open = false
                    camera()
                },
            )
            printers.forEach { printer ->
                DropdownMenuItem(
                    text = { Text(printer.name) },
                    leadingIcon = { Icon(Icons.Outlined.Print, null) },
                    onClick = {
                        open = false
                        printing = printer
                    },
                )
            }
        }
    }
    printing?.let { printer ->
        PrinterDialog(
            printer = printer,
            onDone = { pages ->
                printing = null
                onPrinted(pages)
            },
            onDismiss = { printing = null },
        )
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun PrinterDialog(printer: Printer, onDone: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf<Int?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        problem = null
        problem =
            try {
                onDone(keep(context, printer.scan()))
                null
            } catch (e: ServiceException) {
                if (e.status == 409 || e.status == 503) R.string.scan_printer_busy else R.string.scan_printer_failed
            }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Print, null) },
        title = { Text(printer.name) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                val message = problem
                if (message == null) {
                    Text(stringResource(R.string.scan_printing))
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))
                } else {
                    Text(stringResource(message))
                }
            }
        },
        confirmButton = {
            if (problem != null) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
