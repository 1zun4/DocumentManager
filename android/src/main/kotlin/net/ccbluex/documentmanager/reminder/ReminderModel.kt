package net.ccbluex.documentmanager.reminder

import net.ccbluex.documentmanager.App
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Notice.About
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.library.LibraryModel
import net.ccbluex.documentmanager.library.Message

/** @agent claude-opus-5-6 */
class ReminderModel(app: App, private val library: String) : LibraryModel(app, library) {
    fun finish(document: Document) = attempt { shelf ->
        val reminder = document.details.reminder ?: return@attempt
        shelf.update(document) { it.copy(reminder = null) }
        dismiss(app, library, document.id, About.REMINDER)
        say(
            Message(app.getString(R.string.reminder_finished, document.title), R.string.undo) {
                remind(document, reminder)
            }
        )
    }

    private fun remind(document: Document, reminder: Reminder) = attempt { shelf ->
        shelf.update(document) { it.copy(reminder = reminder) }
    }
}
