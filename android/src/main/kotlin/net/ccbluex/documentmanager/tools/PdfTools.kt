package net.ccbluex.documentmanager.tools

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import net.ccbluex.documentmanager.app

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun PdfTools(library: String, ids: List<String>, start: Tool?, back: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val model = viewModel { ToolDocuments(app, library, ids) }
    val message = model.message
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        Toast.makeText(context, message.text, Toast.LENGTH_LONG).show()
        model.message = null
    }

    fun handle(result: ToolResult) = model.handle(result, context)

    val pdfs = model.pdfs
    when {
        pdfs == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        pdfs.isEmpty() -> LaunchedEffect(Unit) { back() }
        pdfs.size == 1 -> ToolsScreen(pdfs.single().pdf, pdfs.single().title, ::handle, back, start)
        else -> CombineScreen(pdfs, ::handle, back)
    }
}
