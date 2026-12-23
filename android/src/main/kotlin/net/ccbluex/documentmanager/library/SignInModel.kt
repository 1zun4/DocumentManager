package net.ccbluex.documentmanager.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.DocumentsMissingException
import net.ccbluex.documentmanager.archive.FolderArchive
import net.ccbluex.documentmanager.archive.Shelf
import net.ccbluex.documentmanager.settings.Library

/** @agent claude-opus-5-6 */
class Elsewhere(val library: Library, val missing: Int)

/** @agent claude-opus-5-6 */
class SignInModel(private val app: App, private val current: Library?) : ViewModel() {
    var isBusy by mutableStateOf(false)
        private set

    var isDone by mutableStateOf(false)
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    var elsewhere by mutableStateOf<Elsewhere?>(null)
        private set

    var folder by mutableStateOf<FolderArchive?>(null)
        private set

    fun connect(make: suspend () -> Library) = attempt {
        val library = make()
        try {
            val known = current?.let { withContext(Dispatchers.IO) { Shelf.contents(app, it.id) } }
            val contents = look(library, known)
            val missing = known?.takeUnless(contents::sharesDocuments)?.documents.orEmpty().size
            when {
                current == null -> app.add(library, contents)
                missing > 0 -> elsewhere = Elsewhere(library, missing)
                else -> app.relocate(current.copy(location = library.location), contents)
            }
            isDone = elsewhere == null
        } finally {
            if (elsewhere == null) withContext(NonCancellable) { app.giveBack(library.location) }
        }
    }

    fun fail(text: Int) {
        problem = app.getString(text)
    }

    fun move() {
        val library = elsewhere?.library ?: return
        elsewhere = null
        attempt {
            current?.let { app.replace(it, library) }
            isDone = true
        }
    }

    fun stay() {
        val library = elsewhere?.library ?: return
        elsewhere = null
        app.scope.launch { app.giveBack(library.location) }
    }

    private fun attempt(block: suspend () -> Unit) {
        viewModelScope.launch {
            isBusy = true
            problem =
                try {
                    block()
                    null
                } catch (e: IOException) {
                    reason(app, e)
                } catch (_: SecurityException) {
                    app.getString(R.string.setup_not_allowed)
                }
            isBusy = isDone
        }
    }

    private suspend fun look(library: Library, known: Contents?): Contents {
        val archive = app.archive(library)
        folder = archive as? FolderArchive
        return withContext(Dispatchers.IO) {
            archive.use {
                try {
                    it.load(known)
                } catch (_: DocumentsMissingException) {
                    it.load()
                }
            }
        }
    }
}
