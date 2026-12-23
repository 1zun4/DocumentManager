package net.ccbluex.documentmanager.tools

import android.app.Application
import android.util.SizeF
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.pdf.Change
import net.ccbluex.documentmanager.pdf.DamagedPdfException
import net.ccbluex.documentmanager.pdf.LockedPdfException
import net.ccbluex.documentmanager.pdf.Pdf
import net.ccbluex.documentmanager.pdf.RecognitionUnavailableException
import net.ccbluex.documentmanager.pdf.UnreadableImageException
import net.ccbluex.documentmanager.pdf.WrongPasswordException
import net.ccbluex.documentmanager.pdf.pages
import net.ccbluex.documentmanager.pdf.protect
import net.ccbluex.documentmanager.pdf.unlock
import net.ccbluex.documentmanager.pdf.words
import net.ccbluex.documentmanager.scan.PlacedWord
import net.ccbluex.documentmanager.scan.Recurrence
import net.ccbluex.documentmanager.sorting.Secrets

/** @agent claude-opus-5-5 */
enum class Lock {
    CHECKING,
    LOCKED,
    WRONG,
    OPEN,
}

/** @agent claude-opus-5-5 */
sealed interface Work {
    /** @agent claude-opus-5-5 */
    data object Idle : Work

    /** @agent claude-opus-5-5 */
    data class Running(val progress: Float?) : Work

    /** @agent claude-opus-5-5 */
    class Done(val outcome: Outcome) : Work

    /** @agent claude-opus-5-5 */
    class Failed(@StringRes val problem: Int) : Work
}

/** @agent claude-opus-5-5 */
sealed interface Outcome {
    /** @agent claude-opus-5-5 */
    class Document(
        val pdf: ByteArray,
        val newTitle: String? = null,
        val summary: String? = null,
        val secrets: Secrets? = null,
        val next: Tool? = null,
    ) : Outcome {
        internal var open: ByteArray = pdf
        internal var password: String? = null
    }

    /** @agent claude-opus-5-5 */
    class Documents(val documents: List<TitledPdf>) : Outcome

    /** @agent claude-opus-5-5 */
    class Files(val files: Map<String, ByteArray>) : Outcome

    /** @agent claude-opus-5-5 */
    class Text(val text: String, val isPartial: Boolean = false) : Outcome

    /** @agent claude-opus-5-5 */
    class Changes(val changes: List<Change>, val isPartial: Boolean = false) : Outcome

    /** @agent claude-opus-5-5 */
    class Note(@StringRes val text: Int) : Outcome

    /** @agent claude-opus-5-6 */
    class Recurrences(val found: List<Recurrence>) : Outcome
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class ToolsModel(app: Application, documents: List<TitledPdf>, val page: Int = 0) : ViewModel() {
    val pdf = Pdf(app)

    var documents by mutableStateOf(documents)

    var lock by mutableStateOf(if (documents.size == 1) Lock.CHECKING else Lock.OPEN)
        private set

    var tool by mutableStateOf<Tool?>(null)

    var work by mutableStateOf<Work>(Work.Idle)
        private set

    var sizes by mutableStateOf<List<SizeF>>(emptyList())
        private set

    val thumbnails = mutableStateListOf<ImageBitmap?>()

    val words = mutableStateMapOf<Int, List<PlacedWord>>()

    var password by mutableStateOf<String?>(null)
        private set

    private var job: Job? = null
    private var reading: Job? = null
    private var before: List<TitledPdf>? = null

    val isGoingOn: Boolean
        get() = before != null

    private var again: () -> Unit = {}

    val document: ByteArray
        get() = documents.first().pdf

    val title: String
        get() = documents.first().title

    init {
        if (lock == Lock.CHECKING) {
            viewModelScope.launch {
                lock =
                    try {
                        if (pdf.needsPassword(document)) Lock.LOCKED else Lock.OPEN
                    } catch (_: DamagedPdfException) {
                        Lock.OPEN
                    }
                if (lock == Lock.OPEN) load()
            }
        }
    }

    fun unlock(password: String) {
        viewModelScope.launch {
            try {
                documents = listOf(TitledPdf(title, pdf.unlock(document, password)))
                this@ToolsModel.password = password
                lock = Lock.OPEN
                load()
            } catch (_: WrongPasswordException) {
                lock = Lock.WRONG
            }
        }
    }

    fun run(relock: Boolean = true, block: suspend Pdf.(onProgress: (Float) -> Unit) -> Outcome) {
        job?.cancel()
        again = { run(relock, block) }
        work = Work.Running(null)
        job = viewModelScope.launch {
            work =
                try {
                    val outcome = pdf.block { work = Work.Running(it) }
                    val key = password
                    Work.Done(if (relock && key != null) locked(outcome, key) else outcome)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Work.Failed(problem(e))
                } catch (_: OutOfMemoryError) {
                    Work.Failed(R.string.tools_error_memory)
                }
        }
    }

    fun retry() = again()

    fun stop() {
        job?.cancel()
        work = Work.Idle
    }

    fun reset() {
        work = Work.Idle
    }

    fun goOn(outcome: Outcome.Document, next: Tool) {
        before = documents
        documents = listOf(TitledPdf(outcome.newTitle ?: title, outcome.pdf))
        tool = next
        work = Work.Idle
        load()
    }

    fun leave() {
        work = Work.Idle
        tool = null
        documents = before ?: return
        before = null
        load()
    }

    fun replaced(outcome: Outcome.Document) {
        documents = listOf(TitledPdf(title, outcome.open))
        password = outcome.password
        work = Work.Idle
        load()
    }

    fun read(first: Int) {
        reading?.cancel()
        val unread = sizes.indices.filter { it !in words }.sortedBy { (it - first).mod(sizes.size) }
        if (unread.isEmpty()) return
        reading = viewModelScope.launch {
            try {
                pdf.words(document, unread).collect { (page, read) -> words[page] = read }
            } catch (_: IOException) {} catch (_: OutOfMemoryError) {}
            unread.filter { it !in words }.forEach { words[it] = emptyList() }
        }
    }

    suspend fun awaitWords(onProgress: (Float) -> Unit): Map<Int, List<PlacedWord>> {
        snapshotFlow { words.size.toFloat() / sizes.size }.takeWhile { it < 1 }.collect { onProgress(it) }
        return words.toMap()
    }

    private suspend fun locked(outcome: Outcome, key: String): Outcome =
        when (outcome) {
            is Outcome.Document ->
                Outcome.Document(pdf.protect(outcome.pdf, key), outcome.newTitle, outcome.summary).also {
                    it.open = outcome.pdf
                    it.password = key
                }
            is Outcome.Documents ->
                Outcome.Documents(outcome.documents.map { TitledPdf(it.title, pdf.protect(it.pdf, key)) })
            else -> outcome
        }

    private fun load() {
        thumbnails.clear()
        reading?.cancel()
        words.clear()
        viewModelScope.launch {
            try {
                sizes = pdf.pageSizes(document)
                thumbnails.addAll(List(sizes.size) { null })
                pdf.pages(document, 240).collectIndexed { index, page -> thumbnails[index] = page.asImageBitmap() }
            } catch (_: IOException) {
                sizes = emptyList()
            }
        }
    }

    private fun problem(e: Exception): Int =
        when (e) {
            is LockedPdfException -> R.string.tools_error_locked
            is WrongPasswordException -> R.string.tools_error_password
            is DamagedPdfException -> R.string.tools_error_damaged
            is UnreadableImageException -> R.string.tools_error_picture
            is RecognitionUnavailableException -> R.string.tools_error_recognition
            else -> R.string.tools_error_other
        }
}
