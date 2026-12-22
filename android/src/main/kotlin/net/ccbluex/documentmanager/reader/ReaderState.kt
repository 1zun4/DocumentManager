package net.ccbluex.documentmanager.reader

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Size
import android.util.SparseArray
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import androidx.core.util.forEach
import androidx.core.view.doOnAttach
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.pdf.EditablePdfDocument
import androidx.pdf.Highlight
import androidx.pdf.PdfDocument
import androidx.pdf.PdfPasswordException
import androidx.pdf.PdfPoint
import androidx.pdf.PdfRect
import androidx.pdf.RenderParams
import androidx.pdf.SandboxedPdfLoader
import androidx.pdf.models.FormEditInfo
import androidx.pdf.selection.ContextMenuComponent
import androidx.pdf.selection.SelectionMenuComponent
import androidx.pdf.selection.model.TextSelection
import androidx.pdf.view.PdfView
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.archive.DocumentChangedException
import net.ccbluex.documentmanager.document.handOut
import net.ccbluex.documentmanager.library.describe

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class ReaderState(private val app: App, private val id: String) : ViewModel() {
    private val store = preferences(app)
    private val loader = SandboxedPdfLoader(app)
    private val edits = Mutex()
    private val working = WorkingCopy(app)
    private val watcher = Watcher()
    private var pdfView: WeakReference<PdfView>? = null
    private val view: PdfView?
        get() = pdfView?.get()

    private var version: Any? = null
    private var copy: suspend (File) -> Unit = {}
    private var onEdited: suspend (File, Long) -> Unit = { _, _ -> }
    private var target: Int? = null
    private var anchor: PdfPoint? = null
    private var layout: Layout? = null
    private var isLaidOut = false
    private var steps = 0
    private var staleZoom: Float? = null
    private var pressed: PdfPoint? = null
    private var isFormEdited = false
    private var writing = 0
    private var saving: Job? = null
    private var reading: Job? = null
    private var flushing: Job? = null

    var page by mutableIntStateOf(0)
        private set

    var pageCount by mutableIntStateOf(0)
        private set

    var isFullScreen by mutableStateOf(false)

    var isSearching by mutableStateOf(false)
        private set

    internal var preferences by mutableStateOf(Preferences())
        private set

    internal var document by mutableStateOf<PdfDocument?>(null)
        private set

    internal var problem by mutableStateOf<String?>(null)
        private set

    internal var isUnreachable by mutableStateOf(false)
        private set

    internal var outline by mutableStateOf(emptyList<Heading>())
        private set

    internal var notes by mutableStateOf(emptyList<StickyNote>())
        private set

    internal var texts by mutableStateOf<List<PageText>?>(null)
        private set

    internal var isTextMode by mutableStateOf(false)
        private set

    internal var matches by mutableStateOf(emptyList<Area>())
        private set

    internal var underlines by mutableStateOf(emptyList<Area>())
        private set

    internal var match by mutableIntStateOf(0)
        private set

    internal var isFinding by mutableStateOf(false)
        private set

    internal var notice by mutableStateOf<Int?>(null)
    internal var sheet by mutableStateOf<Sheet?>(null)
    internal var signature by mutableStateOf<Signature?>(null)
    internal var isAutoScrolling by mutableStateOf(false)
    internal var brightness by mutableStateOf<Float?>(null)
    internal var isAdjustingBrightness by mutableStateOf(false)
    internal var isRotationLocked by mutableStateOf(false)
    internal val strokes = mutableStateListOf<List<Offset>>()
    internal val query = TextFieldState()
    internal val motion = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val jumps = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    private var isTouching = false

    internal var darkPages: Boolean?
        get() = preferences.darkPages
        set(value) = update { it.copy(darkPages = value) }

    internal var isDualPage: Boolean
        get() = preferences.isDualPage
        set(value) = update { it.copy(isDualPage = value) }

    internal var keepScreenOn: Boolean
        get() = preferences.keepScreenOn
        set(value) = update { it.copy(keepScreenOn = value) }

    internal var isRemembering: Boolean
        get() = !preferences.isIncognito
        set(value) = update { it.copy(isIncognito = !value) }

    internal var speed: Float
        get() = preferences.speed
        set(value) = update { it.copy(speed = value) }

    internal var reflow: Reflow
        get() = preferences.reflow
        set(value) = update { it.copy(reflow = value) }

    init {
        viewModelScope.launch { store.data.collect { if (writing == 0) preferences = it } }
        viewModelScope.launch {
            snapshotFlow { query.text.toString().trim() to isSearching }
                .collectLatest { (text, searching) ->
                    delay(250)
                    find(if (searching) text else "")
                }
        }
    }

    internal fun open(version: Any, copy: suspend (File) -> Unit, onEdited: suspend (File, Long) -> Unit) {
        this.copy = copy
        this.onEdited = onEdited
        if (version == this.version) return
        this.version = version
        reload()
    }

    internal fun reload() {
        problem = null
        viewModelScope.launch {
            val isNew = edits.withLock {
                if (document == null) page = remembered()
                pull()
            }
            if (isNew) inspect()
        }
    }

    private suspend fun pull(): Boolean {
        flushForm()
        val pulled = working.next()
        try {
            copy(pulled)
            isUnreachable = false
            if (document != null && working.isSame(pulled)) return false
            val failure = load(pulled)
            if (failure != null) {
                problem = app.getString(failure)
                document?.close()
                document = null
                return false
            }
            texts = null
            if (isTextMode) readTexts()
            if (isSearching) find(query.text.toString().trim())
            return true
        } catch (e: IOException) {
            problem = describe(app, e)
        } catch (e: SecurityException) {
            problem = describe(app, e)
        } catch (_: OutOfMemoryError) {
            problem = app.getString(R.string.tools_error_memory)
        } finally {
            if (pulled != working.file) pulled.delete()
        }
        isUnreachable = true
        return false
    }

    internal fun attach(view: PdfView) {
        if (this.view === view) return
        this.view?.let(::detach)
        pdfView = WeakReference(view)
        view.addOnViewportChangedListener(watcher)
        view.addOnFirstContentLoadListener(watcher)
        view.addOnFormWidgetInfoUpdatedListener(watcher)
        view.addSelectionMenuItemPreparer(watcher)
        present(view)
    }

    internal fun detach(view: PdfView) {
        view.removeOnViewportChangedListener(watcher)
        view.removeOnFirstContentLoadListener(watcher)
        view.removeOnFormWidgetInfoUpdatedListener(watcher)
        view.removeSelectionMenuItemPreparer(watcher)
        if (this.view === view) pdfView = null
    }

    internal fun touch(isDown: Boolean) {
        isTouching = isDown
        if (!isDown) return
        target = null
        anchor = null
    }

    internal fun tap(point: PdfPoint?) {
        val signature = signature
        val note = point?.let { at -> notes.firstOrNull { it.page == at.pageNum && it.area.near(at) } }
        when {
            point == null -> isFullScreen = !isFullScreen
            signature != null -> place(signature, point)
            note != null -> sheet = Sheet.Note(point, note)
            else -> viewModelScope.launch { if (!isInteractive(point)) isFullScreen = !isFullScreen }
        }
    }

    internal fun press(point: PdfPoint) {
        if (signature != null) return
        pressed = point
        viewModelScope.launch {
            delay(500)
            if (view?.currentSelection == null && sheet == null) sheet = Sheet.Note(point, null)
        }
    }

    internal fun settle(index: Int) {
        if (index == page) return
        page = index
        rememberPage()
    }

    internal fun goTo(index: Int) {
        sheet = null
        val page = index.coerceIn(0, maxOf(pageCount - 1, 0))
        view?.let { moveTo(it, PdfPoint(page, 0f, 0f)) }
        jumps.tryEmit(page)
        settle(page)
    }

    internal fun scrollPages(pixels: Int): Boolean {
        val view = view ?: return false
        anchor = null
        target = null
        if (!isTouching && pixels != 0) view.scrollBy(0, pixels)
        return view.canScrollVertically(1)
    }

    internal fun toggleText() {
        isTextMode = !isTextMode
        if (!isTextMode) {
            view?.let { moveTo(it, PdfPoint(page, 0f, 0f)) }
            return
        }
        closeSearch()
        if (texts == null && reading?.isActive != true) readTexts()
    }

    private fun readTexts() {
        reading?.cancel()
        reading = viewModelScope.launch { texts = edits.withLock { working.read { it.pageTexts() } }.orEmpty() }
    }

    internal fun startSearch() {
        if (isTextMode) toggleText()
        isSearching = true
    }

    internal fun closeSearch() {
        isSearching = false
        query.clearText()
    }

    internal fun next() = step(1)

    internal fun previous() = step(-1)

    internal fun back() {
        when {
            signature != null -> signature = null
            isSearching -> closeSearch()
            isFullScreen -> isFullScreen = false
            isTextMode -> toggleText()
        }
    }

    internal fun sign(signature: Signature) {
        dropSignature()
        this.signature = signature
    }

    internal fun dropSignature() {
        sheet = null
        strokes.clear()
    }

    internal fun saveNote(at: PdfPoint, note: StickyNote?, text: String) {
        sheet = null
        edit { if (note == null) it.addNote(at.pageNum, at.x, at.y, text) else it.changeNote(note, text) }
    }

    internal fun removeNote(note: StickyNote) {
        sheet = null
        edit { it.changeNote(note, null) }
    }

    internal fun share(context: Context) {
        val document = document ?: return
        val index = page
        viewModelScope.launch {
            val info = document.getPageInfo(index)
            val scale = 2000f / maxOf(info.width, info.height)
            val size = Size((info.width * scale).toInt(), (info.height * scale).toInt())
            val rendered = document.getPageBitmapSource(index).use { it.getBitmap(size) }
            val uri = handOut(context, "page-${index + 1}.png") { picture(rendered, it) }
            val send =
                Intent(Intent.ACTION_SEND)
                    .setType("image/png")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, null))
        }
    }

    override fun onCleared() {
        view?.let(::detach)
        app.scope.launch(Dispatchers.Main) {
            edits.withLock {
                flushForm()
                document?.close()
                document = null
                working.delete()
            }
        }
    }

    private fun update(change: (Preferences) -> Preferences) {
        preferences = change(preferences)
        writing++
        viewModelScope.launch {
            try {
                store.updateData(change)
            } finally {
                writing--
            }
        }
    }

    private suspend fun remembered(): Int {
        val saved = store.data.first()
        return if (saved.isIncognito) 0 else saved.pages[id] ?: 0
    }

    private fun rememberPage() {
        if (preferences.isIncognito) return
        saving?.cancel()
        saving = viewModelScope.launch {
            delay(600)
            store.updateData { saved ->
                val pages = saved.pages - id + (id to page)
                saved.copy(pages = pages.entries.toList().takeLast(500).associate { it.toPair() })
            }
        }
    }

    private suspend fun load(file: File): Int? {
        var failure = R.string.document_failed
        val opened =
            try {
                loader.openDocument(
                    uri = Uri.fromFile(file),
                    fileDescriptor =
                        withContext(Dispatchers.IO) {
                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        },
                    password = null,
                    renderParams =
                        RenderParams(
                            RenderParams.RENDER_MODE_FOR_DISPLAY,
                            RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS or
                                RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS or
                                RenderParams.FLAG_RENDER_STAMP_ANNOTATIONS or
                                RenderParams.FLAG_RENDER_FREETEXT,
                            RenderParams.RENDER_FORM_CONTENT_ENABLED,
                        ),
                )
            } catch (_: PdfPasswordException) {
                failure = R.string.reader_password
                null
            } catch (_: IOException) {
                null
            } catch (_: RemoteException) {
                null
            } catch (_: SecurityException) {
                null
            }
        if (opened == null) return failure
        val previous = document
        document = (opened as? EditablePdfDocument)?.let(::SequentialDocument) ?: opened
        pageCount = opened.pageCount
        view?.let(::present)
        previous?.close()
        working.keep(file)
        return null
    }

    private fun present(view: PdfView) {
        if (!view.isAttachedToWindow) return view.doOnAttach { present(view) }
        val document = document
        if (document == null || view.pdfDocument === document) return
        val start =
            view.pdfDocument?.let { view.viewToPdfPoint(0f, 0f) }?.takeIf { it.pageNum < document.pageCount }
                ?: PdfPoint(page.coerceIn(0, maxOf(document.pageCount - 1, 0)), 0f, 0f)
        isLaidOut = false
        view.isFormFillingEnabled = document.formType != PdfDocument.PDF_FORM_TYPE_NONE
        view.pdfDocument = document
        view.setHighlights(highlights())
        layout = null
        moveTo(view, start)
    }

    internal fun arrange(view: PdfView, rows: Int) {
        if (view.pagesPerRow == rows) return
        val start = view.viewToPdfPoint(0f, 0f) ?: PdfPoint(page, 0f, 0f)
        staleZoom = layout?.zoom
        view.pagesPerRow = rows
        layout = null
        moveTo(view, start)
    }

    private fun moveTo(view: PdfView, point: PdfPoint) {
        target = point.pageNum
        anchor = point
        steps = 0
        layout?.let { approach(view, it) }
        view.postDelayed({ release(point) }, 2000)
    }

    private fun release(point: PdfPoint) {
        if (anchor === point) anchor = null
        if (anchor != null) return
        target = null
        val view = view ?: return
        layout?.let { follow(it, view.height) }
    }

    private fun approach(view: PdfView, layout: Layout) {
        val point = anchor ?: return
        if (!isLaidOut || (layout.zoom == staleZoom && ++steps < 12)) return
        anchor = null
        staleZoom = null
        val x = point.x + view.width / 2f / layout.zoom
        val y = point.y + view.height / 2f / layout.zoom
        view.scrollToPosition(PdfPoint(point.pageNum, x, y))
    }

    private fun viewport(locations: SparseArray<RectF>, zoom: Float) {
        val view = view ?: return
        val current = Layout(locations.clone().apply { forEach { index, area -> put(index, RectF(area)) } }, zoom)
        layout = current
        approach(view, current)
        follow(current, view.height)
    }

    private fun follow(layout: Layout, height: Int) {
        var best = -1
        var shown = 0f
        layout.pages.forEach { index, area ->
            val visible = minOf(area.bottom, height.toFloat()) - maxOf(area.top, 0f)
            if (visible > shown) {
                best = index
                shown = visible
            }
        }
        val wanted = target
        if (best < 0 || isTextMode || (wanted != null && best != wanted)) return
        target = null
        settle(best)
    }

    private suspend fun isInteractive(point: PdfPoint): Boolean {
        val document = document ?: return false
        val links =
            try {
                document.getPageLinks(point.pageNum)
            } catch (_: UnsupportedOperationException) {
                null
            }
        val areas =
            links?.gotoLinks.orEmpty().flatMap { it.bounds } + links?.externalLinks.orEmpty().flatMap { it.bounds }
        val fields =
            if (document.formType == PdfDocument.PDF_FORM_TYPE_NONE) {
                emptyList()
            } else {
                document.getFormWidgetInfos(point.pageNum).map { RectF(it.widgetRect) }
            }
        return (areas + fields).any { it.contains(point.x, point.y) }
    }

    private fun place(signature: Signature, point: PdfPoint) {
        this.signature = null
        val document = document ?: return
        viewModelScope.launch {
            val info = document.getPageInfo(point.pageNum)
            val placed = signature.fit(PointF(point.x, point.y), info.width.toFloat(), info.height.toFloat())
            edit { it.sign(point.pageNum, placed.strokes, placed.width) }
        }
    }

    private fun mark(selection: TextSelection, mark: Mark) {
        view?.clearCurrentSelection()
        val text = selection.text.toString()
        val areas = selection.bounds.groupBy({ it.pageNum }, { RectF(it.left, it.top, it.right, it.bottom) })
        edit { document -> areas.forEach { (index, rects) -> document.mark(index, rects, mark, text) } }
    }

    private fun note(selection: TextSelection) {
        val first = selection.bounds.firstOrNull() ?: return
        view?.clearCurrentSelection()
        sheet =
            Sheet.Note(
                pressed?.takeIf { it.pageNum == first.pageNum } ?: PdfPoint(first.pageNum, first.right, first.top),
                null,
            )
    }

    private fun edit(change: (PDDocument) -> Unit) {
        app.scope.launch(Dispatchers.Main) {
            edits.withLock {
                flushForm()
                val marked = working.mark(change) ?: return@withLock say(R.string.reader_edit_failed)
                if (!handOver(marked.file, R.string.reader_edit_failed)) return@withLock
                notes = marked.notes
                underlines = marked.underlines
                if (!viewModelScope.isActive || load(marked.file) != null) working.keep(marked.file)
            }
        }
    }

    private suspend fun fill(edit: FormEditInfo) {
        val editable = document as? EditablePdfDocument ?: return
        try {
            editable.applyEdit(edit)
        } catch (_: RemoteException) {
            notice = R.string.reader_form_failed
            return
        } catch (_: IllegalArgumentException) {
            notice = R.string.reader_form_failed
            return
        }
        isFormEdited = true
        flushing?.cancel()
        flushing =
            app.scope.launch(Dispatchers.Main) {
                delay(300)
                edits.withLock { flushForm() }
            }
    }

    private suspend fun flushForm() =
        withContext(NonCancellable) {
            val editable = document as? EditablePdfDocument
            if (!isFormEdited || editable == null) return@withContext
            val filled = working.next()
            if (!write(editable, filled)) {
                filled.delete()
                say(R.string.reader_form_failed)
            } else if (handOver(filled, R.string.reader_form_failed)) {
                isFormEdited = false
                working.keep(filled)
            }
        }

    private suspend fun write(editable: EditablePdfDocument, to: File): Boolean =
        withContext(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.open(to, ParcelFileDescriptor.MODE_READ_WRITE).use {
                    editable.createWriteHandle().writeTo(it)
                }
                true
            } catch (_: IOException) {
                false
            } catch (_: RemoteException) {
                false
            } catch (_: UnsupportedOperationException) {
                false
            }
        }

    private suspend fun handOver(edited: File, failure: Int): Boolean {
        try {
            onEdited(edited, working.size)
            return true
        } catch (_: DocumentChangedException) {
            say(R.string.reader_changed)
        } catch (_: IOException) {
            say(failure)
        }
        edited.delete()
        return false
    }

    private suspend fun say(text: Int) {
        if (viewModelScope.isActive) notice = text else app.tell(app.getString(text))
    }

    private suspend fun inspect() {
        val inspected = working.file
        val (headings, found, lines) =
            working.read { Triple(it.headings(), it.stickyNotes(), it.underlines()) } ?: return
        if (inspected != working.file) return
        outline = headings
        notes = found
        underlines = lines
        view?.setHighlights(highlights())
    }

    private suspend fun find(text: String) {
        val document = document
        isFinding = true
        try {
            matches =
                if (text.isEmpty() || document == null) {
                    emptyList()
                } else {
                    document.find(text)
                }
        } finally {
            isFinding = false
        }
        match = matches.indexOfFirst { it.page >= page }.coerceAtLeast(0)
        reveal()
    }

    private suspend fun PdfDocument.find(text: String): List<Area> =
        try {
            val found = searchDocument(text, 0 until pageCount)
            buildList { found.forEach { index, bounds -> bounds.forEach { add(Area(index, it.bounds)) } } }
        } catch (_: UnsupportedOperationException) {
            findLetters(text)
        }

    private suspend fun findLetters(text: String): List<Area> {
        val context = currentCoroutineContext()
        return working
            .read { document ->
                (0 until document.numberOfPages).flatMap { page ->
                    context.ensureActive()
                    Letters(document, page).find(text)
                }
            }
            .orEmpty()
    }

    private fun step(by: Int) {
        if (matches.isEmpty()) return
        match = (match + by).mod(matches.size)
        reveal()
    }

    private fun reveal() {
        val view = view ?: return
        view.setHighlights(highlights())
        val current = matches.getOrNull(match) ?: return
        val area = current.bounds.firstOrNull() ?: return
        target = current.page
        anchor = null
        view.scrollToPosition(PdfPoint(current.page, area.centerX(), area.centerY()))
    }

    private fun highlights(): List<Highlight> =
        matches.flatMapIndexed { index, found ->
            found.highlights(if (index == match) 0xFFFFC94D.toInt() else 0xFFFFF0A0.toInt())
        } + underlines.flatMap { it.highlights(0xFF245C4F.toInt()) }

    private fun Area.highlights(color: Int): List<Highlight> = bounds.map { Highlight(PdfRect(page, it), color) }

    private fun picture(rendered: Bitmap, to: File) {
        val page = createBitmap(rendered.width, rendered.height)
        Canvas(page).apply {
            drawColor(Color.WHITE)
            drawBitmap(rendered, 0f, 0f, null)
        }
        to.outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** @agent claude-opus-5-5 */
    private inner class Watcher :
        PdfView.OnViewportChangedListener,
        PdfView.OnFirstContentLoadListener,
        PdfView.OnFormWidgetInfoUpdatedListener,
        PdfView.SelectionMenuItemPreparer {
        override fun onFirstContentLoad() {
            isLaidOut = true
            val view = view ?: return
            layout?.let { approach(view, it) }
        }

        override fun onViewportChanged(
            firstVisiblePage: Int,
            visiblePagesCount: Int,
            pageLocations: SparseArray<RectF>,
            zoomLevel: Float,
        ) {
            motion.tryEmit(Unit)
            viewport(pageLocations, zoomLevel)
        }

        override fun onFormWidgetInfoUpdated(formEditInfo: FormEditInfo) {
            app.scope.launch(Dispatchers.Main) { edits.withLock { fill(formEditInfo) } }
        }

        override fun onPrepareSelectionMenuItems(components: MutableList<ContextMenuComponent>) {
            val selected = view?.currentSelection as? TextSelection ?: return
            components +=
                SelectionMenuComponent(Mark.HIGHLIGHT, app.getString(R.string.reader_highlight), null) {
                    close()
                    mark(selected, Mark.HIGHLIGHT)
                }
            components +=
                SelectionMenuComponent(Mark.UNDERLINE, app.getString(R.string.reader_underline), null) {
                    close()
                    mark(selected, Mark.UNDERLINE)
                }
            components +=
                SelectionMenuComponent(Sheet.Note::class, app.getString(R.string.reader_add_note), null) {
                    close()
                    note(selected)
                }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun rememberReaderState(id: String): ReaderState {
    val app = LocalContext.current.app
    return viewModel(key = "reader") { ReaderState(app, id) }
}

/** @agent claude-opus-5-5 */
private fun RectF.near(point: PdfPoint): Boolean =
    point.x in left - 12f..right + 12f && point.y in top - 12f..bottom + 12f

/** @agent claude-opus-5-5 */
private class Layout(val pages: SparseArray<RectF>, val zoom: Float)
