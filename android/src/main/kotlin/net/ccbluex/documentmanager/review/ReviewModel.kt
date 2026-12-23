package net.ccbluex.documentmanager.review

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.edit.Transfer
import net.ccbluex.documentmanager.library.describe
import net.ccbluex.documentmanager.payment.Invoice
import net.ccbluex.documentmanager.pdf.LockedPdfException
import net.ccbluex.documentmanager.pdf.Page as PdfPage
import net.ccbluex.documentmanager.pdf.Recognition
import net.ccbluex.documentmanager.pdf.ScannedPage
import net.ccbluex.documentmanager.pdf.WrongPasswordException
import net.ccbluex.documentmanager.pdf.append
import net.ccbluex.documentmanager.pdf.arrange
import net.ccbluex.documentmanager.pdf.attachments
import net.ccbluex.documentmanager.pdf.isScanned
import net.ccbluex.documentmanager.pdf.merge
import net.ccbluex.documentmanager.pdf.text
import net.ccbluex.documentmanager.pdf.unlock
import net.ccbluex.documentmanager.pdf.withText
import net.ccbluex.documentmanager.scan.Page
import net.ccbluex.documentmanager.scan.Recognizer
import net.ccbluex.documentmanager.scan.fingerprint
import net.ccbluex.documentmanager.scan.isPdf
import net.ccbluex.documentmanager.scan.pages
import net.ccbluex.documentmanager.scan.split
import net.ccbluex.documentmanager.settings.Location
import net.ccbluex.documentmanager.settings.Settings
import net.ccbluex.documentmanager.sorting.Catalog
import net.ccbluex.documentmanager.sorting.Deadline
import net.ccbluex.documentmanager.sorting.Draft
import net.ccbluex.documentmanager.sorting.Letter

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
data class Item(
    val pages: List<Int>,
    val printed: List<Int>? = null,
    val title: String = "",
    val project: List<String>? = null,
    val type: String = "",
    val correspondent: String = "",
    val created: LocalDate? = null,
    val transfer: Transfer? = null,
    val contact: Contact? = null,
    val deadline: Deadline? = null,
    val reminder: Reminder? = null,
) {
    val isPrintedOrder: Boolean
        get() = printed != null && pages == printed

    companion object {
        fun of(draft: Draft): Item {
            val pages = draft.pages
            return Item(
                pages = pages,
                printed = pages.takeIf { it != it.sorted() },
                title = draft.title,
                project = draft.project,
                type = draft.type.orEmpty(),
                correspondent = draft.correspondent.orEmpty(),
                created = draft.created,
                transfer = draft.payment?.let(Transfer::of),
                deadline = draft.deadline,
            )
        }
    }
}

/** @agent claude-opus-5-5 */
enum class Stage {
    READING,
    SORTING,
    READY,
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private class Origin(val source: String, val page: Int? = null, val isWhole: Boolean = false)

/** @agent claude-opus-5-5 */
class Cut(val original: String, val parts: List<String>)

/** @agent claude-opus-5-6 */
private class Arrival(val key: String, val file: File, val isLoose: Boolean, val document: Document? = null)

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class ReviewModel(
    private val app: App,
    scanned: List<String>,
    library: String,
    append: String,
    inbox: List<String>,
    shared: List<String>,
) : ViewModel() {
    var library by mutableStateOf(library.ifBlank { app.shelf.value?.library?.id.orEmpty() })
        private set

    val shelf: Shelf?
        get() = app.shelves.value.firstOrNull { it.library.id == library }

    var target by mutableStateOf<Document?>(null)
        private set

    var files by mutableStateOf<List<String>>(emptyList())
        private set

    var items by mutableStateOf<List<Item>>(emptyList())
        private set

    var stage by mutableStateOf(Stage.READING)
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    var suggested by mutableStateOf<List<Item>>(emptyList())
        private set

    var repeats by mutableStateOf<Map<Int, Int>>(emptyMap())
        private set

    var cuts by mutableStateOf<List<Cut>>(emptyList())
        private set

    var isSaving by mutableStateOf(false)
        private set

    var locked by mutableStateOf<String?>(null)
        private set

    var isWrongPassword by mutableStateOf(false)
        private set

    var hasLeftOut by mutableStateOf(false)
        private set

    var unlocked by mutableStateOf<List<String>>(emptyList())
        private set

    var unread by mutableStateOf<List<String>>(emptyList())
        private set

    private var recognized: List<Page> = emptyList()
    private var readings: List<Recognition?> = emptyList()
    private var prints: List<Long?> = emptyList()
    private val inputs = mutableListOf<File>()
    private val origins = mutableMapOf<Int, Origin>()
    private val sources = mutableMapOf<String, File>()
    private val counts = mutableMapOf<String, Int>()
    private val texts = mutableMapOf<String, List<String>>()
    private val invoices = mutableMapOf<String, Invoice>()
    private val received = mutableListOf<Document>()
    private val waiting = ArrayDeque<Arrival>()
    private val passwords = mutableListOf<String>()
    private var inboxShelf: Shelf? = null
    private val keys = mutableMapOf<Item, String>()

    val isSplit: Boolean
        get() = suggested.size > 1 && items.size > 1

    val isGuess: Boolean
        get() {
            val files = suggested.flatMap { item -> item.pages.map { origins[it]?.source }.distinct() }
            return files.size != files.distinct().size
        }

    init {
        viewModelScope.launch {
            val current = app.shelf.filterNotNull().first()
            if (this@ReviewModel.library.isBlank()) choose(current.library.id)
        }
        viewModelScope.launch {
            app.shelves()
            passwords += app.settings.data.first().pdfPasswords
            inboxShelf = shelf
            if (append.isNotBlank()) target = target(append)
            val arrivals = inbox.mapNotNull { fetch(it) } + shared.map { path -> arrival(File(path)) }
            take(arrivals, scanned)
        }
    }

    private suspend fun target(id: String): Document? =
        try {
            shelf?.find(id).also { if (it == null) problem = app.getString(R.string.document_gone) }
        } catch (e: IOException) {
            problem = describe(app, e)
            null
        }

    private suspend fun fetch(id: String): Arrival? {
        val shelf = shelf ?: return null
        val document = shelf.contents.value?.document(id) ?: return null
        return try {
            val file = File(app.cacheDir, "received/${id.hashCode().toUInt()}/${document.name}")
            val bytes = shelf.read(document)
            withContext(Dispatchers.IO) {
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
            }
            Arrival(id, file, isLoose = true, document)
        } catch (_: IOException) {
            unread = unread + document.name
            null
        }
    }

    private fun arrival(file: File) = Arrival(file.path, file, isLoose = !isPdf(file))

    private suspend fun take(arrivals: List<Arrival>, images: List<String> = emptyList()) {
        val paths = images.toMutableList()
        val from = MutableList<Origin?>(images.size) { null }
        arrivals.forEach { collect(it, paths, from) }
        locked = waiting.firstOrNull()?.file?.name
        add(paths, from)
    }

    private suspend fun collect(arrival: Arrival, paths: MutableList<String>, from: MutableList<Origin?>) {
        val pages = read(arrival) ?: return
        arrival.document?.let { received += it }
        val parts = pages.map { page -> if (arrival.isLoose) split(app, page) else listOf(page) }
        parts.forEachIndexed { index, part -> if (part.size > 1) cuts = cuts + Cut(pages[index], part) }
        val isWhole = isPdf(arrival.file) && parts.all { it.size == 1 }
        from += if (isWhole) kept(arrival, pages.size) else pictures(arrival, parts)
        paths += parts.flatten()
    }

    private suspend fun kept(arrival: Arrival, count: Int): List<Origin> {
        sources[arrival.key] = arrival.file
        texts[arrival.key] = texts(arrival.file)
        invoice(arrival.file)?.let { invoices[arrival.key] = it }
        counts[arrival.key] = count
        return List(count) { Origin(arrival.key, it, isWhole = !arrival.isLoose) }
    }

    private fun pictures(arrival: Arrival, parts: List<List<String>>): List<Origin?> {
        inputs += arrival.file
        val file = if (arrival.document != null || isPdf(arrival.file)) Origin(arrival.key) else null
        return parts.flatMap { part -> part.map { if (part.size > 1) Origin(it) else file } }
    }

    private suspend fun read(arrival: Arrival): List<String>? =
        try {
            try {
                pages(app, arrival.file)
            } catch (_: LockedPdfException) {
                if (unlock(arrival.file)) pages(app, arrival.file) else null.also { waiting += arrival }
            }
        } catch (_: IOException) {
            null.also { unread = unread + arrival.file.name }
        }

    private suspend fun unlock(file: File): Boolean {
        val pdf = withContext(Dispatchers.IO) { file.readBytes() }
        val open =
            passwords.firstNotNullOfOrNull { password ->
                try {
                    app.pdf.unlock(pdf, password)
                } catch (_: WrongPasswordException) {
                    null
                }
            } ?: return false
        withContext(Dispatchers.IO) { file.writeBytes(open) }
        unlocked = unlocked + file.name
        return true
    }

    fun open(password: String, remember: Boolean) {
        stage = Stage.READING
        viewModelScope.launch {
            passwords.add(0, password)
            val arrivals = waiting.toList()
            waiting.clear()
            take(arrivals)
            isWrongPassword = arrivals.firstOrNull() == waiting.firstOrNull()
            if (isWrongPassword) {
                passwords.removeAt(0)
            } else if (remember) {
                app.settings.updateData { it.copy(pdfPasswords = (listOf(password) + it.pdfPasswords).distinct()) }
            }
        }
    }

    fun leaveOut() {
        waiting.removeFirstOrNull()?.let { discard(it.file) }
        hasLeftOut = true
        isWrongPassword = false
        locked = waiting.firstOrNull()?.file?.name
    }

    private suspend fun texts(file: File): List<String> =
        try {
            app.pdf.text(withContext(Dispatchers.IO) { file.readBytes() })
        } catch (_: IOException) {
            emptyList()
        }

    private fun known(page: Int): String? {
        val origin = origins[page] ?: return null
        return texts[origin.source]?.getOrNull(origin.page ?: return null)?.takeUnless { it.isScanned }
    }

    private suspend fun invoice(file: File): Invoice? =
        try {
            app.pdf.attachments(withContext(Dispatchers.IO) { file.readBytes() }).values.firstNotNullOfOrNull {
                Invoice.parse(it)
            }
        } catch (_: IOException) {
            null
        }

    private fun prefill(item: Item): Item {
        val source = origins[item.pages.firstOrNull() ?: return item]?.source ?: return item
        val named = item.copy(title = item.title.ifBlank { sources[source]?.let { Details.title(it.name) }.orEmpty() })
        val invoice = invoices[source] ?: return named
        return item.copy(
            title = item.title.ifBlank { invoice.title }.ifBlank { named.title },
            correspondent = item.correspondent.ifBlank { invoice.seller.orEmpty() },
            created = invoice.created ?: item.created,
            transfer = invoice.payment?.let(Transfer::of) ?: item.transfer,
        )
    }

    fun receive(printed: List<String>) {
        stage = Stage.READING
        viewModelScope.launch { take(printed.map { Arrival(it, File(it), isLoose = true) }) }
    }

    fun uncut() {
        val back = cuts
        val parts = back.flatMap { it.parts }.toSet()
        cuts = emptyList()
        items =
            items
                .map { item -> item.copy(pages = item.pages.filterNot { files[it] in parts }) }
                .filter { it.pages.isNotEmpty() }
        add(back.map { it.original })
    }

    fun copyOf(item: Item): Document? {
        val first = item.pages.firstOrNull() ?: return null
        val print = prints.getOrNull(first) ?: return null
        return shelf?.contents?.value?.copyOf(print, recognized.getOrNull(first)?.text.orEmpty())
    }

    fun drop(index: Int) {
        items = items.filterIndexed { i, _ -> i != index }
    }

    fun choose(id: String) {
        library = id
    }

    fun add(scanned: List<String>) = add(scanned, emptyList())

    private fun add(scanned: List<String>, from: List<Origin?>) {
        if (scanned.isEmpty()) {
            stage = Stage.READY
            return
        }
        val offset = files.size
        files = files + scanned
        from.forEachIndexed { index, origin -> origin?.let { origins[offset + index] = it } }
        viewModelScope.launch {
            stage = Stage.READING
            val read =
                withContext(Dispatchers.Default) {
                    Recognizer().use { recognizer ->
                        scanned.mapIndexed { index, path -> recognizer.read(app, File(path), known(offset + index)) }
                    }
                }
            readings = readings + read.map { it.recognition }
            val pages = read.mapIndexed { index, reading ->
                origins[offset + index]?.let { reading.page.from(it.source, it.isWhole) } ?: reading.page
            }
            recognized = recognized + pages
            prints = prints + withContext(Dispatchers.Default) { scanned.map(::fingerprint) }
            target?.let { document ->
                items = listOf(Item(pages = files.indices.toList(), title = document.title))
                stage = Stage.READY
                return@launch
            }
            stage = Stage.SORTING
            val settings = app.current.value ?: Settings()
            val catalog = shelf?.contents?.value?.catalog ?: Catalog()
            val earlier = items.lastOrNull()?.pages.orEmpty()
            val batch = earlier + (offset until offset + pages.size)
            val proposal =
                app.sorting(settings).sort(batch.map(recognized::get), catalog, LocalDate.now(), earlier.size)
            val drafts = proposal.drafts.map { draft -> draft.copy(pages = draft.pages.map(batch::get)) }
            val (continued, fresh) = drafts.partition { draft -> draft.pages.any { it in earlier } }
            val merged =
                continued.singleOrNull()?.pages?.takeIf { it.containsAll(earlier) }
                    ?: (earlier + continued.flatMap { draft -> draft.pages.filterNot { it in earlier } })
            val kept = if (earlier.isEmpty()) items else items.dropLast(1) + items.last().copy(pages = merged)
            items = kept + fresh.map { prefill(Item.of(filled(it))) }
            suggested = items
            repeats = repeats + proposal.repeats.entries.associate { (left, kept) -> batch[left] to batch[kept] }
            val empty = drafts.any { it.title.isBlank() }
            problem = proposal.failures.firstOrNull { it.isRejectedKey || empty }?.let(::describe)
            stage = Stage.READY
        }
    }

    private suspend fun filled(draft: Draft): Draft {
        val library = shelf?.contents?.value?.documents.orEmpty()
        val filled =
            withContext(Dispatchers.Default) {
                Letter(draft.pages.joinToString("\n") { recognized[it].layout }, LocalDate.now()).fill(draft, library)
            }
        val hasInvoice = origins[draft.pages.firstOrNull()]?.source in invoices
        return if (hasInvoice) filled.copy(payment = draft.payment) else filled
    }

    private fun describe(e: ServiceException): String =
        when {
            e.isOutOfCredit -> app.getString(R.string.review_failed_credit, e.service)
            e.isRejectedKey -> app.getString(R.string.review_failed_key, e.service)
            e.isBusy -> app.getString(R.string.review_failed_busy, e.service)
            else -> app.getString(R.string.review_failed, e.service)
        }

    fun keepRepeats() {
        val back = repeats
        items = items.map { item ->
            item.copy(
                pages = item.pages.flatMap { page -> listOf(page) + back.filterValues { it == page }.keys.sorted() }
            )
        }
        repeats = emptyMap()
    }

    fun merge() {
        val first = items.firstOrNull() ?: return
        items = listOf(first.copy(pages = items.flatMap { it.pages }.sorted(), printed = null))
    }

    fun split() {
        items = suggested
    }

    fun update(index: Int, change: (Item) -> Item) {
        items = items.mapIndexed { i, item -> if (i == index) change(item) else item }
    }

    fun scanOrder(index: Int) = update(index) { it.copy(pages = it.pages.sorted()) }

    fun move(index: Int, position: Int, by: Int) =
        update(index) { item ->
            val target = (position + by).coerceIn(item.pages.indices)
            val pages = item.pages.toMutableList()
            pages.add(target, pages.removeAt(position))
            item.copy(pages = pages)
        }

    fun splitAt(index: Int, position: Int) {
        val item = items.getOrNull(index) ?: return
        if (position <= 0) return
        val rest = Item(pages = item.pages.drop(position), project = item.project)
        items =
            items.toMutableList().apply {
                set(index, item.copy(pages = item.pages.take(position)))
                add(index + 1, rest)
            }
        viewModelScope.launch {
            val filled = prefill(Item.of(filled(Draft(rest.pages))))
            items = items.map { if (it == rest) filled.copy(project = filled.project ?: rest.project) else it }
        }
    }

    fun remind(index: Int) =
        update(index) { item ->
            val reminder = item.deadline?.let { Reminder(it.reminder, it.sentence) }
            item.copy(reminder = reminder.takeIf { item.reminder == null })
        }

    fun toPrevious(index: Int, position: Int) {
        if (index <= 0) return
        val page = items[index].pages[position]
        items =
            items
                .mapIndexed { i, item ->
                    when (i) {
                        index - 1 -> item.copy(pages = item.pages + page)
                        index -> item.copy(pages = item.pages - page)
                        else -> item
                    }
                }
                .filter { it.pages.isNotEmpty() }
    }

    fun remove(index: Int, position: Int) {
        val page = items.getOrNull(index)?.pages?.getOrNull(position) ?: return
        items = items.map { it.copy(pages = it.pages - page) }.filter { it.pages.isNotEmpty() }
    }

    fun save(done: () -> Unit) {
        val shelf = shelf ?: return
        isSaving = true
        viewModelScope.launch {
            val left = app.scope.async { store(shelf) }.await()
            if (left.isEmpty()) {
                discard()
                done()
            } else {
                items = left
                problem = app.getString(R.string.review_save_failed)
                isSaving = false
            }
        }
    }

    private suspend fun store(shelf: Shelf): List<Item> {
        target?.let { document ->
            return try {
                shelf.check(document.id)
                val pdf = shelf.read(document)
                val longer = app.pdf.append(pdf, scans(items.flatMap { it.pages }))
                shelf.rewrite(document, pdf.size.toLong()) { it.writeBytes(longer) }
                emptyList()
            } catch (_: IOException) {
                items
            } catch (_: OutOfMemoryError) {
                items
            }
        }
        items.forEachIndexed { index, item ->
            try {
                val pdf = withContext(Dispatchers.IO) { original(item) }?.let { readable(it, item.pages) } ?: pdf(item)
                val key = keys.getOrPut(item) { UUID.randomUUID().toString() }
                try {
                    shelf.save(item.project.orEmpty(), details(item), pdf, key)
                } catch (e: IOException) {
                    if (shelf.library.location is Location.Phone) throw e
                    app.outbox.add(shelf.library.id, item.project.orEmpty(), details(item), pdf, key, e)
                }
            } catch (_: IOException) {
                return items.drop(index)
            } catch (_: SecurityException) {
                return items.drop(index)
            }
        }
        received.forEach { document ->
            try {
                inboxShelf?.delete(document)
            } catch (_: IOException) {}
        }
        return emptyList()
    }

    private fun original(item: Item): ByteArray? {
        val first = origins[item.pages.firstOrNull() ?: return null] ?: return null
        val source = sources[first.source] ?: return null
        val whole =
            item.pages.mapIndexed { index, page ->
                origins[page]?.let { it.source == first.source && it.page == index }
            }
        return if (whole.all { it == true } && item.pages.size == counts[first.source]) source.readBytes() else null
    }

    private suspend fun pdf(item: Item): ByteArray {
        val runs = mutableListOf<MutableList<Int>>()
        item.pages.forEach { page ->
            val last = runs.lastOrNull()
            if (last != null && source(last.last()) == source(page)) last += page else runs += mutableListOf(page)
        }
        return app.pdf.merge(runs.map { part(it) })
    }

    private fun source(page: Int): File? = origins[page]?.source?.let(sources::get)

    private suspend fun part(pages: List<Int>): ByteArray {
        val source = source(pages.first()) ?: return app.pdf.append(null, scans(pages))
        val pdf = withContext(Dispatchers.IO) { source.readBytes() }
        return readable(app.pdf.arrange(pdf, pages.mapNotNull { origins[it]?.page }.map { PdfPage(it) }), pages)
    }

    private suspend fun scans(pages: List<Int>): List<ScannedPage> =
        withContext(Dispatchers.IO) {
            pages.map { ScannedPage(File(files[it]).readBytes(), readings[it]?.lines.orEmpty()) }
        }

    private suspend fun readable(pdf: ByteArray, pages: List<Int>): ByteArray {
        val texts = texts[origins[pages.first()]?.source].orEmpty()
        val read = pages.withIndex().mapNotNull { (index, page) -> readings[page]?.let { index to it } }.toMap()
        return if (texts.all { it.isBlank() } && read.isNotEmpty()) app.pdf.withText(pdf, read) else pdf
    }

    private fun details(item: Item): Details =
        Details(
            title = item.title.trim(),
            created = item.created,
            correspondent = item.correspondent.trim().ifBlank { null },
            type = item.type.trim().ifBlank { null },
            payment = item.transfer?.payment(),
            contact = item.contact,
            reminder = item.reminder,
            fingerprint = item.pages.firstOrNull()?.let(prints::getOrNull),
            text =
                item.pages
                    .mapNotNull { recognized.getOrNull(it)?.text }
                    .joinToString("\n")
                    .take(Details.LONGEST_TEXT)
                    .ifBlank { null },
        )

    fun discard() {
        files.forEach { File(it).delete() }
        (sources.values + inputs + waiting.map { it.file }).forEach(::discard)
        cuts.forEach { File(it.original).delete() }
    }

    private fun discard(file: File) {
        file.delete()
        file.parentFile?.delete()
    }
}
