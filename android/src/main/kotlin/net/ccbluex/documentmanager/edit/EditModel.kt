package net.ccbluex.documentmanager.edit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.io.Serializable
import java.time.LocalDate
import kotlinx.coroutines.launch
import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.library.LibraryModel
import net.ccbluex.documentmanager.library.describe

/** @agent claude-opus-5-6 */
class EditModel(app: App, library: String, private val id: String) : LibraryModel(app, library) {
    var document by mutableStateOf(shelf.value?.document(id))
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    var isSaving by mutableStateOf(false)
        private set

    var isSaved by mutableStateOf(false)
        private set

    init {
        if (document == null) load()
    }

    fun load() {
        problem = null
        viewModelScope.launch {
            try {
                document = opening.await()?.find(id)
                if (document == null) problem = app.getString(R.string.document_failed)
            } catch (e: IOException) {
                problem = describe(app, e)
            } catch (e: SecurityException) {
                problem = describe(app, e)
            }
        }
    }

    internal fun save(form: Form) = attempt { shelf ->
        val document = document ?: return@attempt
        isSaving = true
        try {
            val updated = shelf.update(document, change = form::details)
            if (form.project != document.project) shelf.move(updated, form.project)
            isSaved = true
        } finally {
            isSaving = false
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal data class Form(
    val title: String,
    val project: List<String>,
    val type: String,
    val correspondent: String,
    val created: LocalDate?,
    val transfer: Transfer?,
) : Serializable {
    fun details(stored: Details) =
        stored.copy(
            title = title.trim(),
            type = type.trim().ifBlank { null },
            correspondent = correspondent.trim().ifBlank { null },
            created = created,
            payment = transfer?.payment(),
        )

    companion object {
        private const val serialVersionUID = 1L

        fun of(document: Document) =
            Form(
                title = document.details.title.ifBlank { document.title },
                project = document.project,
                type = document.details.type.orEmpty(),
                correspondent = document.details.correspondent.orEmpty(),
                created = document.details.created,
                transfer = (document.proposed ?: document.details.payment)?.let(Transfer::of),
            )
    }
}
