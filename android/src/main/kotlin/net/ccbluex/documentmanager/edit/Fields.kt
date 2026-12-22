package net.ccbluex.documentmanager.edit

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Currency
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.sorting.Catalog

/** @agent claude-opus-5-5 */
@Composable
fun ProjectField(project: List<String>?, catalog: Catalog?, onChange: (List<String>?) -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val projects = (catalog?.projects.orEmpty() + listOfNotNull(project)).distinct()
    Picker(
        label = stringResource(R.string.review_project),
        selected = project?.joinToString(" / ") ?: stringResource(R.string.review_project_none),
        options =
            listOf<Pair<List<String>?, String>>(null to stringResource(R.string.review_project_none)) +
                projects.map { it to it.joinToString(" / ") } +
                listOf(emptyList<String>() to stringResource(R.string.review_project_new)),
        onSelect = { chosen -> if (chosen?.isEmpty() == true) creating = true else onChange(chosen) },
    )
    if (creating) {
        NewProject(catalog, onDismiss = { creating = false }) { path ->
            creating = false
            onChange(path)
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun NewProject(catalog: Catalog?, onDismiss: () -> Unit, onCreate: (List<String>) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var parent by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.review_project_new_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.review_project_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
                Picker(
                    label = stringResource(R.string.review_project_under),
                    selected = parent.joinToString(" / ").ifEmpty { stringResource(R.string.review_project_top) },
                    options =
                        listOf(emptyList<String>() to stringResource(R.string.review_project_top)) +
                            catalog?.projects.orEmpty().map { it to it.joinToString(" / ") },
                    onSelect = { parent = it },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(parent + name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.create))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Picker(label: String, selected: String, options: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = selected,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        open = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuggestField(label: String, value: String, options: List<String>, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val matches =
        options
            .filter {
                value.isNotBlank() &&
                    it.contains(value.trim(), ignoreCase = true) &&
                    !it.equals(value.trim(), ignoreCase = true)
            }
            .take(5)
    ExposedDropdownMenuBox(expanded = open && matches.isNotEmpty(), onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                onChange(it)
                open = true
            },
            singleLine = true,
            label = { Text(label) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = open && matches.isNotEmpty(), onDismissRequest = { open = false }) {
            matches.forEach { match ->
                DropdownMenuItem(
                    text = { Text(match) },
                    onClick = {
                        onChange(match)
                        open = false
                    },
                )
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, date: LocalDate?, onChange: (LocalDate?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { if (it is PressInteraction.Release) open = true }
    }
    OutlinedTextField(
        value = date?.formatted().orEmpty(),
        onValueChange = {},
        readOnly = true,
        singleLine = true,
        label = { Text(label) },
        trailingIcon = { Icon(Icons.Outlined.CalendarMonth, null) },
        interactionSource = interaction,
        modifier = Modifier.fillMaxWidth(),
    )
    if (open) {
        DateDialog(date, onDismiss = { open = false }) {
            onChange(it)
            open = false
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(date: LocalDate?, onDismiss: () -> Unit, onPick: (LocalDate?) -> Unit) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = date?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    onPick(
                        state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    )
                }
            ) {
                Text(stringResource(R.string.done))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) {
        DatePicker(state)
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun TransferFields(transfer: Transfer?, currencies: List<String>, onChange: (Transfer?) -> Unit) {
    if (transfer == null) {
        TextButton(onClick = { onChange(Transfer(currency = currencies.first())) }, modifier = Modifier.padding(8.dp)) {
            Text(stringResource(R.string.payment_add))
        }
        return
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.pay), style = MaterialTheme.typography.titleSmall)
        Field(stringResource(R.string.payment_recipient), transfer.recipient) {
            onChange(transfer.copy(recipient = it))
        }
        OutlinedTextField(
            value = transfer.iban,
            onValueChange = { onChange(transfer.copy(iban = it.uppercase())) },
            label = { Text(stringResource(R.string.payment_iban)) },
            isError = !transfer.isIbanValid,
            supportingText =
                when {
                    transfer.isIbanValid -> null
                    else -> {
                        { Text(stringResource(R.string.payment_invalid_iban)) }
                    }
                },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            modifier = Modifier.fillMaxWidth(),
        )
        Field(stringResource(R.string.payment_bic), transfer.bic) { onChange(transfer.copy(bic = it.uppercase())) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = transfer.amount,
                onValueChange = { onChange(transfer.copy(amount = it)) },
                label = { Text(stringResource(R.string.payment_amount)) },
                isError = !transfer.isAmountValid,
                supportingText =
                    when {
                        transfer.isAmountValid -> null
                        else -> {
                            { Text(stringResource(R.string.payment_invalid_amount)) }
                        }
                    },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(3f),
            )
            Box(Modifier.weight(2f)) {
                CurrencyField(transfer.currency, currencies) { onChange(transfer.copy(currency = it)) }
            }
        }
        Field(stringResource(R.string.payment_reference), transfer.reference) {
            onChange(transfer.copy(reference = it))
        }
        DateField(stringResource(R.string.payment_due_date), transfer.due) { onChange(transfer.copy(due = it)) }
        TextButton(onClick = { onChange(null) }) { Text(stringResource(R.string.payment_remove)) }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** @agent claude-opus-5-6 */
fun currencies(contents: Contents?): List<String> {
    val own = NumberFormat.getCurrencyInstance().currency?.takeIf { it.defaultFractionDigits >= 0 }?.currencyCode
    return (contents?.currencies.orEmpty() + listOfNotNull(own, "EUR")).distinct()
}

/** @agent claude-opus-5-6 */
@Composable
private fun CurrencyField(currency: String, currencies: List<String>, onChange: (String) -> Unit) {
    var searching by rememberSaveable { mutableStateOf(false) }
    Picker(
        label = stringResource(R.string.payment_currency),
        selected = currency,
        options = currencies.map { it to it } + (null to stringResource(R.string.payment_currency_other)),
        onSelect = { chosen -> if (chosen == null) searching = true else onChange(chosen) },
    )
    if (searching) {
        CurrencyDialog(onDismiss = { searching = false }) { chosen ->
            searching = false
            onChange(chosen)
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun CurrencyDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val all = remember {
        Currency.getAvailableCurrencies()
            .filter { it.defaultFractionDigits >= 0 }
            .associate { "${it.currencyCode} · ${it.displayName}" to it.currencyCode }
    }
    val code = name.trim().uppercase().takeIf { it in all.values }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.payment_currency)) },
        text = {
            SuggestField(stringResource(R.string.payment_currency_name), name, all.keys.sorted()) { text ->
                name = text
                all[text]?.let(onPick)
            }
        },
        confirmButton = {
            TextButton(onClick = { code?.let(onPick) }, enabled = code != null) { Text(stringResource(R.string.done)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
