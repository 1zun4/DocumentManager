package net.ccbluex.documentmanager.document

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.LocalToday
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.contact.call
import net.ccbluex.documentmanager.contact.rememberContactPicker
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.home.EarlierVersion
import net.ccbluex.documentmanager.home.Saved
import net.ccbluex.documentmanager.home.relative
import net.ccbluex.documentmanager.home.reminded
import net.ccbluex.documentmanager.library.Messages
import net.ccbluex.documentmanager.payment.PaymentPanel
import net.ccbluex.documentmanager.project.MoveDialog
import net.ccbluex.documentmanager.reader.Problem
import net.ccbluex.documentmanager.reader.Reader
import net.ccbluex.documentmanager.reader.ReaderMenuItems
import net.ccbluex.documentmanager.reader.ReaderSearchBar
import net.ccbluex.documentmanager.reader.ReaderState
import net.ccbluex.documentmanager.reader.rememberReaderState
import net.ccbluex.documentmanager.reminder.ReminderModel
import net.ccbluex.documentmanager.reminder.rememberNotificationPermission
import net.ccbluex.documentmanager.review.Review
import net.ccbluex.documentmanager.sorting.Deadline
import net.ccbluex.documentmanager.tools.Tool

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScreen(library: String, id: String, open: (Screen) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val model = viewModel(key = "document-$library-$id") { DocumentModel(app, library, id) }
    val document by model.document.collectAsStateWithLifecycle()
    val settings by app.current.collectAsStateWithLifecycle()
    val shelf by model.shelf.collectAsStateWithLifecycle()
    val contents = shelf?.contents?.collectAsStateWithLifecycle()?.value
    val scope = rememberCoroutineScope()
    var sheet by rememberSaveable { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf(false) }
    var reminding by rememberSaveable { mutableStateOf(false) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    val notifications = rememberNotificationPermission()
    fun remind(reminder: Reminder?) {
        if (reminder != null) notifications()
        model.remind(reminder)
    }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val details = document?.details
    val today = LocalToday.current
    val reader = rememberReaderState(id)
    val snackbar = remember { SnackbarHostState() }
    val reminders = viewModel(key = "reminders-$library") { ReminderModel(app, library) }
    Messages(model, snackbar)
    Messages(reminders, snackbar)
    Saved(snackbar, open)
    LifecycleResumeEffect(model) {
        model.check()
        onPauseOrDispose {}
    }
    LaunchedEffect(model.isDeleted) { if (model.isDeleted) back() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            when {
                reader.isFullScreen -> Unit
                reader.isSearching -> ReaderSearchBar(reader)
                else ->
                    TopAppBar(
                        title = { Text(document?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        navigationIcon = {
                            IconButton(onClick = back) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                            }
                        },
                        actions = {
                            IconButton(onClick = { sheet = true }) {
                                Icon(Icons.Outlined.Info, stringResource(R.string.details))
                            }
                            IconButton(onClick = { model.share(context) }) {
                                Icon(Icons.Outlined.Share, stringResource(R.string.share))
                            }
                            Overflow(
                                isPdf = model.isPdf,
                                actions =
                                    listOfNotNull(
                                        Action(R.string.edit_details, Icons.Outlined.Edit) {
                                            open(Screen.Edit(library, model.id))
                                        },
                                        Action(R.string.move_title, Icons.AutoMirrored.Outlined.DriveFileMove) {
                                            moving = true
                                        },
                                        Action(R.string.add_pages, Icons.Outlined.AddAPhoto, pdfOnly = true) {
                                            open(Screen.Review(app.reviews.start(Review(library, model.id))))
                                        },
                                        Action(R.string.reminder_set, Icons.Outlined.Alarm) { reminding = true },
                                        Action(R.string.tools, Icons.Outlined.Build, pdfOnly = true) {
                                            open(Screen.Tools(library, listOf(model.id)))
                                        },
                                        Action(R.string.document_open_with, Icons.AutoMirrored.Outlined.OpenInNew) {
                                            model.view(context)
                                        },
                                        Action(R.string.print, Icons.Outlined.Print, pdfOnly = true) {
                                            model.print(context)
                                        },
                                        model.earlier?.let {
                                            Action(R.string.document_earlier, Icons.Outlined.History) {
                                                comparing = true
                                            }
                                        },
                                    ),
                                reader = reader,
                                onFillIn = {
                                    open(Screen.Tools(library, listOf(model.id), Tool.FILL_IN, reader.page))
                                },
                                onDelete = { deleting = true },
                            )
                        },
                    )
            }
        },
        bottomBar = {
            val payment = document?.stated(today)
            val deadline = document?.deadline(today)
            when {
                reader.isFullScreen -> Unit
                payment != null ->
                    Column {
                        deadline?.let { DeadlinePanel(it, isLast = false, onRemind = ::remind) }
                        PaymentPanel(
                            payment = payment,
                            isPaid = details?.isKnownPaid == true,
                            paidOn = details?.paidOn,
                            bankApp = settings?.bankApp.orEmpty(),
                            onPaid = model::markPaid,
                            onBankApp = { chosen ->
                                scope.launch { app.settings.updateData { it.copy(bankApp = chosen) } }
                            },
                            onNoBill = model::dropPayment.takeIf { document?.isPaid != true },
                        )
                    }
                reader.isCard -> CardPanel { open(Screen.Tools(library, listOf(model.id), Tool.ID_COPY)) }
                deadline != null -> DeadlinePanel(deadline, isLast = true, onRemind = ::remind)
                else -> document?.let { ReminderPanel(it, { reminding = true }) { reminders.finish(it) } }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
            Viewer(model, reader)
        }
    }

    if (sheet) {
        document?.let { current ->
            DetailsSheet(
                document = current,
                onEdit = {
                    sheet = false
                    open(Screen.Edit(library, model.id))
                },
                onSender = {
                    sheet = false
                    open(Screen.Search(library, it))
                },
                onContact = model::link,
                onRemind = {
                    sheet = false
                    reminding = true
                },
                onDismiss = { sheet = false },
            )
        }
    }
    if (moving) {
        MoveDialog(
            projects = contents?.projects.orEmpty(),
            current = document?.project,
            onMove = { target ->
                moving = false
                model.move(target)
            },
            onDismiss = { moving = false },
        )
    }
    if (reminding) {
        ReminderDialog(
            current = details?.reminder?.takeIf { it.date != null },
            suggested = document?.deadline(today)?.suggested(today),
            onSave = { reminder ->
                reminding = false
                remind(reminder)
            },
            onDismiss = { reminding = false },
        )
    }
    model.earlier
        ?.takeIf { comparing }
        ?.let { version ->
            EarlierVersion(
                version = version,
                pages = remember(version) { model.pages(version) },
                onDismiss = { comparing = false },
                onPutNext = {
                    comparing = false
                    model.putNext(version)
                },
            ) {
                comparing = false
                model.putBack(version)
            }
        }
    if (deleting) {
        DeleteDialog(details?.reminder?.date, onDismiss = { deleting = false }) {
            deleting = false
            model.delete()
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun DeleteDialog(reminder: LocalDate?, onDismiss: () -> Unit, onDelete: () -> Unit) {
    val text =
        reminder?.let { stringResource(R.string.delete_text_reminder, it.formatted()) }
            ?: stringResource(R.string.delete_text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_title)) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun CardPanel(onCopy: () -> Unit) {
    Surface(tonalElevation = 2.dp) {
        ListItem(
            onClick = onCopy,
            leadingContent = { Icon(Tool.ID_COPY.icon, null) },
            supportingContent = { Text(stringResource(Tool.ID_COPY.summary)) },
            modifier = Modifier.navigationBarsPadding(),
        ) {
            Text(stringResource(Tool.ID_COPY.title))
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun ReminderPanel(document: Document, onEdit: () -> Unit, onFinish: () -> Unit) {
    val reminder = document.details.reminder
    val date = reminder?.date ?: return
    Surface(tonalElevation = 2.dp) {
        ListItem(
            onClick = onEdit,
            leadingContent = { Icon(Icons.Outlined.Alarm, null) },
            supportingContent =
                reminder.note
                    .ifBlank { null }
                    ?.let { note -> { Text(note, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
            trailingContent = { TextButton(onClick = onFinish) { Text(stringResource(R.string.reminder_finish)) } },
            modifier = Modifier.navigationBarsPadding(),
        ) {
            Text(reminded(date))
        }
    }
}

/** @agent claude-opus-5-6 */
private fun Deadline.suggested(today: LocalDate): Reminder = Reminder(reminder(today), sentence)

/** @agent claude-opus-5-6 */
@Composable
private fun DeadlinePanel(deadline: Deadline, isLast: Boolean, onRemind: (Reminder) -> Unit) {
    val today = LocalToday.current
    Surface(tonalElevation = 2.dp) {
        ListItem(
            leadingContent = { Icon(Icons.Outlined.Alarm, null) },
            trailingContent = {
                TextButton(onClick = { onRemind(deadline.suggested(today)) }) {
                    Text(stringResource(R.string.reminder_set))
                }
            },
            supportingContent =
                if (deadline.isPrinted) {
                    { Text(deadline.sentence, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                } else {
                    null
                },
            modifier = if (isLast) Modifier.navigationBarsPadding() else Modifier,
        ) {
            if (deadline.isPrinted) {
                Text(stringResource(R.string.deadline_day, deadline.last.formatted()))
            } else {
                Text(
                    stringResource(R.string.review_deadline, deadline.sentence),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** @agent claude-opus-5-5 */
class Action(val text: Int, val icon: ImageVector, val pdfOnly: Boolean = false, val run: () -> Unit)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Viewer(model: DocumentModel, reader: ReaderState) {
    val version by model.version.collectAsStateWithLifecycle()
    val shown = version
    val image = model.image
    val problem = model.problem
    when {
        image != null -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        shown != null && model.isPdf -> Reader(shown, reader, model::copy, model::edited, Modifier.fillMaxSize())
        problem != null -> Problem(problem, model::retry.takeIf { model.canRetry })
        else -> CircularProgressIndicator()
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Overflow(
    isPdf: Boolean,
    actions: List<Action>,
    reader: ReaderState,
    onFillIn: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions
                .filter { isPdf || !it.pdfOnly }
                .forEach { action ->
                    DropdownMenuItem(
                        text = { Text(stringResource(action.text)) },
                        leadingIcon = { Icon(action.icon, null) },
                        onClick = {
                            open = false
                            action.run()
                        },
                    )
                }
            if (isPdf) {
                HorizontalDivider()
                ReaderMenuItems(reader, onDismiss = { open = false }, onFillIn = onFillIn)
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete)) },
                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                onClick = {
                    open = false
                    onDelete()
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
private fun DetailsSheet(
    document: Document,
    onEdit: () -> Unit,
    onSender: (String) -> Unit,
    onContact: (Contact?) -> Unit,
    onRemind: () -> Unit,
    onDismiss: () -> Unit,
) {
    val details = document.details
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            details.correspondent?.ifBlank { null }?.let { SenderRow(it, onSender) }
            Detail(Icons.Outlined.CalendarToday, R.string.review_date, document.date.formatted())
            Detail(Icons.AutoMirrored.Outlined.Label, R.string.review_type, details.type)
            Detail(
                Icons.Outlined.Folder,
                R.string.review_project,
                document.project.joinToString(" / ").ifEmpty { null },
            )
            ContactRow(details.contact, onContact)
            ReminderRow(details.reminder, onRemind)
            OutlinedButton(onClick = onEdit, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.edit_details))
            }
            if (document.isRead) {
                Text(
                    stringResource(R.string.details_read),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Detail(icon: ImageVector, label: Int, value: String?) {
    if (value.isNullOrBlank()) return
    ListItem(
        leadingContent = { Icon(icon, null) },
        supportingContent = { Text(stringResource(label)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(value)
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun SenderRow(sender: String, onSender: (String) -> Unit) {
    ListItem(
        onClick = { onSender(sender) },
        leadingContent = { Icon(Icons.Outlined.Storefront, null) },
        trailingContent = { Icon(Icons.Outlined.Search, stringResource(R.string.document_same_sender)) },
        supportingContent = { Text(stringResource(R.string.review_correspondent)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(sender)
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun ContactRow(contact: Contact?, onContact: (Contact?) -> Unit) {
    val context = LocalContext.current
    val pick = rememberContactPicker(onContact)
    ListItem(
        onClick = { if (contact == null) pick() else call(context, contact) },
        leadingContent = { Icon(if (contact == null) Icons.Outlined.PersonAdd else Icons.Outlined.Call, null) },
        supportingContent = contact?.number?.let { { Text(it) } },
        trailingContent = {
            if (contact != null) {
                TextButton(onClick = { onContact(null) }) { Text(stringResource(R.string.contact_remove)) }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(contact?.name ?: stringResource(R.string.contact_link))
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun ReminderRow(reminder: Reminder?, onRemind: () -> Unit) {
    val date = reminder?.date
    ListItem(
        onClick = onRemind,
        leadingContent = { Icon(Icons.Outlined.Alarm, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(
            if (date == null) {
                stringResource(R.string.reminder_set)
            } else {
                listOfNotNull(reminder.note.ifBlank { null }, relative(date)).joinToString(" · ")
            }
        )
    }
}
