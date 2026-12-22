package net.ccbluex.documentmanager.tools

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.StillWorkingException
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.document.share
import net.ccbluex.documentmanager.library.describe

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun PdfTools(library: String, ids: List<String>, back: () -> Unit, moved: (String, String) -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val shelf = remember(library) { app.shelves.value.firstOrNull { it.library.id == library } }
    var documents by remember { mutableStateOf(ids.mapNotNull { shelf?.contents?.value?.document(it) }) }
    val loaded by
        produceState<List<TitledPdf>?>(null, shelf) {
            value =
                try {
                    documents.mapNotNull { document -> shelf?.read(document)?.let { TitledPdf(document.title, it) } }
                } catch (e: IOException) {
                    Toast.makeText(context, describe(app, e), Toast.LENGTH_LONG).show()
                    emptyList()
                }
        }

    suspend fun store(result: ToolResult) {
        val shelf = shelf ?: return
        when (result) {
            is ToolResult.Replace -> {
                val old = documents.singleOrNull() ?: return
                val new = shelf.update(old, result.pdf)
                documents = listOf(new)
                if (new.id != old.id) withContext(Dispatchers.Main) { moved(old.id, new.id) }
            }
            is ToolResult.SaveAsNew -> {
                val source = documents.firstOrNull() ?: return
                result.documents.forEach { made ->
                    val key = UUID.randomUUID().toString()
                    val details = details(source, made.title)
                    try {
                        shelf.save(source.project, details, made.pdf, key)
                    } catch (e: StillWorkingException) {
                        app.outbox.add(shelf.library.id, source.project, details, made.pdf, key, e)
                    }
                }
            }
            is ToolResult.Share -> {
                val folder = File(app.cacheDir, "shared/tools").apply { mkdirs() }
                val uris =
                    result.files.map { (name, bytes) ->
                        val file = File(folder, name).apply { writeBytes(bytes) }
                        FileProvider.getUriForFile(app, "${app.packageName}.files", file)
                    }
                withContext(Dispatchers.Main) { share(context, uris) }
            }
        }
    }

    fun handle(result: ToolResult) {
        app.scope.launch {
            try {
                store(result)
            } catch (e: IOException) {
                withContext(Dispatchers.Main) { Toast.makeText(app, describe(app, e), Toast.LENGTH_LONG).show() }
            }
        }
    }

    val pdfs = loaded
    when {
        pdfs == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        pdfs.isEmpty() -> LaunchedEffect(Unit) { back() }
        pdfs.size == 1 -> ToolsScreen(pdfs.single().pdf, pdfs.single().title, ::handle, back)
        else -> CombineScreen(pdfs, ::handle, back)
    }
}

/** @agent claude-opus-5-5 */
private fun details(source: Document, title: String): Details =
    Details(
        title = title,
        created = source.details.created,
        correspondent = source.details.correspondent,
        type = source.details.type,
    )
