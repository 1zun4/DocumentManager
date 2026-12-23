package net.ccbluex.documentmanager.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.Constraints
import androidx.work.NetworkType
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.limitedWifi

/** @agent claude-opus-5-6 */
@Composable
fun StillReading(shelf: Shelf, count: Int) {
    val app = LocalContext.current.app
    if (count == 0) return
    val missing by remember(shelf) { app.backlog.waitsFor(shelf) }.collectAsStateWithLifecycle(null)
    val text = pluralStringResource(R.plurals.search_unread, count, count)
    val hint = hint(missing)
    Notice(if (hint == null) text else "$text ${stringResource(hint)}")
}

/** @agent claude-opus-5-6 */
@Composable
fun hint(missing: Constraints?): Int? {
    val context = LocalContext.current
    val isLimited by remember(context) { context.limitedWifi() }.collectAsStateWithLifecycle(false)
    if (missing == null) return null
    val isRemote = missing.requiredNetworkType != NetworkType.NOT_REQUIRED
    return when {
        isRemote && isLimited -> R.string.search_unread_limited
        missing.requiresCharging() && isRemote -> R.string.search_unread_charging_wifi
        missing.requiresCharging() -> R.string.search_unread_charging
        isRemote -> R.string.search_unread_wifi
        else -> null
    }
}
