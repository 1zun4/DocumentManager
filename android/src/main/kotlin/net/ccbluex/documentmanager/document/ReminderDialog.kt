package net.ccbluex.documentmanager.document

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.edit.DateField

/** @agent claude-opus-5-5 */
@Composable
fun ReminderDialog(
    current: Reminder?,
    suggested: Reminder?,
    onSave: (Reminder?) -> Unit,
    onDismiss: () -> Unit,
) {
    val start = current ?: suggested
    var date by rememberSaveable { mutableStateOf(start?.date ?: LocalDate.now().plusMonths(1)) }
    var note by rememberSaveable { mutableStateOf(start?.note.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminder_set)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DateField(stringResource(R.string.reminder_date), date) { picked -> picked?.let { date = it } }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.reminder_note)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stringArrayResource(R.array.reminder_notes).forEach { suggestion ->
                        SuggestionChip(onClick = { note = suggestion }, label = { Text(suggestion) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(Reminder(date, note.trim())) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            if (current != null) {
                TextButton(onClick = { onSave(null) }) { Text(stringResource(R.string.reminder_remove)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
