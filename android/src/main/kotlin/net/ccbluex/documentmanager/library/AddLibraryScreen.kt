package net.ccbluex.documentmanager.library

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.DocumentGoneException
import net.ccbluex.documentmanager.archive.DocumentTree
import net.ccbluex.documentmanager.archive.DocumentsMissingException
import net.ccbluex.documentmanager.archive.TooLargeException
import net.ccbluex.documentmanager.isFull
import net.ccbluex.documentmanager.isReadableByOthers
import net.ccbluex.documentmanager.paperless.Paperless
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddLibraryScreen(kind: String, done: () -> Unit, back: () -> Unit) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val type = Kind.of(kind)
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun connect(make: suspend () -> Library) {
        scope.launch {
            busy = true
            problem =
                try {
                    val library = make()
                    val archive = app.archive(library) ?: throw IOException(app.getString(R.string.library_unavailable))
                    archive.load()
                    app.add(library)
                    done()
                    null
                } catch (e: IOException) {
                    reason(app, e)
                } catch (e: SecurityException) {
                    e.message ?: app.getString(R.string.library_unavailable)
                }
            busy = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(type.title)) },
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
            Text(
                stringResource(type.text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (type) {
                Kind.PHONE -> PhoneForm(busy) { uri -> connect { phone(app, uri) } }
                Kind.PAPERLESS ->
                    PaperlessForm(busy) { address, user, secret, isToken ->
                        connect { paperless(app, address, user, secret, isToken) }
                    }
                Kind.SMB ->
                    SmbForm(busy) { location ->
                        connect {
                            Library(id(), location.folder.substringAfterLast('/').ifEmpty { location.share }, location)
                        }
                    }
                Kind.WEBDAV ->
                    WebDavForm(busy) { location ->
                        val address = location.url.toUri()
                        connect { Library(id(), address.lastPathSegment ?: address.host.orEmpty(), location) }
                    }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun PhoneForm(busy: Boolean, onPicked: (Uri) -> Unit) {
    val pick = rememberFolderPicker(onPicked)
    Button(onClick = pick, enabled = !busy) { Text(stringResource(R.string.welcome_choose)) }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun PaperlessForm(busy: Boolean, onConnect: (String, String, String, Boolean) -> Unit) {
    val address = rememberTextFieldState("https://")
    val user = rememberTextFieldState()
    val secret = rememberTextFieldState()
    var isToken by rememberSaveable { mutableStateOf(false) }
    WebAddress(address, R.string.setup_address)
    if (!isToken) Field(user, R.string.setup_username)
    OutlinedSecureTextField(
        state = secret,
        label = { Text(stringResource(if (isToken) R.string.setup_token else R.string.setup_password)) },
        modifier = Modifier.fillMaxWidth(),
    )
    TextButton(onClick = { isToken = !isToken }) {
        Text(stringResource(if (isToken) R.string.setup_use_login else R.string.setup_use_token))
    }
    Button(
        onClick = { onConnect(address.text.toString(), user.text.toString(), secret.text.toString(), isToken) },
        enabled = !busy && address.isFilled && secret.text.isNotEmpty(),
    ) {
        Text(stringResource(R.string.setup_connect))
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun SmbForm(busy: Boolean, onConnect: (Location.Smb) -> Unit) {
    val address = rememberTextFieldState()
    val share = rememberTextFieldState()
    val folder = rememberTextFieldState()
    val user = rememberTextFieldState()
    val password = rememberTextFieldState()
    val domain = rememberTextFieldState()
    Field(address, R.string.smb_address, KeyboardType.Uri)
    Field(share, R.string.smb_share)
    Field(folder, R.string.smb_folder)
    Field(user, R.string.setup_username)
    OutlinedSecureTextField(
        state = password,
        label = { Text(stringResource(R.string.setup_password)) },
        modifier = Modifier.fillMaxWidth(),
    )
    Field(domain, R.string.smb_domain)
    Button(
        onClick = {
            val text = address.text.toString().trim().removePrefix("smb://")
            onConnect(
                Location.Smb(
                    host = text.substringBefore(':'),
                    port = text.substringAfter(':', "445").toIntOrNull() ?: 445,
                    share = share.text.toString().trim('/', ' '),
                    folder = folder.text.toString().trim('/', ' '),
                    user = user.text.toString().trim(),
                    password = password.text.toString(),
                    domain = domain.text.toString().trim(),
                )
            )
        },
        enabled = !busy && address.text.isNotBlank() && share.text.isNotBlank(),
    ) {
        Text(stringResource(R.string.setup_connect))
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun WebDavForm(busy: Boolean, onConnect: (Location.WebDav) -> Unit) {
    val address = rememberTextFieldState("https://")
    val user = rememberTextFieldState()
    val password = rememberTextFieldState()
    WebAddress(address, R.string.webdav_address)
    Field(user, R.string.setup_username)
    OutlinedSecureTextField(
        state = password,
        label = { Text(stringResource(R.string.setup_password)) },
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = {
            val url = address.text.toString().trim().let { if (it.endsWith('/')) it else "$it/" }
            onConnect(Location.WebDav(url, user.text.toString().trim(), password.text.toString()))
        },
        enabled = !busy && address.isFilled,
    ) {
        Text(stringResource(R.string.setup_connect))
    }
}

/** @agent claude-opus-5-6 */
private val TextFieldState.isFilled: Boolean
    get() = text.toString().substringAfter("://").isNotBlank()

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

/** @agent claude-opus-5-5 */
@Composable
fun rememberFolderPicker(onPicked: (Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            onPicked(uri)
        }
    return {
        launcher.launch(
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")
        )
    }
}

/** @agent claude-opus-5-5 */
private fun phone(app: App, uri: Uri): Library =
    Library(id(), DocumentTree(app, uri).name, Location.Phone(uri.toString()))

/** @agent claude-opus-5-5 */
private suspend fun paperless(app: App, address: String, user: String, secret: String, isToken: Boolean): Library {
    val url = Paperless.baseUrl(address)
    val token = if (isToken) secret.trim() else Paperless.signIn(url, user.trim(), secret, app.http)
    return Library(id(), app.getString(R.string.kind_paperless), Location.Paperless(url, token))
}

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
        e is DocumentsMissingException ->
            app.resources.getQuantityString(R.plurals.library_missing_documents, e.count, e.count)
        e is FileNotFoundException -> app.getString(R.string.library_missing_folder)
        else -> app.getString(R.string.library_unavailable)
    }

/** @agent claude-opus-5-6 */
private fun reason(app: App, e: IOException): String {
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
