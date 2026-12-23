package net.ccbluex.documentmanager.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServicesScreen(back: () -> Unit) {
    val app = LocalContext.current.app
    val settings by app.current.collectAsStateWithLifecycle()
    val current = settings ?: return
    val scope = rememberCoroutineScope()
    fun save(change: (Settings) -> Settings) = scope.launch { app.settings.updateData(change) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_services)) },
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
    }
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
