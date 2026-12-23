package net.ccbluex.documentmanager.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.Constraints
import java.io.IOException
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import net.ccbluex.documentmanager.LocalToday
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.DocumentsMissingException
import net.ccbluex.documentmanager.archive.Project
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.library.Kind
import net.ccbluex.documentmanager.library.KindDialog
import net.ccbluex.documentmanager.library.Kinds
import net.ccbluex.documentmanager.library.LibrarySwitcher
import net.ccbluex.documentmanager.library.LocalElsewhere
import net.ccbluex.documentmanager.library.Mark
import net.ccbluex.documentmanager.library.Marked
import net.ccbluex.documentmanager.library.Messages
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.lock.LocalIsClosed
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.reminder.AskForNotifications
import net.ccbluex.documentmanager.reminder.ReminderModel
import net.ccbluex.documentmanager.review.Arrival
import net.ccbluex.documentmanager.review.Review
import net.ccbluex.documentmanager.scan.ScanSource
import net.ccbluex.documentmanager.settings.Location
import net.ccbluex.documentmanager.theme.figures
import net.ccbluex.documentmanager.total

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(open: (Screen) -> Unit, scan: Boolean, onScan: () -> Unit) {
    val app = LocalContext.current.app
    val model = viewModel { HomeModel(app) }
    val settings by app.current.collectAsStateWithLifecycle()
    val shelves by app.shelves.collectAsStateWithLifecycle()
    val shelf by model.shelf.collectAsStateWithLifecycle()
    val waiting by model.waiting.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val review = { arrivals: List<Arrival> ->
        open(Screen.Review(app.reviews.start(Review(shelf?.library?.id.orEmpty(), arrivals = arrivals))))
    }
    val reminders = shelf?.library?.id?.let { viewModel(key = "reminders-$it") { ReminderModel(app, it) } }
    shelf?.let { UndoDelete(it, snackbar) }
    reminders?.let { Messages(it, snackbar) }
    Saved(snackbar, open)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    if (shelves.isEmpty()) {
                        Text(stringResource(R.string.home_title))
                    } else {
                        LibrarySwitcher(
                            current = shelf,
                            shelves = shelves,
                            onSwitch = model::switch,
                            onTrash = { open(Screen.Trash(it.id)) },
                            onAdd = { adding = true },
                        )
                    }
                },
                actions = {
                    shelf?.let { current ->
                        IconButton(onClick = { open(Screen.Search(current.library.id)) }) {
                            Icon(Icons.Outlined.Search, stringResource(R.string.search))
                        }
                    }
                    IconButton(onClick = { open(Screen.Settings) }) {
                        Icon(Icons.Outlined.Settings, stringResource(R.string.settings))
                    }
                    ScanSource(
                        onScanned = { pages ->
                            if (pages.isNotEmpty()) review(pages.map { Arrival(it, isPage = true) })
                        },
                        onPrinted = { pages -> review(pages.map { Arrival(it) }) },
                        start = scan,
                        onStart = onScan,
                    ) { onClick ->
                        FilledTonalButton(onClick = onClick, modifier = Modifier.padding(end = 8.dp)) {
                            Icon(Icons.Filled.Add, null)
                            Text(stringResource(R.string.scan), Modifier.padding(start = 6.dp))
                        }
                    }
                },
            )
        },
    ) { padding ->
        val current = shelf
        when {
            current != null && reminders != null ->
                Marked(current) { Listing(model, reminders, current, waiting, open, Modifier.padding(padding)) }
            settings?.libraries?.isEmpty() == true -> Start(model, waiting, open, Modifier.padding(padding))
        }
    }
    waiting.documents
        .firstOrNull { it.key == model.shown }
        ?.let { WaitingDocument(model, waiting, document = it, shelf, open) }
    if (adding) {
        KindDialog(
            onPick = {
                adding = false
                open(Screen.AddLibrary(it.key))
            },
            onDismiss = { adding = false },
        )
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Start(model: HomeModel, waiting: Waiting, open: (Screen) -> Unit, modifier: Modifier) {
    LazyColumn(modifier.fillMaxSize()) {
        item(key = "top") { Spacer(Modifier.height(1.dp)) }
        waiting(waiting, null, model, open)
        item { Welcome { open(Screen.AddLibrary(it.key)) } }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Listing(
    model: HomeModel,
    reminders: ReminderModel,
    shelf: Shelf,
    waiting: Waiting,
    open: (Screen) -> Unit,
    modifier: Modifier,
) {
    val app = LocalContext.current.app
    val contents by model.contents.collectAsStateWithLifecycle()
    val refreshing by model.isRefreshing.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val today = LocalToday.current
    val unread by model.unread.collectAsStateWithLifecycle()
    val isAsked = shelf.readings?.notes?.collectAsStateWithLifecycle()?.value?.isAsked != false
    val missing by remember(shelf) { app.backlog.waitsFor(shelf) }.collectAsStateWithLifecycle(null)
    val library = shelf.library.id
    AskForNotifications(contents?.let { it.unpaid + it.reminders }.orEmpty().isNotEmpty() && !LocalIsClosed.current)
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = model::refresh, modifier = modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "top") { Spacer(Modifier.height(1.dp)) }
            problem?.let {
                item { Unreachable(it, shelf, { model.startOver(shelf) }) { open(Screen.SignIn(library)) } }
            }
            waiting(waiting, shelf, model, open)
            val loaded = contents
            if (loaded == null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
            } else {
                inbox(loaded, shelf.library.inbox, waiting.scans(library)) { scans ->
                    val arrivals = scans.map { Arrival(document = it) }
                    open(Screen.Review(app.reviews.start(Review(library, arrivals = arrivals))))
                }
                firstReading(loaded, unread, missing) { open(Screen.Unpaid(library)) }
                val shown =
                    overview(
                        contents = loaded,
                        today = today,
                        hasTotal = isAsked || unread == 0 && loaded.doubtful.isEmpty(),
                        onUnpaid = { open(Screen.Unpaid(library)) },
                        onFinish = reminders::finish,
                    ) {
                        open(Screen.Document(library, it.id))
                    }
                projects(loaded, shelf.library.inbox) { open(Screen.Project(library, it.path)) }
                if (loaded.documents.isEmpty() && waiting.documents.isEmpty()) {
                    item { Notice(stringResource(R.string.home_empty, shelf.name)) }
                }
                rest(loaded, shown, library, open)
            }
        }
    }
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Unreachable(problem: Exception, shelf: Shelf, onStartOver: () -> Unit, onSignIn: () -> Unit) {
    Notice(describe(LocalContext.current.app, problem))
    FlowRow {
        if (problem is DocumentsMissingException) NoticeButton(R.string.library_emptied, onStartOver)
        val text =
            when {
                shelf.library.location is Location.Phone -> R.string.welcome_choose
                problem is ServiceException && problem.isRejectedKey -> R.string.library_sign_in
                else -> R.string.library_address
            }
        NoticeButton(text, onSignIn)
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun NoticeButton(text: Int, onClick: () -> Unit) {
    TextButton(onClick, Modifier.padding(horizontal = 4.dp)) { Text(stringResource(text)) }
}

/** @agent claude-opus-5-6 */
private fun LazyListScope.rest(contents: Contents, shown: Set<Document>, library: String, open: (Screen) -> Unit) {
    val loose = contents.documents(emptyList()).filterNot { it in shown }
    if (loose.isNotEmpty()) {
        item { Header(stringResource(R.string.home_loose)) }
        items(loose, key = { "loose-${it.id}" }) { document ->
            DocumentItem(document) { open(Screen.Document(library, document.id)) }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun LazyListScope.inbox(
    contents: Contents,
    inbox: String,
    taken: Set<String>,
    onSort: (List<String>) -> Unit,
) {
    if (inbox.isBlank()) return
    val scans = contents.documents(inbox.split('/')).map { it.id } - taken
    if (scans.isEmpty()) return
    item(key = "inbox") {
        ActionCard(
            icon = Icons.Outlined.Inbox,
            title = pluralStringResource(R.plurals.home_inbox, scans.size, scans.size, inbox),
            action = stringResource(R.string.home_inbox_sort),
        ) {
            onSort(scans)
        }
    }
}

/** @agent claude-opus-5-6 */
private fun LazyListScope.firstReading(contents: Contents, unread: Int, missing: Constraints?, onCheck: () -> Unit) {
    val isReading = unread > 0 && missing == null
    if (unread > 0) item(key = "reading") { Reading(unread, contents.documents.size, missing) }
    val count = contents.doubtful.size
    if (count == 0) return
    item(key = "doubtful") {
        ActionCard(
            icon = Icons.Outlined.Payments,
            title = pluralStringResource(R.plurals.home_doubtful, count, count),
            action = stringResource(R.string.home_doubtful_check).takeUnless { isReading },
            onAction = onCheck,
        )
    }
}

/** @agent claude-opus-5-6 */
@Composable
fun ActionCard(icon: ImageVector, title: String, text: String? = null, action: String?, onAction: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        ListItem(
            leadingContent = { Icon(icon, null) },
            supportingContent = text?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
            trailingContent = action?.let { { TextButton(onClick = onAction) { Text(it) } } },
        ) {
            Text(title)
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun LazyListScope.overview(
    contents: Contents,
    today: LocalDate,
    hasTotal: Boolean,
    onUnpaid: () -> Unit,
    onFinish: (Document) -> Unit,
    onOpen: (Document) -> Unit,
): Set<Document> {
    val unpaid = contents.urgent(today)
    val all = contents.unpaid.size
    if (all > 0) {
        item(key = "to-pay") { ToPay(contents.due(today), hasTotal) }
        items(unpaid, key = { "unpaid-${it.id}" }) { document ->
            DocumentItem(document, onClick = { onOpen(document) })
        }
        if (all > unpaid.size) {
            item(key = "all-unpaid") {
                TextButton(onClick = onUnpaid, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(pluralStringResource(R.plurals.home_all_unpaid, all, all))
                }
            }
        }
    }
    val reminders =
        contents.reminders.filter { (it.details.reminder?.date ?: today) <= today.plusDays(30) && it !in unpaid }
    val deadlines = contents.deadlines(today).filterNot { it in unpaid }
    if (reminders.isNotEmpty() || deadlines.isNotEmpty()) {
        item(key = "reminders") { Header(stringResource(R.string.home_reminders)) }
    }
    if (deadlines.isNotEmpty()) {
        items(deadlines, key = { "deadline-${it.id}" }) { document ->
            val deadline = document.deadline(today)
            val day = deadline?.let { stringResource(R.string.deadline_day, it.last.formatted()) }
            Upcoming(document, deadline?.sentence.orEmpty(), onFinish, onOpen, day)
        }
    }
    if (reminders.isNotEmpty()) {
        items(reminders, key = { "reminder-${it.id}" }) { document ->
            val reminder = document.details.reminder
            val note = listOfNotNull(reminder?.note?.ifBlank { null }, reminder?.date?.let { reminded(it) })
            Upcoming(document, note.joinToString(" · "), onFinish, onOpen)
        }
    }
    val recent = contents.recent.filterNot { it in unpaid || it in deadlines || it in reminders }
    if (recent.isNotEmpty()) {
        item(key = "recent") { Header(stringResource(R.string.home_recent)) }
        items(recent, key = { "recent-${it.id}" }) { document ->
            DocumentItem(document, onClick = { onOpen(document) })
        }
    }
    return (unpaid + deadlines + reminders + recent).toSet()
}

/** @agent claude-opus-5-6 */
@Composable
private fun Upcoming(
    document: Document,
    note: String,
    onFinish: (Document) -> Unit,
    onOpen: (Document) -> Unit,
    day: String? = null,
) {
    ListItem(
        onClick = { onOpen(document) },
        leadingContent = { Tile(Icons.Outlined.Description) },
        supportingContent = {
            Row {
                if (document.id in LocalElsewhere.current.documents) Mark(R.string.elsewhere)
                Column {
                    day?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
                    Text(note, maxLines = if (day == null) 3 else 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        trailingContent = {
            IconButton(onClick = { onFinish(document) }) {
                Icon(Icons.Outlined.Check, stringResource(R.string.reminder_finish))
            }
        },
    ) {
        Text(document.title)
    }
}

/** @agent claude-opus-5-5 */
private fun LazyListScope.projects(contents: Contents, inbox: String, onOpen: (Project) -> Unit) {
    val groups = groups(contents.projects.filterNot { it.path.joinToString("/") == inbox })
    groups.forEach { group ->
        val header = group.header
        item(key = "header-$header") {
            when {
                header != null -> Header(header)
                groups.size > 1 -> Header(stringResource(R.string.home_other))
                else -> Header(stringResource(R.string.home_projects))
            }
        }
        items(group.projects, key = { "project-${it.label}" }) { project ->
            ProjectItem(project, Icons.Outlined.Folder) { onOpen(project) }
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
fun ToPay(documents: List<Document>, hasTotal: Boolean = true) {
    val total = if (hasTotal) documents.mapNotNull { it.details.payment?.amount }.total() else ""
    Header(
        if (total.isEmpty()) stringResource(R.string.home_to_pay_plain) else stringResource(R.string.home_to_pay, total)
    )
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Welcome(onPick: (Kind) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(shape = RoundedCornerShape(28.dp), color = colorResource(R.color.launcher_background)) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(104.dp))
        }
        Text(
            stringResource(R.string.welcome_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 20.dp),
        )
        Text(
            stringResource(R.string.welcome_text),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
        )
        Kinds(onPick, Modifier.fillMaxWidth())
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

/** @agent claude-opus-5-5 */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(16.dp),
    )
}

/** @agent claude-opus-5-5 */
@Composable
fun Tile(icon: ImageVector) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun ProjectItem(project: Project, icon: ImageVector, onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        supportingContent = {
            Row {
                if (project.path in LocalElsewhere.current.projects) Mark(R.string.elsewhere_some)
                Text(pluralStringResource(R.plurals.documents, project.count, project.count))
            }
        },
        leadingContent = { Tile(icon) },
    ) {
        Text(project.name)
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun DocumentItem(
    document: Document,
    project: String? = null,
    showPlace: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val details = document.details
    val correspondent = details.correspondent?.takeUnless { it.equals(project, ignoreCase = true) }
    val place = document.project.joinToString(" / ").ifEmpty { null }.takeIf { project == null && showPlace }
    ListItem(
        onClick = onClick,
        onLongClick = onLongClick,
        selected = selected,
        supportingContent = {
            Row {
                if (document.id in LocalElsewhere.current.documents) Mark(R.string.elsewhere)
                Text(listOfNotNull(place, correspondent, document.date.formatted()).joinToString(" · "))
            }
        },
        leadingContent = { Tile(if (document.isPdf) Icons.Outlined.Description else Icons.Outlined.Image) },
        trailingContent = document.stated(LocalToday.current)?.let { { Due(it, details.isKnownPaid, details.paidOn) } },
    ) {
        Text(document.title)
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Due(payment: Payment, isPaid: Boolean, paidOn: LocalDate?) {
    val due = payment.due
    Column(Modifier.widthIn(max = 128.dp), horizontalAlignment = Alignment.End) {
        payment.amount?.let { Text(it.formatted(), style = MaterialTheme.typography.bodyMedium.figures) }
        Row {
            when {
                isPaid ->
                    Text(
                        paidOn?.let { stringResource(R.string.payment_paid_on, it.formatted()) }
                            ?: stringResource(R.string.payment_paid),
                        style = MaterialTheme.typography.labelSmall.figures,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                    )
                due != null ->
                    Text(
                        due(due),
                        style = MaterialTheme.typography.labelSmall.figures,
                        color =
                            if (due < LocalToday.current) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            },
                        textAlign = TextAlign.End,
                    )
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun due(date: LocalDate): String {
    val days = ChronoUnit.DAYS.between(LocalToday.current, date).toInt()
    return when {
        days < 0 -> pluralStringResource(R.plurals.due_overdue, -days, -days)
        days == 0 -> stringResource(R.string.due_today)
        days == 1 -> stringResource(R.string.due_tomorrow)
        days < 7 -> pluralStringResource(R.plurals.due_days, days, days)
        else -> stringResource(R.string.payment_due, date.formatted())
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun relative(date: LocalDate): String {
    val days = ChronoUnit.DAYS.between(LocalToday.current, date).toInt()
    return when {
        days < 0 -> pluralStringResource(R.plurals.date_ago, -days, -days)
        days == 0 -> stringResource(R.string.date_today)
        days == 1 -> stringResource(R.string.date_tomorrow)
        days < 7 -> pluralStringResource(R.plurals.date_days, days, days)
        else -> date.formatted()
    }
}

/** @agent claude-opus-5-6 */
@Composable
fun reminded(date: LocalDate): String {
    val day = relative(date)
    val text = if (day == date.formatted()) day else day.replaceFirstChar { it.lowercase() }
    return stringResource(R.string.reminder_on, text)
}

/** @agent claude-opus-5-5 */
@Composable
fun UndoDelete(shelf: Shelf, snackbar: SnackbarHostState) {
    val app = LocalContext.current.app
    val deleted by shelf.deleted.collectAsStateWithLifecycle()
    val text = pluralStringResource(R.plurals.deleted, deleted.size.coerceAtLeast(1), deleted.size)
    val undo = stringResource(R.string.undo)
    LaunchedEffect(deleted) {
        if (deleted.isEmpty()) return@LaunchedEffect
        if (snackbar.showSnackbar(text, undo, duration = SnackbarDuration.Long) != SnackbarResult.ActionPerformed) {
            shelf.forget()
            return@LaunchedEffect
        }
        try {
            shelf.undo()
        } catch (e: IOException) {
            snackbar.showSnackbar(describe(app, e))
        }
    }
}
