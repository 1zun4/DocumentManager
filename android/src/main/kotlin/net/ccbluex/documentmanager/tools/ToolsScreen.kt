package net.ccbluex.documentmanager.tools

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.print

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun ToolsScreen(
    pdf: ByteArray,
    title: String,
    onResult: (ToolResult) -> Unit,
    onClose: () -> Unit,
    start: Tool? = null,
    page: Int = 0,
) {
    val app = LocalContext.current.applicationContext as Application
    var last by rememberSaveable { mutableStateOf(start) }
    val model =
        viewModel(key = "tools-${System.identityHashCode(pdf)}") {
            ToolsModel(app, listOf(TitledPdf(title, pdf)), page).apply { tool = last }
        }
    val tool = model.tool
    LaunchedEffect(tool) { if (!model.isGoingOn) last = tool }
    val leave = { if (start == null) model.leave() else onClose() }
    BackHandler(enabled = tool != null, onBack = leave)
    when {
        model.lock == Lock.CHECKING -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        model.lock != Lock.OPEN -> PasswordGate(model, onClose)
        tool == null -> ToolList(model, Tool.entries.filter { it.group != null }, onClose)
        else -> {
            val frame =
                Frame(
                    title = toolTitle(model, tool),
                    onBack = leave,
                    onResult = { result ->
                        onResult(result)
                        if (tool !in Tool.forOthers || result !is ToolResult.Share) leave()
                    },
                )
            ToolHost(model, tool, frame)
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun ToolHost(model: ToolsModel, tool: Tool, frame: Frame) {
    when (tool) {
        Tool.ROTATE,
        Tool.REORDER,
        Tool.REMOVE_PAGES -> PagesTool(model, frame)
        Tool.SPLIT -> SplitTool(model, frame)
        Tool.CROP -> CropTool(model, frame)
        Tool.FILL_IN -> FillInTool(model, frame)
        Tool.BLACK_OUT -> BlackoutTool(model, frame)
        Tool.ID_COPY -> IdCopyTool(model, frame)
        Tool.MERGE -> MergeTool(model, frame)
        Tool.COMPARE -> CompareTool(model, frame)
        else -> OptionsTool(model, tool, frame)
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun toolTitle(model: ToolsModel, tool: Tool): String =
    stringResource(if (tool == Tool.PROTECT && model.password != null) R.string.tools_change_password else tool.title)

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolList(model: ToolsModel, tools: List<Tool>, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shown = tools.filter { it != Tool.UNLOCK || model.password != null }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tools_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            val isGrouped = shown.all { it.group != null }
            shown
                .groupBy { it.group }
                .forEach { (group, members) ->
                    group
                        ?.takeIf { isGrouped }
                        ?.let {
                            item(key = it) {
                                Text(
                                    stringResource(it.title),
                                    Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    items(members, key = { it }) { tool ->
                        ListItem(
                            onClick = {
                                when (tool) {
                                    Tool.PRINT -> scope.launch { model.pdf.print(context, model.title, model.document) }
                                    else -> model.tool = tool
                                }
                            },
                            supportingContent = { Text(stringResource(tool.summary)) },
                            leadingContent = { Icon(tool.icon, null) },
                            content = { Text(toolTitle(model, tool)) },
                        )
                    }
                }
        }
    }
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PasswordGate(model: ToolsModel, onClose: () -> Unit) {
    val password = rememberTextFieldState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tools_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.tools_locked), style = MaterialTheme.typography.bodyLarge)
            PasswordField(
                state = password,
                label = stringResource(R.string.tools_password),
                problem = if (model.lock == Lock.WRONG) stringResource(R.string.tools_error_password) else null,
            )
            Button(
                onClick = { model.unlock(password.text.toString()) },
                enabled = password.text.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.tools_password_open))
            }
        }
    }
}
