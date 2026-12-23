package net.ccbluex.documentmanager.document

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Basis
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.DocumentGoneException
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.archive.changes
import net.ccbluex.documentmanager.archive.isHeld
import net.ccbluex.documentmanager.home.pages
import net.ccbluex.documentmanager.library.LibraryModel
import net.ccbluex.documentmanager.library.Message
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.payment.Settlement
import net.ccbluex.documentmanager.payment.contents
import net.ccbluex.documentmanager.pdf.print
import net.ccbluex.documentmanager.scan.isPdf

/** @agent claude-opus-5-6 */
data class Version(val stamp: String, val waiting: String?)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DocumentModel(app: App, library: String, private val key: String) : LibraryModel(app, library) {
    private val listed =
        shelf.filterNotNull().flatMapLatest { shelf ->
            combine(app.contents(shelf), shelf.renewed) { contents, _ -> shelf.document(key, contents) }
        }

    val document: StateFlow<Document?> =
        listed.filterNotNull().stateIn(viewModelScope, SharingStarted.Eagerly, shelf.value?.document(key))

    val id: String
        get() = document.value?.id ?: key

    private val waiting =
        combine(document, app.outbox.items) { document, items ->
            items.firstOrNull { it.changes(library, document?.id ?: key) }
        }

    val version: StateFlow<Version?> =
        combine(document, waiting) { document, waiting ->
                document?.run { Version(stamp, waiting?.pdf) }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var isPdf by mutableStateOf(document.value?.isPdf == true)
        private set

    var image by mutableStateOf<ImageBitmap?>(null)
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    var canRetry by mutableStateOf(true)
        private set

    var isDeleted by mutableStateOf(false)
        private set

    var earlier by mutableStateOf<Document?>(null)
        private set

    private var isDeleting = false

    init {
        viewModelScope.launch { find() }
        viewModelScope.launch {
            version.filterNotNull().collectLatest { show() }
        }
        viewModelScope.launch {
            listed.dropWhile { it == null }.first { it == null }
            if (!isDeleting && !isDeleted) message = Message(app.getString(R.string.document_gone))
        }
        viewModelScope.launch {
            version.filterNotNull().filter { it.waiting == null }.collectLatest { earlier = lastVersion() }
        }
        offerUndo(listOf(key))
        viewModelScope.launch {
            waiting
                .map { item -> item?.takeIf { it.isHeld } }
                .distinctUntilChangedBy { it?.error to it?.hold }
                .collectLatest { item ->
                    if (item == null) return@collectLatest
                    val text =
                        item.error?.let { app.getString(R.string.document_kept, it) }
                            ?: app.getString(R.string.document_waiting)
                    sayOnceQuiet(Message(text) { app.scope.launch { app.outbox.retry(item.key) } })
                }
        }
    }

    private suspend fun lastVersion(): Document? =
        try {
            opening.await()?.earlier(current())?.firstOrNull()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }

    fun pages(version: Document): Flow<Bitmap> = flow { opening.await()?.let { emitAll(it.pages(app, version)) } }

    fun putBack(version: Document) = attempt { it.putBack(version) }

    fun putNext(version: Document) = attempt { shelf -> app.outbox.announce(shelf, shelf.putNext(version)) }

    private suspend fun find() {
        val shelf = opening.await()
        problem =
            try {
                when {
                    shelf == null -> app.getString(R.string.library_lost)
                    shelf.find(key) == null -> app.getString(R.string.document_failed)
                    else -> null
                }
            } catch (e: IOException) {
                describe(app, e)
            } catch (e: SecurityException) {
                describe(app, e)
            }
    }

    fun retry() {
        problem = null
        viewModelScope.launch {
            find()
            show()
        }
    }

    private suspend fun show() {
        val document = document.value ?: return
        isPdf = isPdf || document.isPdf
        if (document.isPdf || shelf.value == null) return
        try {
            val file = withContext(Dispatchers.IO) { File.createTempFile("image", null, app.cacheDir) }
            try {
                copy(file)
                isPdf = withContext(Dispatchers.IO) { isPdf(file) }
                image = if (isPdf) null else withContext(Dispatchers.IO) { decode(file) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { file.delete() }
            }
        } catch (_: ImageDecoder.DecodeException) {
            problem = app.getString(R.string.document_other_app)
            canRetry = false
        } catch (e: IOException) {
            problem = describe(app, e)
        } catch (e: SecurityException) {
            problem = describe(app, e)
        }
    }

    private fun decode(file: File): ImageBitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) / 2400).coerceAtLeast(1))
            }
            .asImageBitmap()

    private fun current(): Document = document.value ?: throw DocumentGoneException(key)

    fun check() {
        viewModelScope.launch { opening.await()?.check(key) }
    }

    suspend fun copy(to: File) {
        val isLatest = opening.await()?.open(current(), to) ?: return
        if (!isLatest) message = Message(app.getString(R.string.document_older))
    }

    suspend fun edited(pdf: File, basis: File, canUndo: Boolean) {
        opening.await()?.rewrite(current(), Basis(basis), canUndo = canUndo) { pdf.copyTo(it) }
    }

    fun markPaid(day: LocalDate?) = attempt { shelf ->
        val document = current()
        val due = document.details.payment?.due ?: document.date
        val isOld = document.details.isAssumed && due < LocalDate.now().minusDays(14)
        val settlement =
            if (day != null && isOld) {
                Settlement.answer(shelf, document, isPaid = true)
            } else {
                Settlement.of(shelf, document, day)
            }
        settlement.enqueue(app, shelf.library.location)
    }

    fun link(contact: Contact?) = change { it.copy(contact = contact) }

    fun remind(reminder: Reminder?) = change { it.copy(reminder = reminder ?: current().noReminder) }

    fun dropPayment() = attempt { shelf ->
        val document = current()
        val before = document.details
        shelf.update(document) { it.copy(payment = null, isPaid = false, isAssumed = false) }
        message =
            Message(app.getString(R.string.payment_no_bill_done), R.string.undo) {
                attempt {
                    it.update(document) { stored ->
                        if (document.isRead) {
                            stored.bare()
                        } else {
                            stored.copy(
                                payment = before.payment,
                                isPaid = before.isPaid,
                                isAssumed = before.isAssumed,
                            )
                        }
                    }
                }
            }
    }

    private fun change(transform: (Details) -> Details) = attempt { it.update(current(), change = transform) }

    fun move(project: List<String>) = attempt { it.move(current(), project) }

    fun delete() = attempt { shelf ->
        isDeleting = true
        try {
            shelf.delete(current())
            isDeleted = true
        } finally {
            isDeleting = false
        }
    }

    fun share(context: Context) = attempt { shelf ->
        val document = current()
        val blackOut =
            Intent(context, MainActivity::class.java)
                .setAction(MainActivity.ACTION_BLACK_OUT)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_LIBRARY, shelf.library.id)
                .putExtra(MainActivity.EXTRA_DOCUMENT, document.id)
        val uri = shelf.original(app, document) ?: shelf.local(app, document)
        share(context, listOf(uri), document.title, blackOut.takeIf { isPdf })
    }

    fun view(context: Context) = attempt { view(context, it.local(app, current())) }

    fun print(context: Context) = attempt { app.pdf.print(context, current().title, it.read(current())) }
}
