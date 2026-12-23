package net.ccbluex.documentmanager.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.ccbluex.documentmanager.R

/** @agent claude-opus-5-5 */
enum class Kind(val key: String, val title: Int, val text: Int, val icon: ImageVector) {
    PHONE("phone", R.string.kind_phone, R.string.kind_phone_text, Icons.Outlined.PhoneAndroid),
    PAPERLESS("paperless", R.string.kind_paperless, R.string.kind_paperless_text, Icons.Outlined.Inventory2),
    SMB("smb", R.string.kind_smb, R.string.kind_smb_text, Icons.Outlined.Dns),
    WEBDAV("webdav", R.string.kind_webdav, R.string.kind_webdav_text, Icons.Outlined.Cloud);

    val connection: Int
        get() = if (this == PHONE) R.string.library_folder else R.string.library_connection

    companion object {
        fun of(key: String): Kind = entries.firstOrNull { it.key == key } ?: PHONE
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun Kinds(onPick: (Kind) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Kind.entries.forEach { kind ->
            OutlinedCard(onClick = { onPick(kind) }, modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    leadingContent = { Icon(kind.icon, null) },
                    supportingContent = { Text(stringResource(kind.text)) },
                ) {
                    Text(stringResource(kind.title))
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun KindDialog(onPick: (Kind) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_add_title)) },
        text = { Kinds(onPick) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
