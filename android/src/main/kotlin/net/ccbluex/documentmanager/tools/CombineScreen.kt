package net.ccbluex.documentmanager.tools

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel

/** @agent claude-opus-5-5 */
@Composable
fun CombineScreen(documents: List<TitledPdf>, onResult: (ToolResult) -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val model = viewModel { ToolsModel(app, documents) }
    val tool = model.tool
    val leave = {
        model.reset()
        model.tool = null
    }
    BackHandler(enabled = tool != null, onBack = leave)
    if (tool == null) {
        ToolList(model, Tool.forSeveral.filter { it != Tool.COMPARE || documents.size == 2 }, onClose)
        return
    }
    val frame =
        Frame(
            title = stringResource(tool.title),
            onBack = leave,
            onResult = { result ->
                onResult(result)
                leave()
            },
        )
    ToolHost(model, tool, frame)
}
