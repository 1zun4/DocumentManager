package net.ccbluex.documentmanager.library

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.ccbluex.documentmanager.archive.Elsewhere
import net.ccbluex.documentmanager.archive.Shelf

/** @agent claude-opus-5-6 */
val LocalElsewhere: ProvidableCompositionLocal<Elsewhere> = compositionLocalOf { Elsewhere() }

/** @agent claude-opus-5-6 */
@Composable
fun Marked(shelf: Shelf?, content: @Composable () -> Unit) {
    val elsewhere = shelf?.elsewhere?.collectAsStateWithLifecycle()?.value ?: Elsewhere()
    CompositionLocalProvider(LocalElsewhere provides elsewhere, content)
}

/** @agent claude-opus-5-6 */
@Composable
fun Mark(description: Int) {
    val line = with(LocalDensity.current) { LocalTextStyle.current.lineHeight.toDp() }
    Icon(
        Icons.Outlined.CloudDownload,
        stringResource(description),
        Modifier.padding(end = 4.dp).size(16.dp, line),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
