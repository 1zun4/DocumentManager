package net.ccbluex.documentmanager.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import net.ccbluex.documentmanager.Screen
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.home.Saved
import net.ccbluex.documentmanager.library.Messages

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun PdfTools(
    library: String,
    ids: List<String>,
    start: Tool?,
    page: Int,
    open: (Screen) -> Unit,
    back: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val model = viewModel { ToolDocuments(app, library, ids) }
    val snackbar = remember { SnackbarHostState() }
    Messages(model, snackbar)
    Saved(snackbar, open)

    fun handle(result: ToolResult) = model.handle(result, context)

    Box(Modifier.fillMaxSize(), Alignment.Center) {
        val pdfs = model.pdfs
        when {
            pdfs == null -> CircularProgressIndicator()
            pdfs.isEmpty() -> LaunchedEffect(Unit) { back() }
            pdfs.size == 1 ->
                ToolsScreen(
                    pdf = pdfs.single().pdf,
                    title = pdfs.single().title,
                    onResult = ::handle,
                    onClose = back,
                    start = start,
                    page = page,
                )
            else -> CombineScreen(pdfs, ::handle, back)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}
