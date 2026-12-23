package net.ccbluex.documentmanager

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.widget.Toast
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.archive.Archive
import net.ccbluex.documentmanager.archive.Backlog
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Copies
import net.ccbluex.documentmanager.archive.DocumentTree
import net.ccbluex.documentmanager.archive.FolderArchive
import net.ccbluex.documentmanager.archive.Mark
import net.ccbluex.documentmanager.archive.Notice
import net.ccbluex.documentmanager.archive.Outbox
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.archive.Stock
import net.ccbluex.documentmanager.archive.Subfolder
import net.ccbluex.documentmanager.lock.Lock
import net.ccbluex.documentmanager.paperless.Paperless
import net.ccbluex.documentmanager.paperless.PaperlessArchive
import net.ccbluex.documentmanager.pdf.Pdf
import net.ccbluex.documentmanager.reader.preferences
import net.ccbluex.documentmanager.reminder.ReminderWorker
import net.ccbluex.documentmanager.reminder.forget
import net.ccbluex.documentmanager.reminder.shownStore
import net.ccbluex.documentmanager.review.Reviews
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import net.ccbluex.documentmanager.settings.Settings
import net.ccbluex.documentmanager.settings.settingsStore
import net.ccbluex.documentmanager.smb.Share
import net.ccbluex.documentmanager.sorting.Claude
import net.ccbluex.documentmanager.sorting.Decisions
import net.ccbluex.documentmanager.sorting.OpenAiCompatible
import net.ccbluex.documentmanager.sorting.Sorting
import net.ccbluex.documentmanager.webdav.WebDav
import okhttp3.OkHttpClient

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class App : Application() {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    val settings: DataStore<Settings> by lazy { settingsStore(this) }

    val current: StateFlow<Settings?> by lazy { settings.data.stateIn(scope, SharingStarted.Eagerly, null) }

    private val opened = mutableMapOf<String, Shelf>()
    private val opening = Mutex()

    val shelves: StateFlow<List<Shelf>> by lazy {
        settings.data.map { shelves() }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    val shelf: StateFlow<Shelf?> by lazy {
        combine(settings.data, shelves) { settings, shelves ->
                shelves.firstOrNull { it.library.id == settings.library?.id }
            }
            .stateIn(scope, SharingStarted.Eagerly, null)
    }

    val outbox: Outbox by lazy { Outbox(this) { shelves() } }

    val backlog: Backlog by lazy { Backlog(this) { shelves() } }

    val reviews: Reviews by lazy { Reviews(filesDir, scope) { outbox.keys() } }

    val copies: Copies by lazy { Copies(filesDir) }

    val stock: Stock by lazy { Stock(this) { shelves() } }

    private var leftovers: List<File> = emptyList()

    val shown: DataStore<Map<String, List<Notice>>> by lazy { shownStore(this) }

    val pdf: Pdf by lazy { Pdf(this) }

    val lock: Lock = Lock()

    suspend fun shelves(): List<Shelf> = opening.withLock {
        withContext(Dispatchers.IO) { open(settings.data.first().libraries) }
    }

    suspend fun tell(text: String) =
        withContext(Dispatchers.Main) { Toast.makeText(this@App, text, Toast.LENGTH_LONG).show() }

    fun sorting(settings: Settings): Sorting =
        Sorting(
            decisions = settings.geminiKey.ifBlank { null }?.let { Decisions(it, http) },
            model =
                when {
                    settings.anthropicKey.isNotBlank() -> Claude(settings.anthropicKey, http)
                    settings.openAiKey.isNotBlank() -> OpenAiCompatible.openAi(settings.openAiKey, http)
                    settings.geminiKey.isNotBlank() -> OpenAiCompatible.gemini(settings.geminiKey, http)
                    else -> null
                },
        )

    suspend fun add(library: Library, contents: Contents) {
        withContext(Dispatchers.IO) { Shelf.keep(this@App, library.id, contents) }
        settings.updateData { it.copy(libraries = it.libraries + library, current = library.id) }
    }

    suspend fun remove(library: Library) {
        settings.updateData { settings ->
            settings.copy(libraries = settings.libraries.filterNot { it.id == library.id })
        }
        val shelf = synchronized(this) { opened.remove(library.id) }
        val documents = shelf?.contents?.value?.run { documents + absent }.orEmpty().map { it.id }.toSet()
        preferences(this).updateData { it.copy(pages = it.pages - documents) }
        forget(this, library.id)
        Mark.forget(this, library.id)
        outbox.forget(library.id)
        shelf?.close()
        shelf?.join()
        dropCopies()
        giveBack(library.location)
    }

    suspend fun change(library: String, change: (Library) -> Library) = settings.updateData { settings ->
        settings.copy(libraries = settings.libraries.map { if (it.id == library) change(it) else it })
    }

    suspend fun relocate(library: Library, contents: Contents) {
        val shelf = shelves().firstOrNull { it.library.id == library.id } ?: return
        val old = shelf.library.location
        shelf.pause {
            change(library.id) { it.copy(location = library.location) }
            shelves()
            shelf.show(contents)
            outbox.retry { it.library == library.id }
            Mark.retry(this, library)
            giveBack(old)
        }
    }

    suspend fun replace(library: Library, other: Library) {
        val shelf = shelves().firstOrNull { it.library.id == library.id } ?: return
        shelf.pause {
            settings.updateData { settings ->
                val changed =
                    settings.libraries.map {
                        if (it.id == library.id) it.copy(id = other.id, location = other.location) else it
                    }
                settings.copy(changed, current = if (settings.current == library.id) other.id else settings.current)
            }
            outbox.move(outbox.items.first().filter { it.library == library.id }.map { it.key }.toSet(), other.id)
            shelf.close()
            scope.launch { remove(library) }
        }
    }

    private suspend fun dropCopies() {
        val known = settings.data.first().libraries.map { it.id }.toSet()
        withContext(Dispatchers.IO) {
            val lists = File(filesDir, "libraries").listFiles().orEmpty()
            lists.filter { it.name.substringBefore('.') !in known }.forEach { it.deleteRecursively() }
        }
        copies.keepOnly(known)
    }

    suspend fun giveBack(folder: Location) {
        if (folder !is Location.Phone || settings.data.first().libraries.any { it.location == folder }) return
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            contentResolver.releasePersistableUriPermission(folder.uri.toUri(), flags)
        } catch (_: SecurityException) {}
    }

    fun archive(library: Library): Archive =
        when (val location = library.location) {
            is Location.Phone -> FolderArchive(DocumentTree(this, location.uri.toUri()))
            is Location.WebDav -> FolderArchive(WebDav(location.url, location.user, location.password, http))
            is Location.Smb -> {
                val share =
                    Share(
                        location.host,
                        location.share,
                        location.user,
                        location.password,
                        location.domain,
                        location.port,
                    )
                FolderArchive(if (location.folder.isEmpty()) share else Subfolder(share, location.folder))
            }
            is Location.Paperless ->
                PaperlessArchive(
                    Paperless(location.url, location.token, http),
                    library.name,
                    File(filesDir, "libraries/${library.id}.paperless.json"),
                )
        }

    @Synchronized
    private fun open(libraries: List<Library>): List<Shelf> = libraries.map { library ->
        val shelf = opened.getOrPut(library.id) { Shelf(this, library, archive(library)) }
        val isThere = shelf.library.location == library.location
        shelf.connect(library, if (isThere) shelf.archive else archive(library))
        shelf
    }

    fun tidy() {
        val gone = leftovers.mapNotNull { file -> File(cacheDir, "${UUID.randomUUID()}").takeIf(file::renameTo) }
        leftovers = emptyList()
        scope.launch(Dispatchers.IO) {
            gone.forEach { it.deleteRecursively() }
            dropCopies()
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Process.isIsolated()) return
        leftovers = cacheDir.listFiles().orEmpty().toList()
        PDFBoxResourceLoader.init(this)
        ReminderWorker.schedule(this)
        backlog.start()
        stock.start()
        scope.launch {
            settings.updateData { settings ->
                if (settings.libraries.isNotEmpty() || settings.folder.isBlank()) return@updateData settings
                val name = Uri.decode(settings.folder).substringAfterLast(':').substringAfterLast('/')
                val library = Library(UUID.randomUUID().toString(), name, Location.Phone(settings.folder))
                settings.copy(libraries = listOf(library), current = library.id, folder = "")
            }
        }
    }
}

/** @agent claude-opus-5-5 */
val Context.app: App
    get() = applicationContext as App
