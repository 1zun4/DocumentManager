package net.ccbluex.documentmanager.library

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.AccessDeniedException
import java.util.UUID
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.DocumentElsewhereException
import net.ccbluex.documentmanager.archive.DocumentGoneException
import net.ccbluex.documentmanager.archive.DocumentTree
import net.ccbluex.documentmanager.archive.DocumentsMissingException
import net.ccbluex.documentmanager.archive.FolderArchive
import net.ccbluex.documentmanager.archive.TooLargeException
import net.ccbluex.documentmanager.canKeepPassword
import net.ccbluex.documentmanager.isFull
import net.ccbluex.documentmanager.isReadableByOthers
import net.ccbluex.documentmanager.lock.LocalIsClosed
import net.ccbluex.documentmanager.paperless.Paperless
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-5 */
@Composable
fun AddLibraryScreen(kind: String, done: () -> Unit, back: () -> Unit) = LibraryForm(Kind.of(kind), null, done, back)

/** @agent claude-opus-5-6 */
@Composable
fun SignInScreen(id: String, done: () -> Unit, back: () -> Unit) {
    val settings by LocalContext.current.app.current.collectAsStateWithLifecycle()
    val library = remember(settings == null) { settings?.libraries?.firstOrNull { it.id == id } } ?: return
    LibraryForm(library.location.kind, library, done, back)
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryForm(type: Kind, current: Library?, done: () -> Unit, back: () -> Unit) {
    val app = LocalContext.current.app
    val model = viewModel { SignInModel(app, current) }
    LaunchedEffect(model.isDone) { if (model.isDone) done() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (current == null) type.title else type.connection)) },
                navigationIcon = {
                    IconButton(onClick = back) {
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
            if (current == null || type == Kind.PHONE) {
                Text(
                    current?.location?.summary ?: stringResource(type.text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Fields(type, current, model, back)
            if (model.isBusy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                model.folder?.let { Reading(it) }
            }
            model.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    val elsewhere = model.elsewhere?.takeUnless { LocalIsClosed.current }
    if (elsewhere != null) ElsewhereDialog(elsewhere.missing, onMove = model::move, onStay = model::stay)
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Fields(type: Kind, current: Library?, model: SignInModel, back: () -> Unit) {
    val app = LocalContext.current.app
    val busy = model.isBusy
    when (type) {
        Kind.PHONE -> PhoneForm(model, isNew = current == null, back)
        Kind.PAPERLESS ->
            PaperlessForm(busy, current?.location as? Location.Paperless) { made ->
                model.connect { Library(id(), app.getString(R.string.kind_paperless), made(app)) }
            }
        Kind.SMB ->
            SmbForm(busy, current?.location as? Location.Smb) { location ->
                model.connect {
                    Library(id(), location.folder.substringAfterLast('/').ifEmpty { location.share }, location)
                }
            }
        Kind.WEBDAV ->
            WebDavForm(busy, current?.location as? Location.WebDav) { location ->
                val address = location.url.toUri()
                model.connect { Library(id(), address.lastPathSegment ?: address.host.orEmpty(), location) }
            }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun ElsewhereDialog(missing: Int, onMove: () -> Unit, onStay: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text(pluralStringResource(R.plurals.library_elsewhere_title, missing, missing)) },
        text = { Text(stringResource(R.string.library_elsewhere_text)) },
        confirmButton = { TextButton(onMove) { Text(stringResource(R.string.library_elsewhere_use)) } },
        dismissButton = { TextButton(onStay) { Text(stringResource(R.string.cancel)) } },
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun Reading(folder: FolderArchive) {
    val count by folder.found.collectAsStateWithLifecycle()
    Text(
        pluralStringResource(R.plurals.setup_found, count, count).takeIf { count > 0 }
            ?: stringResource(R.string.setup_reading),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun PhoneForm(model: SignInModel, isNew: Boolean, back: () -> Unit) {
    val app = LocalContext.current.app
    val isClosed = LocalIsClosed.current
    var wasAsked by rememberSaveable { mutableStateOf(!isNew) }
    val pick =
        rememberFolderPicker(onFail = model::fail) { uri ->
            if (uri != null) model.connect { phone(app, uri) } else if (isNew) back()
        }
    LaunchedEffect(isClosed) {
        if (isClosed || wasAsked) return@LaunchedEffect
        wasAsked = true
        pick()
    }
    if (!model.isBusy) Button(onClick = pick) { Text(stringResource(R.string.welcome_choose)) }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun PaperlessForm(
    busy: Boolean,
    current: Location.Paperless?,
    onConnect: (suspend (App) -> Location.Paperless) -> Unit,
) {
    val address = rememberTextFieldState(current?.url ?: "https://")
    val user = rememberTextFieldState(current?.user.orEmpty())
    val secret = rememberTextFieldState()
    var isToken by rememberSaveable { mutableStateOf(false) }
    val text = address.text.toString()
    val name = user.text.toString().trim()
    val kept = current?.takeIf { (isToken || it.user == name) && canKeepPassword(it.url, text) }
    WebAddress(address, R.string.setup_address)
    if (!isToken) Field(user, R.string.setup_username)
    Secret(secret, if (isToken) R.string.setup_token else R.string.setup_password, isKept = kept != null)
    TextButton(onClick = { isToken = !isToken }) {
        Text(stringResource(if (isToken) R.string.setup_use_login else R.string.setup_use_token))
    }
    Button(
        onClick = {
            val typed = secret.text.toString()
            onConnect { app ->
                val url = Paperless.baseUrl(text)
                when {
                    typed.isEmpty() && kept != null -> kept.copy(url = url)
                    isToken -> Location.Paperless(url, typed.trim())
                    else -> Location.Paperless(url, Paperless.signIn(url, name, typed, app.http), name)
                }
            }
        },
        enabled = !busy && address.isFilled && (secret.text.isNotEmpty() || kept != null),
    ) {
        Text(stringResource(R.string.setup_connect))
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun SmbForm(busy: Boolean, current: Location.Smb?, onConnect: (Location.Smb) -> Unit) {
    val address = rememberTextFieldState(current?.run { if (port == 445) host else "$host:$port" }.orEmpty())
    val share = rememberTextFieldState(current?.share.orEmpty())
    val folder = rememberTextFieldState(current?.folder.orEmpty())
    val user = rememberTextFieldState(current?.user.orEmpty())
    val password = rememberTextFieldState()
    val domain = rememberTextFieldState(current?.domain.orEmpty())
    val text = address.text.toString().trim().removePrefix("smb://")
    val host = text.takeWhile { it.isLetterOrDigit() || it in "-._" }
    val name = user.text.toString().trim()
    val kept = current?.takeIf { it.user == name }?.let { it.password.keptFor(it.host, host) }
    Field(address, R.string.smb_address, KeyboardType.Uri)
    Field(share, R.string.smb_share)
    Field(folder, R.string.smb_folder)
    Field(user, R.string.setup_username)
    Secret(password, R.string.setup_password, isKept = kept != null)
    Field(domain, R.string.smb_domain)
    Button(
        onClick = {
            onConnect(
                Location.Smb(
                    host = host,
                    port = text.substringAfter(':', "445").toIntOrNull() ?: 445,
                    share = share.text.toString().trim('/', ' '),
                    folder = folder.text.toString().trim('/', ' '),
                    user = name,
                    password = password.typed ?: kept.orEmpty(),
                    domain = domain.text.toString().trim(),
                )
            )
        },
        enabled =
            !busy &&
                address.text.isNotBlank() &&
                share.text.isNotBlank() &&
                (current == null || kept != null || password.typed != null),
    ) {
        Text(stringResource(R.string.setup_connect))
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun WebDavForm(busy: Boolean, current: Location.WebDav?, onConnect: (Location.WebDav) -> Unit) {
    val address = rememberTextFieldState(current?.url ?: "https://")
    val user = rememberTextFieldState(current?.user.orEmpty())
    val password = rememberTextFieldState()
    val url = address.text.toString().trim().let { if (it.endsWith('/')) it else "$it/" }
    val name = user.text.toString().trim()
    val kept = current?.takeIf { it.user == name }?.let { it.password.keptFor(it.url, url) }
    WebAddress(address, R.string.webdav_address)
    Field(user, R.string.setup_username)
    Secret(password, R.string.setup_password, isKept = kept != null)
    Button(
        onClick = { onConnect(Location.WebDav(url, name, password.typed ?: kept.orEmpty())) },
        enabled = !busy && address.isFilled && (current == null || kept != null || password.typed != null),
    ) {
        Text(stringResource(R.string.setup_connect))
    }
}

/** @agent claude-opus-5-6 */
private val TextFieldState.isFilled: Boolean
    get() = text.toString().substringAfter("://").isNotBlank()

/** @agent claude-opus-5-6 */
private fun String.keptFor(old: String, new: String): String? = takeIf { it.isEmpty() || canKeepPassword(old, new) }

/** @agent claude-opus-5-6 */
private val TextFieldState.typed: String?
    get() = text.toString().ifEmpty { null }

/** @agent claude-opus-5-6 */
@Composable
private fun Secret(state: TextFieldState, label: Int, isKept: Boolean) {
    OutlinedSecureTextField(
        state = state,
        label = { Text(stringResource(label)) },
        supportingText = if (isKept) ({ Text(stringResource(R.string.setup_kept)) }) else null,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** @agent claude-opus-5-6 */
@Composable
private fun WebAddress(state: TextFieldState, label: Int) {
    val warning = stringResource(R.string.setup_readable).takeIf { isReadableByOthers(state.text.toString()) }
    Field(state, label, KeyboardType.Uri, warning)
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Field(
    state: TextFieldState,
    label: Int,
    keyboard: KeyboardType = KeyboardType.Text,
    warning: String? = null,
) {
    OutlinedTextField(
        state = state,
        label = { Text(stringResource(label)) },
        supportingText = warning?.let { { Text(it) } },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun rememberFolderPicker(onFail: (Int) -> Unit, onPicked: (Uri?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                if (uri != null) context.contentResolver.takePersistableUriPermission(uri, flags)
                onPicked(uri)
            } catch (_: SecurityException) {
                onFail(R.string.setup_not_allowed)
            }
        }
    return {
        try {
            launcher.launch(
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")
            )
        } catch (_: ActivityNotFoundException) {
            onFail(R.string.setup_no_picker)
        }
    }
}

/** @agent claude-opus-5-5 */
private fun phone(app: App, uri: Uri): Library =
    Library(id(), DocumentTree(app, uri).name, Location.Phone(uri.toString()))

/** @agent claude-opus-5-5 */
private fun id(): String = UUID.randomUUID().toString()

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
fun describe(app: App, e: Exception): String =
    when {
        e is IOException && app.isFull(e) -> app.getString(R.string.storage_full)
        e is StillWorkingException -> app.getString(R.string.server_working)
        e is ServiceException && e.refusal != null -> app.getString(e.refusal.text)
        e is ServiceException && e.isRejectedKey -> app.getString(R.string.setup_wrong_login)
        e is UnknownHostException || e is ConnectException -> app.getString(R.string.setup_unreachable)
        e is TooLargeException -> app.getString(R.string.tools_error_memory)
        e is DocumentGoneException -> app.getString(R.string.document_gone)
        e is DocumentElsewhereException -> app.getString(R.string.document_elsewhere)
        e is DocumentsMissingException ->
            app.resources.getQuantityString(R.plurals.library_missing_documents, e.count, e.count)
        e is FileNotFoundException -> app.getString(R.string.library_missing_folder)
        e is AccessDeniedException -> app.getString(R.string.library_lost)
        else -> app.getString(R.string.library_unavailable)
    }

/** @agent claude-opus-5-6 */
fun reason(app: App, e: IOException): String {
    val isUnanswered =
        generateSequence<Throwable>(e) { it.cause }
            .any { it is UnknownHostException || it is SocketException || it is SocketTimeoutException }
    return if (isUnanswered) app.getString(R.string.setup_unreachable) else describe(app, e)
}

/** @agent claude-opus-5-6 */
private val Refusal?.text: Int
    get() =
        when (this) {
            Refusal.DUPLICATE -> R.string.refused_duplicate
            Refusal.TOO_LARGE -> R.string.refused_too_large
            Refusal.NOT_ALLOWED -> R.string.refused_not_allowed
            Refusal.FULL -> R.string.refused_full
            Refusal.ADDRESS -> R.string.refused_address
            Refusal.OTHER,
            null -> R.string.refused
        }
