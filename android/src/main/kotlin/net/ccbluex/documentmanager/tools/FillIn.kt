package net.ccbluex.documentmanager.tools

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.Entry
import net.ccbluex.documentmanager.pdf.Letters
import net.ccbluex.documentmanager.pdf.fillIn

/** @agent claude-opus-5-6 */
@Composable
fun FillInTool(model: ToolsModel, frame: Frame) {
    val context = LocalContext.current
    val letters = remember { Letters(context) }
    val filling =
        rememberSaveable(saver = Filling.saver(letters, model.document.size)) {
            Filling(letters).apply { turnTo(model.page) }
        }
    var isLeaving by rememberSaveable { mutableStateOf(false) }
    val size = model.sizes.getOrNull(filling.page)
    val image = picture(model, model.document, filling.page, size)
    val description = stringResource(R.string.tools_page_of, filling.page + 1, model.sizes.size)
    val words = model.words[filling.page].orEmpty()
    val page =
        remember(image, size, words, description) {
            image?.let { shown -> size?.let { PagePicture(shown, it, words, description) } }
        }
    val zoom = remember(filling.page) { Zoom(isWhole = false) }
    val back = {
        when {
            model.work != Work.Idle -> model.stop()
            filling.typed != null || filling.selected != null -> filling.rest()
            filling.isEmpty -> frame.onBack()
            else -> isLeaving = true
        }
    }
    val save = {
        filling.rest()
        val filled = filling.filled
        model.run { Outcome.Document(fillIn(model.document, filled.entries, filled.ink)) }
    }
    val done = (model.work as? Work.Done)?.outcome as? Outcome.Document
    LaunchedEffect(model.sizes, filling.page) { model.read(filling.page) }
    LaunchedEffect(done) {
        if (done == null) return@LaunchedEffect
        model.replaced(done)
        frame.onResult(ToolResult.Replace(done.pdf))
    }
    BackHandler(onBack = back)
    if (filling.signing != null) {
        SignaturePad(onDismiss = filling::stopSigning) { ink -> page?.let { filling.signed(ink, it) } }
        return
    }
    Screen(model, filling, frame.title, back, save) { modifier ->
        if (page == null) {
            Box(modifier, Alignment.Center) { CircularProgressIndicator() }
        } else {
            FilledPage(page, filling, letters, zoom, canChange = model.work == Work.Idle, modifier)
        }
    }
    if (isLeaving) LeaveDialog(R.string.tools_fill_discard, frame.onBack) { isLeaving = false }
}

/** @agent claude-opus-5-6 */
@Composable
private fun Screen(
    model: ToolsModel,
    filling: Filling,
    title: String,
    onBack: () -> Unit,
    onSave: () -> Unit,
    page: @Composable (Modifier) -> Unit,
) {
    val isWide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isTyping = filling.typed != null
    val hint = stringResource(filling.hint)
    Scaffold(
        topBar = {
            if (!isWide || !isTyping) {
                TopBar(filling, if (isWide) hint else title, model.work != Work.Idle, onBack, onSave)
            }
        },
        bottomBar = { BottomBar(model, filling, isWide) },
    ) { padding ->
        Row(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.weight(1f)) {
                if (!isWide) Box(Modifier.padding(horizontal = 16.dp)) { Hint(hint) }
                if (!isTyping) PageSwitcher(filling.page, model.sizes.size, filling::turnTo)
                page(Modifier.weight(1f).fillMaxWidth())
            }
            SideBar(model, filling, isWide)
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun SideBar(model: ToolsModel, filling: Filling, isWide: Boolean) {
    if (!isWide || filling.typed != null || model.work != Work.Idle) return
    Column(Modifier.width(104.dp).verticalScroll(rememberScrollState())) {
        Choices(filling, Modifier.fillMaxWidth())
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun BottomBar(model: ToolsModel, filling: Filling, isWide: Boolean) {
    when {
        model.work is Work.Running || model.work is Work.Failed -> Panel(model, action = null) {}
        filling.typed != null -> TypingBar(filling)
        !isWide ->
            Surface(tonalElevation = 2.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding()) { Choices(filling, Modifier.weight(1f)) }
            }
    }
}

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(filling: Filling, title: String, isBusy: Boolean, onBack: () -> Unit, onSave: () -> Unit) {
    TopAppBar(
        title = {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
        },
        actions = {
            IconButton(onClick = filling::undo, enabled = !isBusy && filling.canUndo) {
                Icon(Icons.AutoMirrored.Outlined.Undo, stringResource(R.string.undo))
            }
            Button(onSave, Modifier.padding(end = 8.dp), enabled = !isBusy && !filling.isEmpty) {
                Text(stringResource(R.string.save))
            }
        },
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun Choices(filling: Filling, modifier: Modifier) {
    val index = filling.selected
    val entry = index?.let(filling.entries::getOrNull)
    if (entry == null) {
        Writing.entries.forEach { writing ->
            val isChosen = writing == filling.writing
            Choice(
                icon = writing.icon,
                label = writing.label,
                modifier = modifier.selectable(isChosen, role = Role.Tab) { filling.choose(writing) },
                isChosen = isChosen,
            )
        }
        return
    }
    if (entry is Entry.Text) {
        Choice(Icons.Outlined.Edit, R.string.tools_fill_change, modifier.clickable { filling.change(index) })
    }
    if (entry is Entry.Signature) {
        Choice(Icons.Outlined.Draw, R.string.tools_fill_redraw, modifier.clickable { filling.change(index) })
    }
    Choice(Icons.Outlined.Remove, R.string.tools_fill_smaller, modifier.clickable { filling.scale(index, 1 / 1.15f) })
    Choice(Icons.Outlined.Add, R.string.tools_fill_bigger, modifier.clickable { filling.scale(index, 1.15f) })
    Choice(Icons.Outlined.Delete, R.string.tools_remove, modifier.clickable { filling.remove(index) })
}

/** @agent claude-opus-5-6 */
@Composable
private fun Choice(icon: ImageVector, @StringRes label: Int, modifier: Modifier, isChosen: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (isChosen) colors.secondaryContainer else Color.Transparent,
            contentColor = if (isChosen) colors.onSecondaryContainer else colors.onSurfaceVariant,
        ) {
            Icon(icon, null, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        val style = MaterialTheme.typography.labelMedium
        val smallest = with(LocalDensity.current) { 11.dp.toSp() }
        Text(
            stringResource(label),
            color = if (isChosen) colors.onSurface else colors.onSurfaceVariant,
            autoSize = TextAutoSize.StepBased(minFontSize = smallest, maxFontSize = style.fontSize),
            style = style,
            maxLines = 1,
        )
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun TypingBar(filling: Filling) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    Surface(tonalElevation = 2.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                state = filling.input,
                modifier = Modifier.weight(1f).focusRequester(focus),
                placeholder = { Text(stringResource(R.string.tools_fill_text)) },
                inputTransformation = {
                    val typed = asCharSequence().toString()
                    val writable = filling.writable(typed)
                    if (writable != typed) replace(0, length, writable)
                },
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                onKeyboardAction = { filling.rest() },
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            FilledIconButton(onClick = filling::rest, Modifier.padding(start = 8.dp)) {
                Icon(Icons.Outlined.Check, stringResource(R.string.done))
            }
        }
    }
}
