package net.ccbluex.documentmanager.review

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.contact.rememberContactPicker
import net.ccbluex.documentmanager.edit.DateField
import net.ccbluex.documentmanager.edit.Picker
import net.ccbluex.documentmanager.edit.ProjectField
import net.ccbluex.documentmanager.edit.SuggestField
import net.ccbluex.documentmanager.edit.TransferFields
import net.ccbluex.documentmanager.edit.currencies
import net.ccbluex.documentmanager.formatted
import net.ccbluex.documentmanager.library.KindDialog
import net.ccbluex.documentmanager.library.places
import net.ccbluex.documentmanager.reminder.rememberNotificationPermission
import net.ccbluex.documentmanager.scan.ScanSource
import net.ccbluex.documentmanager.scan.sample
import net.ccbluex.documentmanager.tools.PasswordField

/** @agent claude-opus-5-6 */
@Composable
fun ReviewScreen(id: String, open: (Screen) -> Unit, done: () -> Unit) {
    val app = LocalContext.current.app
    val kept by
        produceState<Review?>(null) {
            value = app.reviews.find(id)
            if (value == null) done()
        }
    kept?.let { ReviewScreen(viewModel { ReviewModel(app, id, it) }, open, done) }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewScreen(model: ReviewModel, open: (Screen) -> Unit, done: () -> Unit) {
    val contents = model.shelf?.contents?.collectAsStateWithLifecycle()?.value
    val isFull by LocalContext.current.app.reviews.isFull.collectAsStateWithLifecycle()
    var discarding by rememberSaveable { mutableStateOf(false) }
    fun leave() {
        model.discard()
        done()
    }
    fun close() {
        when {
            model.isSaving -> done()
            model.isEmpty && model.stage == Stage.READY -> leave()
            else -> discarding = true
        }
    }
    BackHandler(onBack = ::close)
    LeaveWhenEmptied(model, ::leave)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.review_title)) },
                navigationIcon = {
                    IconButton(onClick = ::close) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.back))
                    }
                },
                actions = {
                    ScanSource(onScanned = model::add, onPrinted = model::receive) { onClick ->
                        IconButton(onClick = onClick, enabled = model.stage == Stage.READY) {
                            Icon(Icons.Outlined.AddAPhoto, stringResource(R.string.review_scan_more))
                        }
                    }
                },
            )
        },
        bottomBar = { SaveBar(model, open, done) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (isFull) item { Note(stringResource(R.string.review_full)) }
            notices(model)
            itemsIndexed(model.items) { index, item ->
                if (model.target == null) Document(model, index, item, contents) else Pages(model, index, item)
            }
        }
    }

    if (discarding) DiscardDialog(onDiscard = ::leave, onLater = done, onDismiss = { discarding = false })
    model.locked
        ?.takeIf { model.stage == Stage.READY && !discarding }
        ?.let { name ->
            PasswordDialog(name, model.isWrongPassword, onOpen = model::open, onLeaveOut = model::leaveOut)
        }
}

/** @agent claude-opus-5-6 */
@Composable
private fun LeaveWhenEmptied(model: ReviewModel, leave: () -> Unit) {
    var filled by remember { mutableStateOf(false) }
    LaunchedEffect(model.stage, model.items.isEmpty(), model.isEmpty) {
        if (model.items.isNotEmpty()) {
            filled = true
        } else if ((filled || model.hasLeftOut) && model.isEmpty && model.stage == Stage.READY && !model.isSaving) {
            leave()
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun LazyListScope.notices(model: ReviewModel) {
    val work =
        when {
            model.isSaving -> R.string.home_saving
            model.stage == Stage.READING -> R.string.review_reading
            model.stage == Stage.SORTING -> R.string.review_sorting
            else -> null
        }
    if (work != null) {
        item {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(work), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        return
    }
    model.problem?.let { item { Problem(model, it) } }
    if (model.unread.isNotEmpty()) {
        item {
            Note(
                pluralStringResource(
                    R.plurals.review_unread,
                    model.unread.size,
                    model.unread.size,
                    model.unread.first(),
                )
            )
        }
    }
    if (model.unlocked.isNotEmpty()) {
        item {
            val count = model.unlocked.size
            Note(pluralStringResource(R.plurals.review_unlocked, count, count, model.unlocked.first()))
        }
    }
    if (model.repeats.isNotEmpty()) {
        item {
            val count = model.repeats.size
            Note(pluralStringResource(R.plurals.review_repeats, count, count), R.string.undo, model::keepRepeats)
        }
    }
    cuts(model)
    if (model.isGuess) {
        item {
            if (model.isSplit) {
                val count = model.items.size
                Note(pluralStringResource(R.plurals.review_split, count, count), R.string.undo, model::merge)
            } else {
                Note(stringResource(R.string.review_merged), R.string.review_split_again, model::split)
            }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun LazyListScope.cuts(model: ReviewModel) {
    if (model.straightened.isNotEmpty()) {
        item {
            val count = model.straightened.size
            Note(pluralStringResource(R.plurals.review_straightened, count, count), R.string.undo, model::unstraighten)
        }
    }
    if (model.cuts.isNotEmpty()) {
        item {
            val count = model.cuts.sumOf { it.parts.size }
            Note(pluralStringResource(R.plurals.review_cut, count, count), R.string.undo, model::uncut)
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Problem(model: ReviewModel, text: String) {
    if (model.isStuck) Note(text, R.string.retry, model::retry) else Note(text)
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun DiscardDialog(onDiscard: () -> Unit, onLater: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.review_discard_title)) },
        text = { Text(stringResource(R.string.review_later_text)) },
        confirmButton = { TextButton(onClick = onDiscard) { Text(stringResource(R.string.review_discard)) } },
        dismissButton = { TextButton(onClick = onLater) { Text(stringResource(R.string.review_later)) } },
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun PasswordDialog(
    name: String,
    isWrong: Boolean,
    onOpen: (String, Boolean) -> Unit,
    onLeaveOut: () -> Unit,
) {
    val password = rememberTextFieldState()
    var isRemembered by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.review_locked_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.review_locked_text))
                PasswordField(
                    state = password,
                    label = stringResource(R.string.tools_password),
                    problem = if (isWrong) stringResource(R.string.tools_error_password) else null,
                )
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(isRemembered, role = Role.Checkbox, onValueChange = { isRemembered = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = isRemembered, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                    Text(stringResource(R.string.review_locked_remember))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onOpen(password.text.toString(), isRemembered) },
                enabled = password.text.isNotEmpty(),
            ) {
                Text(stringResource(R.string.tools_password_open))
            }
        },
        dismissButton = { TextButton(onClick = onLeaveOut) { Text(stringResource(R.string.review_leave_out)) } },
    )
}

/** @agent claude-opus-5-5 */
@Composable
private fun Note(text: String, action: Int? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(vertical = 12.dp),
        )
        action?.let { TextButton(onClick = onAction) { Text(stringResource(it)) } }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Document(model: ReviewModel, index: Int, item: Item, contents: Contents?) {
    val catalog = contents?.catalog
    val pick = rememberContactPicker { contact -> model.update(index) { it.copy(contact = contact) } }
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Pages(model, index, item)
        if (item.isPrintedOrder) Note(stringResource(R.string.review_ordered), R.string.undo) { model.scanOrder(index) }
        val copy = remember(item.pages.firstOrNull(), model.library) { model.copyOf(item) }
        copy?.let {
            Note(stringResource(R.string.review_copy, it.title, it.date.formatted()), R.string.remove) {
                model.drop(index)
            }
        }
        item.deadline?.let { deadline ->
            val reminder = item.reminder?.date
            Note(
                if (reminder == null) {
                    stringResource(R.string.review_deadline, deadline.note)
                } else {
                    stringResource(R.string.review_deadline_set, deadline.note, reminder.formatted())
                },
                if (reminder == null) R.string.reminder_set else R.string.undo,
            ) {
                model.remind(index)
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = item.title,
                onValueChange = { value -> model.update(index) { it.copy(title = value) } },
                label = { Text(stringResource(R.string.review_title_field)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            ProjectField(item.project, catalog) { project -> model.update(index) { it.copy(project = project) } }
            SuggestField(stringResource(R.string.review_type), item.type, catalog?.types.orEmpty()) { value ->
                model.update(index) { it.copy(type = value) }
            }
            SuggestField(
                stringResource(R.string.review_correspondent),
                item.correspondent,
                catalog?.correspondents.orEmpty(),
            ) { value ->
                model.update(index) { it.copy(correspondent = value) }
            }
            DateField(stringResource(R.string.review_date), item.created) { date ->
                model.update(index) { it.copy(created = date) }
            }
            val contact = item.contact
            if (contact == null) {
                AssistChip(
                    onClick = pick,
                    label = { Text(stringResource(R.string.contact_link)) },
                    leadingIcon = { Icon(Icons.Outlined.PersonAdd, null) },
                )
            } else {
                InputChip(
                    selected = false,
                    onClick = pick,
                    label = { Text(contact.name) },
                    leadingIcon = { Icon(Icons.Outlined.Person, null) },
                    trailingIcon = {
                        IconButton(onClick = { model.update(index) { it.copy(contact = null) } }) {
                            Icon(Icons.Outlined.Close, stringResource(R.string.contact_remove))
                        }
                    },
                )
            }
        }
        HorizontalDivider()
        TransferFields(item.transfer, currencies(contents)) { transfer ->
            model.update(index) { it.copy(transfer = transfer) }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Pages(model: ReviewModel, index: Int, item: Item) {
    var large by rememberSaveable { mutableStateOf<Int?>(null) }
    LazyRow(
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(item.pages, key = { _, page -> page }) { position, page ->
            var menu by remember { mutableStateOf(false) }
            Box {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val name = stringResource(R.string.review_page, position + 1)
                    Thumbnail(model.file(page).path, name, Modifier.clickable { large = position })
                    Row(
                        Modifier.clickable(onClickLabel = stringResource(R.string.more)) { menu = true }
                            .height(48.dp)
                            .padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val color = MaterialTheme.colorScheme.onSurfaceVariant
                        Text(name, style = MaterialTheme.typography.labelSmall, color = color)
                        Icon(Icons.Outlined.MoreVert, null, Modifier.size(20.dp), tint = color)
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    listOf(
                            PageAction(R.string.review_page_left, position > 0) { model.move(index, position, -1) },
                            PageAction(R.string.review_page_right, position < item.pages.lastIndex) {
                                model.move(index, position, 1)
                            },
                            PageAction(R.string.review_page_split, position > 0) { model.splitAt(index, position) },
                            PageAction(R.string.review_page_previous, index > 0) { model.toPrevious(index, position) },
                            PageAction(R.string.review_page_remove, true) { model.remove(index, position) },
                        )
                        .forEach { action ->
                            DropdownMenuItem(
                                text = { Text(stringResource(action.text)) },
                                enabled = action.isEnabled,
                                onClick = {
                                    menu = false
                                    action.run()
                                },
                            )
                        }
                }
            }
        }
    }
    large?.let { position ->
        val title = item.title.ifBlank { stringResource(R.string.untitled) }
        LargePage(title, item.pages.map(model::file), position) { large = null }
    }
}

/** @agent claude-opus-5-5 */
private class PageAction(val text: Int, val isEnabled: Boolean, val run: () -> Unit)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Thumbnail(path: String, name: String, modifier: Modifier) {
    val image by
        produceState<ImageBitmap?>(null, path) {
            value = withContext(Dispatchers.IO) { sample(path, longest = 480)?.asImageBitmap() }
        }
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier.width(84.dp).height(118.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
    ) {
        image?.let { Image(it, name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun SaveBar(model: ReviewModel, open: (Screen) -> Unit, done: () -> Unit) {
    val shelves by LocalContext.current.app.shelves.collectAsStateWithLifecycle()
    val notifications = rememberNotificationPermission()
    var choosing by remember { mutableStateOf(false) }
    fun save() {
        if (shelves.isEmpty()) {
            choosing = true
            return
        }
        if (model.hasReminders) notifications()
        model.save(done)
    }
    Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
            if (shelves.size > 1 && model.target == null) {
                val places = places(shelves.map { it.library }, stringResource(R.string.kind_phone))
                val names = shelves.associate { shelf ->
                    shelf.library.id to listOfNotNull(shelf.name, places[shelf.library.id]).joinToString(" · ")
                }
                Picker(
                    label = stringResource(R.string.review_library),
                    selected = names[model.library].orEmpty(),
                    options = names.toList(),
                    onSelect = model::choose,
                )
            }
            if (!model.isPaymentValid) {
                Text(
                    stringResource(R.string.review_payment_typo),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Button(
                onClick = ::save,
                enabled = model.canSave,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                val target = model.target
                val count = model.items.sumOf { it.pages.size }
                Text(
                    when {
                        model.items.isEmpty() -> stringResource(R.string.save)
                        target != null -> pluralStringResource(R.plurals.review_append, count, count, target.title)
                        else -> pluralStringResource(R.plurals.review_save, model.items.size, model.items.size)
                    }
                )
            }
        }
    }
    if (choosing) {
        KindDialog(
            onPick = {
                choosing = false
                open(Screen.AddLibrary(it.key))
            },
            onDismiss = { choosing = false },
        )
    }
}

/** @agent claude-opus-5-6 */
private val ReviewModel.hasReminders: Boolean
    get() = items.any { it.transfer != null || it.reminder != null }

/** @agent claude-opus-5-6 */
private val ReviewModel.isPaymentValid: Boolean
    get() = target != null || items.all { it.transfer?.isValid != false }

/** @agent claude-opus-5-6 */
private val ReviewModel.canSave: Boolean
    get() = stage == Stage.READY && items.isNotEmpty() && isPaymentValid && !isSaving
