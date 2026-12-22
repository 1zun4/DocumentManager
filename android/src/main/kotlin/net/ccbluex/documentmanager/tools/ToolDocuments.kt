package net.ccbluex.documentmanager.tools

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.document.handOut
import net.ccbluex.documentmanager.document.share
import net.ccbluex.documentmanager.library.LibraryModel
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.settings.Location

/** @agent claude-opus-5-6 */
class ToolDocuments(app: App, library: String, private val ids: List<String>) : LibraryModel(app, library) {
    var pdfs by mutableStateOf<List<TitledPdf>?>(null)
        private set

    private var sources = emptyList<Document>()
    private var size = 0L

    init {
        viewModelScope.launch {
            pdfs =
                try {
                    opening.await()?.let { load(it) }.orEmpty()
                } catch (e: IOException) {
                    app.tell(describe(app, e))
                    emptyList()
                } catch (_: OutOfMemoryError) {
                    app.tell(app.getString(R.string.tools_error_memory))
                    emptyList()
                }
        }
    }

    private suspend fun load(shelf: Shelf): List<TitledPdf> {
        sources = ids.mapNotNull { shelf.find(it) }
        val loaded = sources.map { source ->
            shelf.check(source.id)
            TitledPdf(source.title, shelf.read(source))
        }
        size = loaded.singleOrNull()?.pdf?.size?.toLong() ?: 0
        return loaded
    }

    fun handle(result: ToolResult, context: Context) = attempt { shelf ->
        val source = sources.firstOrNull() ?: return@attempt
        when (result) {
            is ToolResult.Replace -> {
                shelf.rewrite(source, size) { it.writeBytes(result.pdf) }
                size = result.pdf.size.toLong()
            }
            is ToolResult.SaveAsNew -> result.documents.forEach { save(shelf, source, it) }
            is ToolResult.Share ->
                share(context, result.files.map { (name, bytes) -> handOut(app, name) { it.writeBytes(bytes) } })
        }
    }

    private suspend fun save(shelf: Shelf, source: Document, made: TitledPdf) {
        val details =
            Details(
                title = made.title,
                created = source.details.created,
                correspondent = source.details.correspondent,
                type = source.details.type,
            )
        val key = UUID.randomUUID().toString()
        try {
            shelf.save(source.project, details, made.pdf, key)
        } catch (e: IOException) {
            if (shelf.library.location is Location.Phone) throw e
            app.outbox.add(shelf.library.id, source.project, details, made.pdf, key, e)
        }
    }
}
