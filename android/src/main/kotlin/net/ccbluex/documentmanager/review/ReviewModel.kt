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
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.archive.Basis
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Pending
import net.ccbluex.documentmanager.archive.Scans
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.edit.Transfer
import net.ccbluex.documentmanager.fill
import net.ccbluex.documentmanager.isFull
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
import net.ccbluex.documentmanager.settings.Settings
import net.ccbluex.documentmanager.sorting.Catalog
import net.ccbluex.documentmanager.sorting.Draft
import net.ccbluex.documentmanager.sorting.Letter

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
class ReviewModel(private val app: App, private val id: String, kept: Review) : ViewModel() {
    private var review by mutableStateOf(kept)
    private val folder = app.reviews.folder(id)

    val library: String
        get() = review.library

    val shelf: Shelf?
        get() = app.shelves.value.firstOrNull { it.library.id == library }

    var target by mutableStateOf<Document?>(null)
        private set

    var items: List<Item>
        get() = review.items
        private set(value) = change { it.copy(items = value) }

    val repeats: Map<Int, Int>
        get() = review.repeats

    val cuts: List<Cut>
        get() = review.cuts.filter { it.parts.size > 1 }

    val straightened: List<Cut>
        get() = review.cuts - cuts

    val unread: List<String>
        get() = review.unread

    val unlocked: List<String>
        get() = review.unlocked

    var stage by mutableStateOf(Stage.READING)
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    var isSaving by mutableStateOf(false)
        private set

    var isWrongPassword by mutableStateOf(false)
        private set

    var hasLeftOut by mutableStateOf(false)
        private set

    private var waiting by mutableStateOf<List<Arrival>>(emptyList())
    private val working = Mutex()
    private var recognized: List<Page> = emptyList()
    private var readings: List<Recognition?> = emptyList()
    private var prints: List<Long?> = emptyList()
    private val texts = mutableMapOf<String, List<String>>()
    private val invoices = mutableMapOf<String, Invoice>()
    private val passwords = mutableListOf<String>()

    val isEmpty: Boolean
        get() = review.isEmpty

    val isStuck: Boolean
        get() = stage == Stage.READY && review.arrivals.size > waiting.size

    val locked: String?
        get() = waiting.firstOrNull()?.let { File(it.file).name }

    val isSplit: Boolean
        get() = review.suggested.size > 1 && items.size > 1

    val isGuess: Boolean
        get() {
            val files = review.suggested.flatMap { item -> item.pages.map { review.origins[it]?.source }.distinct() }
            return files.size != files.distinct().size
        }

    init {
        work {
            val opened = app.shelves()
            app.shelves.first { it.size == opened.size }
            val settings = app.settings.data.first()
            if (shelf == null) settings.library?.let { choose(it.id) }
            passwords += settings.pdfPasswords
            if (review.target.isNotEmpty()) target = target(review.target)
            take()
        }
        viewModelScope.launch {
            app.shelf.filterNotNull().collect { current ->
                if (app.shelves().none { it.library.id == library }) choose(current.library.id)
            }
        }
    }

    private fun change(transform: (Review) -> Review) {
        review = transform(review)
        app.reviews.keep(id, review)
    }

    private fun work(block: suspend () -> Unit) {
        stage = Stage.READING
        viewModelScope.launch {
            working.withLock {
                stage = Stage.READING
                block()
                stage = Stage.READY
            }
        }
    }

    fun file(page: Int): File = file(review.files[page])

    private fun file(name: String): File = folder.resolve(name)

    private suspend fun target(id: String): Document? =
        try {
            shelf?.find(id).also { if (it == null) problem = app.getString(R.string.document_gone) }
        } catch (e: IOException) {
            problem = describe(app, e)
            null
        }

    private suspend fun take() {
        waiting = emptyList()
        tidy()
        try {
            review.arrivals.forEach { collect(it) }
        } catch (e: IOException) {
            problem = describe(app, e)
        }
        tidy()
        read()
        sort()
    }

    private fun tidy() {
        val known = review.files + review.cuts.map { it.original } + review.arrivals.map { it.file }
        file(Reviews.PAGES)
            .listFiles()
            .orEmpty()
            .filterNot { it.relativeTo(folder).path in known }
            .forEach(File::delete)
    }

    fun retry() {
        problem = null
        work { take() }
    }

    private suspend fun collect(arrival: Arrival) {
        val here = if (arrival.file.isEmpty()) fetch(arrival) ?: return else arrival
        if (!file(here.file).exists()) return skip(here, File(here.file).name)
        val isPdf = !here.isPage && isPdf(file(here.file))
        val isLoose = here.document.isNotEmpty() || !isPdf
        val pages = if (here.isPage) listOf(here.file) else pages(here) ?: return
        val parts = pages.map { if (isLoose && !here.isPage) split(file(it), isPdf).map(::name) else listOf(it) }
        val added = parts.flatten()
        val origins =
            when {
                here.isPage -> emptyList()
                isPdf && added.size == pages.size -> pages.indices.map { Origin(here.file, it, isWhole = !isLoose) }
                else -> parts.flatMap { part -> part.map { origin(here, it, part.size, isPdf) } }
            }
        change { review ->
            val offset = review.files.size
            review.copy(
                arrivals = review.arrivals - here,
                received = review.received + listOf(here.document).filter { it.isNotEmpty() },
                files = review.files + added,
                origins =
                    review.origins +
                        origins.withIndex().mapNotNull { (index, origin) -> origin?.let { offset + index to it } },
                cuts =
                    review.cuts +
                        pages
                            .zip(parts)
                            .filter { (page, parts) -> parts != listOf(page) }
                            .map { Cut(it.first, it.second) },
                items = review.items + listOfNotNull(here.item?.copy(pages = added.indices.map { offset + it })),
                sorted = if (here.item == null) review.sorted else offset + added.size,
            )
        }
    }

    private fun origin(arrival: Arrival, page: String, parts: Int, isPdf: Boolean): Origin? =
        when {
            parts > 1 -> Origin(page)
            arrival.document.isNotEmpty() || isPdf -> Origin(arrival.file)
            else -> null
        }

    private fun name(file: File): String = file.relativeTo(folder).path

    private suspend fun fetch(arrival: Arrival): Arrival? {
        val shelf = app.shelves.value.firstOrNull { it.library.id == review.inbox }
        val document = shelf?.contents?.value?.document(arrival.document)
        if (document == null) {
            change { it.copy(arrivals = it.arrivals - arrival) }
            return null
        }
        return try {
            val bytes = shelf.read(document)
            val file = file("${UUID.randomUUID()}/${document.name}")
            withContext(Dispatchers.IO) {
                file.parentFile?.mkdirs()
                file.fill { it.writeBytes(bytes) }
            }
            val fetched = arrival.copy(file = name(file))
            change { review -> review.copy(arrivals = review.arrivals.map { if (it == arrival) fetched else it }) }
            fetched
        } catch (e: IOException) {
            if (app.isFull(e)) throw e
            null.also { skip(arrival, document.name) }
        }
    }

    private suspend fun pages(arrival: Arrival): List<String>? {
        val file = file(arrival.file)
        val rendered = file(Reviews.PAGES)
        return try {
            try {
                pages(file, rendered).map(::name)
            } catch (_: LockedPdfException) {
                if (unlock(file)) pages(file, rendered).map(::name) else null.also { waiting = waiting + arrival }
            }
        } catch (e: IOException) {
            if (app.isFull(e)) throw e
            null.also { skip(arrival, file.name) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null.also { skip(arrival, file.name) }
        } catch (_: OutOfMemoryError) {
            null.also { skip(arrival, file.name) }
        }
    }

    private suspend fun skip(arrival: Arrival, name: String) {
        currentCoroutineContext().ensureActive()
        change { it.copy(arrivals = it.arrivals - arrival, unread = it.unread + name) }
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
        withContext(Dispatchers.IO) { file.fill { it.writeBytes(open) } }
        change { it.copy(unlocked = it.unlocked + file.name) }
        return true
    }

    fun open(password: String, remember: Boolean) {
        val first = waiting.firstOrNull()
        work {
            passwords.add(0, password)
            take()
            isWrongPassword = first == waiting.firstOrNull()
            if (isWrongPassword) {
                passwords.removeAt(0)
            } else if (remember) {
                app.settings.updateData { it.copy(pdfPasswords = (listOf(password) + it.pdfPasswords).distinct()) }
            }
        }
    }

    fun leaveOut() {
        val arrival = waiting.firstOrNull() ?: return
        waiting = waiting - arrival
        change { it.copy(arrivals = it.arrivals - arrival) }
        hasLeftOut = true
        isWrongPassword = false
    }

    private suspend fun texts(file: File): List<String> =
        try {
            app.pdf.text(withContext(Dispatchers.IO) { file.readBytes() })
        } catch (_: IOException) {
            emptyList()
        } catch (_: OutOfMemoryError) {
            emptyList()
        }

    private fun known(page: Int): String? {
        val origin = review.origins[page] ?: return null
        return texts[origin.source]?.getOrNull(origin.page ?: return null)?.takeUnless { it.isScanned }
    }

    private suspend fun invoice(file: File): Invoice? =
        try {
            app.pdf.attachments(withContext(Dispatchers.IO) { file.readBytes() }).values.firstNotNullOfOrNull {
                Invoice.parse(it)
            }
        } catch (_: IOException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }

    private fun prefill(item: Item): Item {
        val origin = review.origins[item.pages.firstOrNull() ?: return item] ?: return item
        val name = origin.source.takeIf { origin.page != null }?.let { Details.title(File(it).name) }
        val named = item.copy(title = item.title.ifBlank { name.orEmpty() })
        val invoice = invoices[origin.source] ?: return named
        return item.copy(
            title = item.title.ifBlank { invoice.title }.ifBlank { named.title },
            correspondent = item.correspondent.ifBlank { invoice.seller.orEmpty() },
            created = invoice.created ?: item.created,
            transfer = invoice.payment?.let(Transfer::of) ?: item.transfer,
        )
    }

    fun add(scanned: List<String>) = arrive(scanned.map { Arrival(it, isPage = true) })

    fun receive(printed: List<String>) = arrive(printed.map { Arrival(it) })

    private fun arrive(arrivals: List<Arrival>) {
        val taken = app.reviews.take(id, arrivals)
        change { it.copy(arrivals = it.arrivals + taken) }
        retry()
    }

    fun uncut() {
        val parts = cuts.flatMap { it.parts }.toSet()
        change { review ->
            review.copy(
                arrivals = review.arrivals + cuts.map { Arrival(it.original, isPage = true) },
                cuts = straightened,
                items =
                    review.items
                        .map { item -> item.copy(pages = item.pages.filterNot { review.files[it] in parts }) }
                        .filter { it.pages.isNotEmpty() },
            )
        }
        retry()
    }

    fun unstraighten() = work {
        val photos = straightened.associate { it.parts.single() to it.original }
        val kept = review.files.takeWhile { it !in photos }.size
        change { review -> review.copy(files = review.files.map { photos[it] ?: it }, cuts = cuts) }
        recognized = recognized.take(kept)
        readings = readings.take(kept)
        prints = prints.take(kept)
        take()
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
        val earlier = shelf
        change { it.copy(library = id) }
        if (earlier == null || earlier.library.id == id) return
        viewModelScope.launch { working.withLock { lookUp(earlier) } }
    }

    private suspend fun lookUp(earlier: Shelf) {
        val chosen = shelf ?: return
        if (chosen.contents.value == null) chosen.refresh()
        val found = items.associate { item ->
            item.key to listOf(earlier, chosen).map { prefill(Item.of(filled(Draft(item.pages), it))) }
        }
        val suggested = review.suggested.associateBy { it.key }
        items = items.map { item ->
            val (before, now) = found[item.key] ?: return@map item
            item.lookedUp(before, now, suggested[item.key])
        }
    }

    private suspend fun read() {
        val offset = recognized.size
        val files = review.files.indices.drop(offset).map(::file)
        if (files.isEmpty()) return
        review.origins.values
            .filter { it.page != null && it.source !in texts }
            .map { it.source }
            .distinct()
            .forEach { source ->
                texts[source] = texts(file(source))
                invoice(file(source))?.let { invoices[source] = it }
            }
        val read =
            withContext(Dispatchers.Default) {
                Recognizer().use { recognizer ->
                    files.mapIndexed { index, file -> recognizer.read(app, file, known(offset + index)) }
                }
            }
        val printed = withContext(Dispatchers.Default) { files.map { fingerprint(it.path) } }
        readings = readings + read.map { it.recognition }
        recognized =
            recognized +
                read.mapIndexed { index, reading ->
                    review.origins[offset + index]?.let { reading.page.from(it.source, it.isWhole) } ?: reading.page
                }
        prints = prints + printed
    }

    private suspend fun sort() {
        val offset = review.sorted
        val count = review.files.size
        if (offset == count) return
        target?.let { document ->
            val item = Item(pages = review.files.indices.toList(), title = document.title)
            change { it.copy(items = listOf(item), sorted = count) }
            return
        }
        stage = Stage.SORTING
        val settings = app.current.value ?: Settings()
        val catalog = shelf?.contents?.value?.catalog ?: Catalog()
        val earlier = items.lastOrNull()?.pages.orEmpty()
        val batch = earlier + (offset until count)
        val proposal = app.sorting(settings).sort(batch.map(recognized::get), catalog, LocalDate.now(), earlier.size)
        val drafts = proposal.drafts.map { draft -> draft.copy(pages = draft.pages.map(batch::get)) }
        val (continued, fresh) = drafts.partition { draft -> draft.pages.any { it in earlier } }
        val merged =
            continued.singleOrNull()?.pages?.takeIf { it.containsAll(earlier) }
                ?: (earlier + continued.flatMap { draft -> draft.pages.filterNot { it in earlier } })
        val added = fresh.map { prefill(Item.of(filled(it))) }
        change { review ->
            val items = continued(review.items, earlier, merged) + added
            review.copy(
                items = items,
                suggested = items,
                repeats =
                    review.repeats + proposal.repeats.entries.associate { (left, kept) -> batch[left] to batch[kept] },
                sorted = count,
            )
        }
        val isBare = drafts.any { it.title.isBlank() }
        proposal.failures.firstOrNull { it.isRejectedKey || isBare }?.let { problem = describe(it) }
    }

    private fun continued(items: List<Item>, earlier: List<Int>, merged: List<Int>): List<Item> {
        val last = items.lastOrNull() ?: Item(emptyList())
        val pages = if (last.pages == earlier) merged else last.pages + (merged - earlier.toSet())
        return if (pages.isEmpty()) items else items.dropLast(1) + last.copy(pages = pages)
    }

    private suspend fun filled(draft: Draft, shelf: Shelf? = this.shelf): Draft {
        val library = shelf?.contents?.value?.documents.orEmpty()
        val filled =
            withContext(Dispatchers.Default) {
                Letter(draft.pages.joinToString("\n") { recognized[it].layout }, LocalDate.now()).fill(draft, library)
            }
        val hasInvoice = review.origins[draft.pages.firstOrNull()]?.source in invoices
        return if (hasInvoice) filled.copy(payment = draft.payment) else filled
    }

    private fun describe(e: ServiceException): String =
        when {
            e.isOutOfCredit -> app.getString(R.string.review_failed_credit, e.service)
            e.isRejectedKey -> app.getString(R.string.review_failed_key, e.service)
            e.isBusy -> app.getString(R.string.review_failed_busy, e.service)
            else -> app.getString(R.string.review_failed, e.service)
        }

    fun keepRepeats() = change { review ->
        review.copy(
            items =
                review.items.map { item ->
                    item.copy(
                        pages =
                            item.pages.flatMap { page ->
                                listOf(page) + review.repeats.filterValues { it == page }.keys.sorted()
                            }
                    )
                },
            repeats = emptyMap(),
        )
    }

    fun merge() {
        val first = items.firstOrNull() ?: return
        items = listOf(first.copy(pages = items.flatMap { it.pages }.sorted(), printed = null))
    }

    fun split() {
        items = review.suggested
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
            working.withLock {
                val filled = prefill(Item.of(filled(Draft(rest.pages))))
                items = items.map {
                    if (it == rest) filled.copy(project = filled.project ?: rest.project, key = rest.key) else it
                }
            }
        }
    }

    fun remind(index: Int) =
        update(index) { item -> item.copy(reminder = item.deadline.takeIf { item.reminder == null }) }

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
        problem = null
        viewModelScope.launch {
            val (failure, delivery) = app.scope.async { store(shelf) to app.outbox.deliverNow() }.await()
            problem = failure
            if (failure == null) {
                withTimeoutOrNull(3.seconds) { delivery.join() }
                done()
            } else {
                isSaving = false
            }
        }
    }

    private suspend fun store(shelf: Shelf): String? =
        try {
            val document = target
            if (document != null) {
                append(shelf, document)
            } else {
                withContext(Dispatchers.Main) { items = items.map(::another) }
                items.forEach { item ->
                    send(item, shelf)
                    withContext(Dispatchers.Main) { change { it.without(setOf(item.key)) } }
                }
            }
            if (review.arrivals.isEmpty()) discard()
            null
        } catch (e: IOException) {
            app.getString(if (app.isFull(e)) R.string.storage_full else R.string.review_save_failed)
        } catch (_: OutOfMemoryError) {
            app.getString(R.string.tools_error_memory)
        }

    private suspend fun append(shelf: Shelf, document: Document) {
        shelf.check(document.id)
        val pdf = shelf.read(document)
        val longer = app.pdf.append(pdf, scans(items.flatMap { it.pages }))
        shelf.rewrite(document, Basis(pdf), items.map { it.key }) { it.writeBytes(longer) }
        withContext(Dispatchers.Main) { items = emptyList() }
    }

    private fun another(item: Item): Item =
        if (item.wasSent && original(item) == null) {
            item.copy(key = UUID.randomUUID().toString(), wasSent = false)
        } else {
            item
        }

    private suspend fun send(item: Item, shelf: Shelf) {
        val pending =
            Pending(
                key = item.key,
                library = shelf.library.id,
                project = item.project.orEmpty(),
                details = details(item),
                scans = Scans(review.inbox, review.received).takeIf { it.documents.isNotEmpty() },
                wasSent = item.wasSent,
            )
        val original = original(item)
        if (original != null && missing(item.pages).isEmpty()) {
            app.outbox.add(pending) { original.copyTo(it, overwrite = true) }
        } else {
            val pdf = original?.let { readable(bytes(it), item.pages) } ?: pdf(item)
            app.outbox.add(pending) { it.writeBytes(pdf) }
        }
    }

    private suspend fun bytes(file: File): ByteArray = withContext(Dispatchers.IO) { file.readBytes() }

    private fun original(item: Item): File? {
        val source = review.origins[item.pages.firstOrNull() ?: return null]?.source ?: return null
        val count = review.origins.values.count { it.source == source && it.page != null }
        val pages = item.pages.map { page -> review.origins[page]?.takeIf { it.source == source }?.page }
        return if (count > 0 && pages == List(count) { it }) file(source) else null
    }

    private suspend fun pdf(item: Item): ByteArray {
        val runs = mutableListOf<MutableList<Int>>()
        item.pages.forEach { page ->
            val last = runs.lastOrNull()
            if (last != null && source(last.last()) == source(page)) last += page else runs += mutableListOf(page)
        }
        return app.pdf.merge(runs.map { part(it) })
    }

    private fun source(page: Int): File? = review.origins[page]?.takeIf { it.page != null }?.let { file(it.source) }

    private suspend fun part(pages: List<Int>): ByteArray {
        val source = source(pages.first()) ?: return app.pdf.append(null, scans(pages))
        val order = pages.mapNotNull { review.origins[it]?.page }.map { PdfPage(it) }
        return readable(app.pdf.arrange(bytes(source), order), pages)
    }

    private suspend fun scans(pages: List<Int>): List<ScannedPage> =
        withContext(Dispatchers.IO) {
            pages.map { ScannedPage(file(it).readBytes(), readings[it]?.lines.orEmpty()) }
        }

    private fun missing(pages: List<Int>): Map<Int, Recognition> {
        val texts = texts[review.origins[pages.first()]?.source].orEmpty()
        if (texts.any { it.isNotBlank() }) return emptyMap()
        return pages.withIndex().mapNotNull { (index, page) -> readings[page]?.let { index to it } }.toMap()
    }

    private suspend fun readable(pdf: ByteArray, pages: List<Int>): ByteArray {
        val missing = missing(pages)
        return if (missing.isEmpty()) pdf else app.pdf.withText(pdf, missing)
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

    fun discard() = app.reviews.remove(id)
}
