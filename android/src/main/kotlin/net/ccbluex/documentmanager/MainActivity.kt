package net.ccbluex.documentmanager

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.document.DocumentScreen
import net.ccbluex.documentmanager.edit.EditScreen
import net.ccbluex.documentmanager.home.HomeScreen
import net.ccbluex.documentmanager.home.SearchScreen
import net.ccbluex.documentmanager.home.TrashScreen
import net.ccbluex.documentmanager.home.UnpaidScreen
import net.ccbluex.documentmanager.library.AddLibraryScreen
import net.ccbluex.documentmanager.library.EditLibraryScreen
import net.ccbluex.documentmanager.library.SignInScreen
import net.ccbluex.documentmanager.lock.LocalIsClosed
import net.ccbluex.documentmanager.lock.Lockable
import net.ccbluex.documentmanager.project.ProjectScreen
import net.ccbluex.documentmanager.review.Arrival
import net.ccbluex.documentmanager.review.Review
import net.ccbluex.documentmanager.review.ReviewScreen
import net.ccbluex.documentmanager.settings.ServicesScreen
import net.ccbluex.documentmanager.settings.SettingsScreen
import net.ccbluex.documentmanager.theme.Theme
import net.ccbluex.documentmanager.tools.PdfTools
import net.ccbluex.documentmanager.tools.Tool

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class MainActivity : ComponentActivity() {
    private val requests by viewModels<Requests>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            app.tidy()
            receive(intent)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.outbox.deliverNow()
                app.outbox.watch()
            }
        }
        setContent {
            Theme {
                Lockable(app.lock) { Today { Navigation(requests) } }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.backlog.look()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        val library = intent.getStringExtra(EXTRA_LIBRARY)
        val document = intent.getStringExtra(EXTRA_DOCUMENT)
        when {
            library != null && document != null && intent.action == ACTION_BLACK_OUT ->
                requests.screen.value = Screen.Tools(library, listOf(document), Tool.BLACK_OUT)
            library != null && document != null -> requests.screen.value = Screen.Document(library, document)
            library != null -> requests.screen.value = Screen.Unpaid(library)
            intent.action == ACTION_SCAN -> {
                requests.screen.value = Screen.Home
                requests.scan.value = true
            }
            intent.action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_VIEW) -> {
                val screen = requests.screen
                app.scope.launch { review(streams(intent))?.let { screen.value = Screen.Review(it) } }
            }
        }
    }

    private suspend fun review(uris: List<Uri>): String? {
        val files = copy(uris)
        if (files.size < uris.size || files.isEmpty()) {
            app.tell(getString(if (app.hasRoom(5)) R.string.shared_unreadable else R.string.storage_full))
        }
        if (files.isEmpty()) return null
        val library = app.settings.data.first().library?.id.orEmpty()
        return app.reviews.start(Review(library, arrivals = files.map { Arrival(it) }))
    }

    private fun streams(intent: Intent): List<Uri> =
        when (intent.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> listOfNotNull(intent.data)
        }

    private suspend fun copy(uris: List<Uri>): List<String> =
        withContext(Dispatchers.IO) {
            uris.mapNotNull { uri ->
                try {
                    val folder = File(cacheDir, "received/${UUID.randomUUID()}").apply { mkdirs() }
                    val target = File(folder, name(uri))
                    val input = contentResolver.openInputStream(uri) ?: return@mapNotNull null
                    input.use { from -> target.fill { part -> part.outputStream().use { from.copyTo(it) } } }
                    target.path
                } catch (_: SecurityException) {
                    null
                } catch (_: IOException) {
                    null
                }
            }
        }

    private fun name(uri: Uri): String {
        val shown =
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri)) ?: "bin"
        return shown?.let { File(it).name }?.ifBlank { null } ?: "${getString(R.string.untitled)}.$extension"
    }

    companion object {
        const val ACTION_SCAN: String = "net.ccbluex.documentmanager.SCAN"
        const val ACTION_BLACK_OUT: String = "net.ccbluex.documentmanager.BLACK_OUT"
        const val EXTRA_LIBRARY: String = "library"
        const val EXTRA_DOCUMENT: String = "document"
    }
}

/** @agent claude-opus-5-6 */
class Requests : ViewModel() {
    val screen: MutableStateFlow<Screen?> = MutableStateFlow(null)
    val scan: MutableStateFlow<Boolean> = MutableStateFlow(false)
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun Navigation(requests: Requests) {
    val isClosed = LocalIsClosed.current
    val backStack = rememberNavBackStack(Screen.Home)
    val request by requests.screen.collectAsStateWithLifecycle()
    LaunchedEffect(request, isClosed) {
        val screen = request?.takeUnless { isClosed } ?: return@LaunchedEffect
        if (screen == Screen.Home) {
            repeat(backStack.size - 1) { backStack.removeLastOrNull() }
        } else {
            backStack.add(screen)
        }
        requests.screen.value = null
    }
    NavDisplay(
        backStack = backStack,
        onBack = backStack::back,
        entryDecorators =
            listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        entryProvider =
            entryProvider {
                entry<Screen.Home> {
                    val scanning by requests.scan.collectAsStateWithLifecycle()
                    HomeScreen(
                        open = backStack::open,
                        scan = scanning && !isClosed,
                        onScan = { requests.scan.value = false },
                    )
                }
                entry<Screen.Settings> { SettingsScreen(open = backStack::open, back = backStack::back) }
                entry<Screen.Services> { ServicesScreen(back = backStack::back) }
                entry<Screen.AddLibrary> { AddLibraryScreen(it.kind, done = backStack::added, back = backStack::back) }
                entry<Screen.SignIn> { SignInScreen(it.library, done = backStack::added, back = backStack::back) }
                entry<Screen.EditLibrary> { EditLibraryScreen(it.id, open = backStack::open, back = backStack::back) }
                entry<Screen.Search> {
                    SearchScreen(it.library, it.sender, open = backStack::open, back = backStack::back)
                }
                entry<Screen.Unpaid> { UnpaidScreen(it.library, open = backStack::open, back = backStack::back) }
                entry<Screen.Trash> { TrashScreen(it.library, open = backStack::open, back = backStack::back) }
                entry<Screen.Project> {
                    ProjectScreen(it.library, it.path, open = backStack::open, back = backStack::back)
                }
                entry<Screen.Document> {
                    DocumentScreen(it.library, it.id, open = backStack::open, back = backStack::back)
                }
                entry<Screen.Edit> { EditScreen(it.library, it.id, back = backStack::back) }
                entry<Screen.Review> { ReviewScreen(it.id, open = backStack::open, done = backStack::back) }
                entry<Screen.Tools> {
                    PdfTools(
                        library = it.library,
                        ids = it.ids,
                        start = it.start,
                        page = it.page,
                        open = backStack::open,
                        back = backStack::back,
                    )
                }
            },
    )
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun NavBackStack<NavKey>.open(screen: Screen) {
    if (lastOrNull() != screen) add(screen)
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private fun NavBackStack<NavKey>.back() {
    if (size > 1) removeLastOrNull()
}

/** @agent claude-opus-5-6 */
private fun NavBackStack<NavKey>.added() {
    if (any { it is Screen.Review }) return back()
    clear()
    add(Screen.Home)
}
