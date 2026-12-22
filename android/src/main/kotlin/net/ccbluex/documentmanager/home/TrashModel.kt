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
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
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

    fun restore(document: Document) = attempt { shelf ->
        val back = shelf.restore(document)
        val current = shelf.contents.value?.document(document.id.take(36))
        restored =
            if (document.isEarlierVersion && current != null) {
                val title =
                    document.title.takeIf { it != current.title }
                        ?: app.getString(R.string.trash_earlier_title, document.title)
                shelf.update(back) { it.copy(title = title, payment = null, reminder = null) }
            } else {
                back
            }
        documents = shelf.trash()
    }

    fun forget() {
        restored = null
    }

    fun pages(document: Document): Flow<Bitmap> = flow {
        val bytes = shelf()?.read(document) ?: return@flow
        if (document.isPdf) {
            emitAll(app.pdf.pages(bytes, 1080).take(3))
        } else {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { emit(it) }
        }
    }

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
