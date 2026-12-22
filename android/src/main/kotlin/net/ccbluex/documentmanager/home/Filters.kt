package net.ccbluex.documentmanager.home

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Choice
import net.ccbluex.documentmanager.archive.Filter
import net.ccbluex.documentmanager.archive.Results
import net.ccbluex.documentmanager.theme.figures

/** @agent claude-opus-5-6 */
@Composable
fun Filters(filter: Filter, results: Results?, onChange: (Filter) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Choices(
            label = stringResource(R.string.filter_year),
            chosen = filter.year,
            choices = results?.years,
            text = { "$it" },
            hint = stringResource(R.string.filter_year_hint),
        ) {
            onChange(filter.copy(year = it))
        }
        Choices(stringResource(R.string.review_correspondent), filter.sender, results?.senders, { it }) {
            onChange(filter.copy(sender = it))
        }
        Choices(stringResource(R.string.review_type), filter.type, results?.types, { it }) {
            onChange(filter.copy(type = it))
        }
        Choices(
            label = stringResource(R.string.review_project),
            chosen = filter.project,
            choices = results?.projects,
            text = { it.joinToString(" / ") },
        ) {
            onChange(filter.copy(project = it))
        }
        Choices(
            label = stringResource(R.string.payment_paid),
            chosen = filter.isPaid,
            choices = results?.paid,
            text = { stringResource(if (it) R.string.payment_paid else R.string.home_unpaid_title) },
        ) {
            onChange(filter.copy(isPaid = it))
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun <T : Any> Choices(
    label: String,
    chosen: T?,
    choices: List<Choice<T>>?,
    text: @Composable (T) -> String,
    hint: String? = null,
    onPick: (T?) -> Unit,
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    FilterChip(
        selected = chosen != null,
        onClick = { isOpen = true },
        modifier = Modifier.semantics { role = Role.DropdownList },
        enabled = choices != null && (chosen != null || choices.isNotEmpty()),
        label = {
            Text(
                chosen?.let { text(it) } ?: label,
                Modifier.widthIn(max = 220.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(FilterChipDefaults.IconSize)) },
    )
    if (isOpen) {
        ChoiceSheet(label, chosen, choices.orEmpty(), text, hint, onDismiss = { isOpen = false }) {
            isOpen = false
            onPick(it)
        }
    }
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T : Any> ChoiceSheet(
    label: String,
    chosen: T?,
    choices: List<Choice<T>>,
    text: @Composable (T) -> String,
    hint: String?,
    onDismiss: () -> Unit,
    onPick: (T?) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        hint?.let { Notice(it) }
        val colors = ListItemDefaults.colors(containerColor = Color.Transparent)
        LazyColumn {
            if (chosen != null) {
                item {
                    ListItem(onClick = { onPick(null) }, colors = colors) { Text(stringResource(R.string.filter_all)) }
                }
            }
            items(choices) { choice ->
                ListItem(
                    selected = choice.value == chosen,
                    onClick = { onPick(choice.value) },
                    trailingContent = {
                        Text("${choice.count}", style = MaterialTheme.typography.bodyMedium.figures)
                    },
                    colors = colors,
                ) {
                    Text(text(choice.value))
                }
            }
        }
    }
}
