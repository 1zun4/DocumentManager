package net.ccbluex.documentmanager.lock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.WindowManager.LayoutParams
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app

/** @agent claude-opus-5-6 */
val Context.hasScreenLock: Boolean
    get() = getSystemService<KeyguardManager>()?.isDeviceSecure == true

/** @agent claude-opus-5-6 */
@Composable
fun Lockable(lock: Lock, content: @Composable (isClosed: Boolean) -> Unit) {
    val activity = LocalActivity.current ?: return
    val settings by activity.app.current.collectAsStateWithLifecycle()
    val isLocked = settings?.isLocked == true && activity.hasScreenLock
    val isClosed = isLocked && lock.isClosed
    LaunchedEffect(isLocked) { activity.hideInRecents(isLocked) }
    val hidden = Modifier.drawWithContent {}.clearAndSetSemantics {}
    Box(if (isClosed) hidden else Modifier) { content(isClosed) }
    if (isClosed) LockScreen(lock) { activity.moveTaskToBack(true) }
}

/** @agent claude-opus-5-6 */
private fun Activity.hideInRecents(isHidden: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        setRecentsScreenshotEnabled(!isHidden)
    } else {
        window.setFlags(if (isHidden) LayoutParams.FLAG_SECURE else 0, LayoutParams.FLAG_SECURE)
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun LockScreen(lock: Lock, onLeave: () -> Unit) {
    val context = LocalContext.current
    val title = stringResource(R.string.lock_title)
    val launcher =
        rememberLauncherForActivityResult(StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) lock.open()
        }
    fun ask() {
        val question = context.confirmation(title)
        if (question == null) lock.open() else launcher.launch(question)
    }
    LifecycleResumeEffect(Unit) {
        lock.askOnce(::ask)
        onPauseOrDispose {}
    }
    Dialog(
        onDismissRequest = onLeave,
        properties =
            DialogProperties(
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Button(onClick = ::ask) { Text(stringResource(R.string.lock_open)) }
            }
        }
    }
}

/** @agent claude-opus-5-6 */
@Suppress("DEPRECATION")
private fun Context.confirmation(title: String): Intent? =
    getSystemService<KeyguardManager>()?.createConfirmDeviceCredentialIntent(title, null)
