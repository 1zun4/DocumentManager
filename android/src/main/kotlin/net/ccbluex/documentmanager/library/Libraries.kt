package net.ccbluex.documentmanager.library

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.home.hint
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-6 */
val Location.kind: Kind
    get() =
        when (this) {
            is Location.Phone -> Kind.PHONE
            is Location.Paperless -> Kind.PAPERLESS
            is Location.Smb -> Kind.SMB
            is Location.WebDav -> Kind.WEBDAV
        }

/** @agent claude-opus-5-5 */
val Location.summary: String
    get() =
        when (this) {
            is Location.Phone -> Uri.decode(uri).substringAfterLast(":")
            is Location.Paperless -> url
            is Location.Smb -> listOf(host, share, folder).filter { it.isNotBlank() }.joinToString("/")
            is Location.WebDav -> url
        }

/** @agent claude-opus-5-6 */
private val Location.server: String?
    get() =
        when (this) {
            is Location.Phone -> null
            is Location.Paperless -> url.toUri().host
            is Location.Smb -> host
            is Location.WebDav -> url.toUri().host
        }

/** @agent claude-opus-5-6 */
fun places(libraries: List<Library>, onPhone: String): Map<String, String> {
    val namesakes = libraries.groupBy { it.name }.values.filter { it.size > 1 }
    return namesakes
        .flatMap { named -> named.groupBy { it.location.server ?: onPhone }.entries }
        .flatMap { (server, there) -> there.map { it.id to if (there.size > 1) it.location.summary else server } }
        .toMap()
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun LibrarySwitcher(
    current: Shelf?,
    shelves: List<Shelf>,
    onSwitch: (Library) -> Unit,
    onTrash: (Library) -> Unit,
    onAdd: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val places = places(shelves.map { it.library }, stringResource(R.string.kind_phone))
    Box {
        Row(Modifier.clickable { open = true }, verticalAlignment = Alignment.CenterVertically) {
            Text(
                current?.name?.ifBlank { null } ?: stringResource(R.string.home_title),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Filled.ArrowDropDown, stringResource(R.string.library_switch))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            shelves.forEach { shelf ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(shelf.name.ifBlank { stringResource(R.string.home_title) })
                            places[shelf.library.id]?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    leadingIcon = { Icon(shelf.library.location.kind.icon, null) },
                    trailingIcon = { if (shelf == current) Icon(Icons.Outlined.Check, null) },
                    onClick = {
                        open = false
                        onSwitch(shelf.library)
                    },
                )
            }
            HorizontalDivider()
            if (current != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.trash)) },
                    leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                    onClick = {
                        open = false
                        onTrash(current.library)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.library_add)) },
                leadingIcon = { Icon(Icons.Outlined.Add, null) },
                onClick = {
                    open = false
                    onAdd()
                },
            )
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditLibraryScreen(id: String, open: (Screen) -> Unit, back: () -> Unit) {
    val app = LocalContext.current.app
    val settings by app.current.collectAsStateWithLifecycle()
    val library = settings?.libraries?.firstOrNull { it.id == id } ?: return
    val shelf = app.shelves.collectAsStateWithLifecycle().value.firstOrNull { it.library.id == id }
    val contents = shelf?.contents?.collectAsStateWithLifecycle()?.value
    val name = rememberTextFieldState(library.name)
    var inbox by remember { mutableStateOf(library.inbox) }
    var removing by remember { mutableStateOf(false) }
    val waiting = app.outbox.items.collectAsStateWithLifecycle(emptyList()).value.count { it.library == id }
    fun save() {
        val renamed = name.text.toString().trim()
        app.scope.launch {
            app.change(id) { it.copy(name = renamed.ifBlank { it.name }, inbox = inbox) }
        }
    }
    fun leave() {
        save()
        back()
    }
    BackHandler(onBack = ::leave)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.library_settings)) },
                navigationIcon = {
                    IconButton(onClick = ::leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        }
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                state = name,
                label = { Text(stringResource(R.string.library_name)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(library.location.kind.connection), style = MaterialTheme.typography.titleSmall)
            Text(
                library.location.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = {
                    save()
                    open(Screen.SignIn(id))
                }
            ) {
                Text(stringResource(R.string.library_change))
            }
            if (library.location !is Location.Paperless) {
                Text(stringResource(R.string.library_inbox), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.library_inbox_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                var choosing by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { choosing = true }) {
                        Text(inbox.ifBlank { stringResource(R.string.library_inbox_none) })
                    }
                    DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.library_inbox_none)) },
                            onClick = {
                                choosing = false
                                inbox = ""
                            },
                        )
                        contents?.projects.orEmpty().forEach { project ->
                            DropdownMenuItem(
                                text = { Text(project.label) },
                                onClick = {
                                    choosing = false
                                    inbox = project.path.joinToString("/")
                                },
                            )
                        }
                    }
                }
            }
            shelf?.takeIf { library.location !is Location.Phone }?.let { KeepSwitch(it, library.isKept) }
            Button(onClick = { removing = true }) { Text(stringResource(R.string.library_remove)) }
        }
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(stringResource(R.string.library_remove_title, library.name)) },
            text = {
                val kept = pluralStringResource(R.plurals.library_remove_waiting, waiting, waiting)
                val text = stringResource(R.string.library_remove_text)
                Text(if (waiting > 0) "$text\n\n$kept" else text)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        app.scope.launch { app.remove(library) }
                        back()
                    }
                ) {
                    Text(stringResource(R.string.library_remove))
                }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun KeepSwitch(shelf: Shelf, isKept: Boolean) {
    val app = LocalContext.current.app
    val documents = shelf.contents.collectAsStateWithLifecycle().value?.documents.orEmpty()
    val here by shelf.here.collectAsStateWithLifecycle(emptyMap())
    val size by shelf.size.collectAsStateWithLifecycle(0)
    val count = remember(documents, here) { documents.count { it.id in here } }
    val hint = if (isKept && count < documents.size) hintFor(shelf) else null
    var isLeaving by remember { mutableStateOf(false) }
    fun keep(isKept: Boolean) {
        isLeaving = false
        app.scope.launch { app.change(shelf.library.id) { it.copy(isKept = isKept) } }
    }
    Row(
        Modifier.fillMaxWidth().toggleable(isKept, role = Role.Switch) { isOn ->
            if (isOn || count == 0) keep(isOn) else isLeaving = true
        },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val space = Formatter.formatShortFileSize(app, size)
            val state = pluralStringResource(R.plurals.stock_count, documents.size, count, documents.size, space)
            Text(stringResource(R.string.stock), style = MaterialTheme.typography.titleSmall)
            listOfNotNull(state, hint?.let { stringResource(it) }).forEach {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(isKept, onCheckedChange = null)
    }
    if (hint != null && hint != R.string.stock_full) {
        OutlinedButton(onClick = { app.stock.loadNow(shelf.library) }) { Text(stringResource(R.string.stock_now)) }
    }
    if (!isLeaving) return
    AlertDialog(
        onDismissRequest = { isLeaving = false },
        title = { Text(stringResource(R.string.stock_remove_title)) },
        text = { Text(stringResource(R.string.stock_remove_text)) },
        confirmButton = { TextButton(onClick = { keep(false) }) { Text(stringResource(R.string.remove)) } },
        dismissButton = { TextButton(onClick = { isLeaving = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun hintFor(shelf: Shelf): Int? {
    val app = LocalContext.current.app
    val missing by remember(shelf) { app.stock.waitsFor(shelf) }.collectAsStateWithLifecycle(null)
    val isFull by
        remember(shelf) { shelf.changes.map { shelf.problem.value == null && shelf.wanted().isEmpty() } }
            .collectAsStateWithLifecycle(false)
    return hint(missing) ?: R.string.stock_full.takeIf { isFull }
}
