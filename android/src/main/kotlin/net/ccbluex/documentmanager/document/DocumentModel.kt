package net.ccbluex.documentmanager.document

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.payment.Settlement
import net.ccbluex.documentmanager.payment.contents
import net.ccbluex.documentmanager.pdf.print
import net.ccbluex.documentmanager.scan.isPdf

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class DocumentModel(private val app: App, library: String, id: String) : ViewModel() {
    val shelf: Shelf? = app.shelves.value.firstOrNull { it.library.id == library }

    private val key = MutableStateFlow(id)

    val document: StateFlow<Document?> =
        combine(shelf?.let(app::contents) ?: flowOf(null), key) { contents, id -> contents?.document(id) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, shelf?.contents?.value?.document(id))

    val id: String
        get() = key.value

    var uri by mutableStateOf<Uri?>(null)
        private set

    var isPdf by mutableStateOf(document.value?.isPdf == true)
        private set

    var image by mutableStateOf<ImageBitmap?>(null)
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    private var pending: ByteArray? = null
    private var saving: Job? = null

    init {
        load()
        viewModelScope.launch {
            document.filterNotNull().collect { current -> if (uri != null) shelf?.uri(current)?.let { uri = it } }
        }
    }

    private fun load() {
        val shelf = shelf ?: return run { problem = app.getString(R.string.document_failed) }
        val document = document.value ?: return run { problem = app.getString(R.string.document_failed) }
        viewModelScope.launch {
            try {
                val local = shelf.local(app, document)
                isPdf = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(local)?.use(::isPdf) == true }
                uri = local
                if (!isPdf) image = withContext(Dispatchers.IO) { decode(local) }
            } catch (_: ImageDecoder.DecodeException) {
                problem = app.getString(R.string.document_other_app)
            } catch (e: IOException) {
                problem = describe(app, e)
            } catch (e: SecurityException) {
                problem = describe(app, e)
            }
        }
    }

    private fun decode(uri: Uri): ImageBitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { decoder, info, _ ->
                decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) / 2400).coerceAtLeast(1))
            }
            .asImageBitmap()

    fun markPaid(day: LocalDate?) {
        val shelf = shelf ?: return
        val current = document.value ?: return
        Settlement.of(shelf, current, day).enqueue(app, shelf.library.location)
    }

    fun link(contact: Contact?) = change { it.copy(contact = contact) }

    fun remind(reminder: Reminder?) = change { it.copy(reminder = reminder) }

    private fun change(transform: (Details) -> Details) = attempt {
        val shelf = shelf ?: return@attempt
        val current = document.value ?: return@attempt
        key.value = shelf.update(current, change = transform).id
    }

    fun move(project: List<String>) = attempt {
        val shelf = shelf ?: return@attempt
        val current = document.value ?: return@attempt
        key.value = shelf.move(current, project).id
    }

    fun edited(pdf: ByteArray) {
        pending = pdf
        saving?.cancel()
        saving = viewModelScope.launch {
            delay(2_000)
            try {
                flush()
            } catch (e: IOException) {
                problem = describe(app, e)
            }
        }
    }

    private suspend fun flush() {
        val pdf = pending ?: return
        pending = null
        val shelf = shelf ?: return
        val current = document.value ?: return
        key.value = shelf.update(current, pdf).id
    }

    fun replace(pdf: ByteArray) = attempt {
        val shelf = shelf ?: return@attempt
        val current = document.value ?: return@attempt
        val updated = shelf.update(current, pdf)
        key.value = updated.id
        if (updated.progress == null) load()
    }

    fun delete(done: () -> Unit) = attempt {
        val shelf = shelf ?: return@attempt
        val current = document.value ?: return@attempt
        shelf.delete(current)
        done()
    }

    fun share(context: Context) = attempt {
        val shelf = shelf ?: return@attempt
        val current = document.value ?: return@attempt
        share(context, listOf(shelf.original(app, current) ?: uri ?: shelf.local(app, current)), current.title)
    }

    fun print(context: Context) = attempt {
        val shelf = shelf ?: return@attempt
        val current = document.value ?: return@attempt
        app.pdf.print(context, current.title, pending ?: shelf.read(current))
    }

    private fun attempt(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: IOException) {
                problem = describe(app, e)
            } catch (e: SecurityException) {
                problem = describe(app, e)
            }
        }
    }

    override fun onCleared() {
        if (pending != null) {
            app.scope.launch {
                try {
                    flush()
                } catch (_: IOException) {}
            }
        }
    }
}
