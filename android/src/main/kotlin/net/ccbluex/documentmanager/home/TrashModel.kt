package net.ccbluex.documentmanager.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.pdf.pages

/** @agent claude-opus-5-6 */
class TrashModel(private val app: App, private val library: String) : ViewModel() {
    var documents by mutableStateOf<List<Document>?>(null)
        private set

    var restored by mutableStateOf<Document?>(null)
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    fun load() = attempt { documents = it.trash() }

    fun isReplaced(document: Document): Boolean =
        app.shelves.value.firstOrNull { it.library.id == library }?.document(document.earlierOf.orEmpty()) != null

    fun restore(document: Document) = attempt { shelf ->
        restored = if (isReplaced(document)) shelf.putNext(document) else shelf.restore(document)
        documents = shelf.trash()
    }

    fun putBack(version: Document) = attempt { shelf ->
        restored = shelf.putBack(version)
        documents = shelf.trash()
    }

    fun forget() {
        restored = null
    }

    fun pages(document: Document): Flow<Bitmap> = flow { shelf()?.let { emitAll(it.pages(app, document)) } }

    private suspend fun shelf(): Shelf? = app.shelves().firstOrNull { it.library.id == library }

    private fun attempt(block: suspend (Shelf) -> Unit) {
        viewModelScope.launch {
            problem =
                try {
                    shelf()?.let { block(it) }
                    null
                } catch (e: IOException) {
                    describe(app, e)
                }
        }
    }
}

/** @agent claude-opus-5-6 */
fun Shelf.pages(app: App, document: Document): Flow<Bitmap> = flow {
    val bytes = read(document)
    if (document.isPdf) {
        emitAll(app.pdf.pages(bytes, 1080).take(3))
    } else {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { emit(it) }
    }
}
