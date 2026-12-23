package net.ccbluex.documentmanager.settings

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.library.KindDialog
import net.ccbluex.documentmanager.library.icon
import net.ccbluex.documentmanager.lock.hasScreenLock
import net.ccbluex.documentmanager.payment.BankChooser
import net.ccbluex.documentmanager.payment.installedApps

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(open: (Screen) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val settings by app.current.collectAsStateWithLifecycle()
    val current = settings ?: return
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    fun save(change: (Settings) -> Settings) = scope.launch { app.settings.updateData(change) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState())) {
            Section(stringResource(R.string.settings_libraries))
            current.libraries.forEach { library ->
                ListItem(
                    onClick = { open(Screen.EditLibrary(library.id)) },
                    leadingContent = { Icon(library.location.icon, null) },
                    supportingContent = { Text(library.location.summary) },
                ) {
                    Text(library.name.ifBlank { stringResource(R.string.home_title) })
                }
            }
            ListItem(onClick = { adding = true }, leadingContent = { Icon(Icons.Outlined.Add, null) }) {
                Text(stringResource(R.string.library_add))
            }
            Section(stringResource(R.string.settings_sorting))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.settings_sorting_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Key(stringResource(R.string.settings_gemini), current.geminiKey) { key ->
                    save { it.copy(geminiKey = key) }
                }
                Key(stringResource(R.string.settings_claude), current.anthropicKey) { key ->
                    save { it.copy(anthropicKey = key) }
                }
                Key(stringResource(R.string.settings_openai), current.openAiKey) { key ->
                    save { it.copy(openAiKey = key) }
                }
            }
            Section(stringResource(R.string.settings_bank))
            val bank =
                remember(current.bankApp) {
                    installedApps(context).firstOrNull { it.packageName == current.bankApp }?.label
                }
            ListItem(onClick = { choosing = true }) { Text(bank ?: stringResource(R.string.settings_bank_none)) }
            Section(stringResource(R.string.settings_lock))
            LockSwitch(current.isLocked) { isLocked ->
                app.lock.open()
                save { it.copy(isLocked = isLocked) }
            }
            val passwords = current.pdfPasswords.size
            if (passwords > 0) {
                Section(stringResource(R.string.settings_passwords))
                ListItem(
                    trailingContent = {
                        TextButton(onClick = { save { it.copy(pdfPasswords = emptyList()) } }) {
                            Text(stringResource(R.string.settings_passwords_forget))
                        }
                    }
                ) {
                    Text(pluralStringResource(R.plurals.settings_passwords_count, passwords, passwords))
                }
            }
        }
    }
    if (adding) {
        KindDialog(
            onPick = {
                adding = false
                open(Screen.AddLibrary(it.key))
            },
            onDismiss = { adding = false },
        )
    }
    if (choosing) {
        BankChooser(onDismiss = { choosing = false }) { chosen ->
            choosing = false
            save { it.copy(bankApp = chosen) }
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun LockSwitch(isLocked: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    var isPossible by remember { mutableStateOf(context.hasScreenLock) }
    LifecycleResumeEffect(Unit) {
        isPossible = context.hasScreenLock
        onPauseOrDispose {}
    }
    val isOn = isLocked && isPossible
    ListItem(
        modifier = Modifier.toggleable(isOn, isPossible, Role.Switch, onValueChange = onChange),
        supportingContent = {
            Text(stringResource(if (isPossible) R.string.settings_lock_hint else R.string.settings_lock_missing))
        },
        trailingContent = { Switch(isOn, onCheckedChange = null, enabled = isPossible) },
    ) {
        Text(stringResource(R.string.settings_lock_ask))
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Section(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
    )
}

/** @agent claude-opus-5-5 */
@Composable
private fun Key(label: String, value: String, onChange: (String) -> Unit) {
    val state = rememberTextFieldState(value)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString().trim() }.drop(1).collect(onChange)
    }
    OutlinedSecureTextField(state = state, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
}

/** @agent claude-opus-5-5 */
private val Location.summary: String
    get() =
        when (this) {
            is Location.Phone -> Uri.decode(uri).substringAfterLast(":")
            is Location.Paperless -> url
            is Location.Smb -> listOf(host, share, folder).filter { it.isNotBlank() }.joinToString("/")
            is Location.WebDav -> url
        }
