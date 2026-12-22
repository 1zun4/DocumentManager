package net.ccbluex.documentmanager.project

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Project

/** @agent claude-opus-5-5 */
@Composable
fun MoveDialog(projects: List<Project>, current: List<String>?, onMove: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var creating by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val parent = creating
    if (parent != null) {
        val name = rememberTextFieldState()
        AlertDialog(
            onDismissRequest = { creating = null },
            title = { Text(stringResource(R.string.review_project_new_title)) },
            text = {
                Column {
                    if (parent.isNotEmpty()) Text(parent.joinToString(" / "))
                    OutlinedTextField(
                        state = name,
                        label = { Text(stringResource(R.string.review_project_name)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { onMove(parent + name.text.toString().trim()) },
                    enabled = name.text.isNotBlank(),
                ) {
                    Text(stringResource(R.string.create))
                }
            },
            dismissButton = { TextButton(onClick = { creating = null }) { Text(stringResource(R.string.cancel)) } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.move_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    ListItem(
                        onClick = { onMove(emptyList()) },
                        enabled = current != emptyList<String>(),
                        leadingContent = { Icon(Icons.Outlined.Home, null) },
                    ) {
                        Text(stringResource(R.string.home_loose))
                    }
                }
                items(projects, key = { it.label }) { project ->
                    ListItem(
                        onClick = { onMove(project.path) },
                        enabled = project.path != current,
                        leadingContent = { Icon(Icons.Outlined.Folder, null) },
                    ) {
                        Text(project.label)
                    }
                }
                item {
                    ListItem(
                        onClick = { creating = current.orEmpty() },
                        leadingContent = { Icon(Icons.Outlined.CreateNewFolder, null) },
                    ) {
                        Text(stringResource(R.string.review_project_new))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
